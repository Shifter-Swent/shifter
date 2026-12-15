// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.report

import android.util.Log
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.DocumentSnapshot.ServerTimestampBehavior
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.WriteBatch
import com.swent.shifter.model.RefusedWrite
import com.swent.shifter.model.RefusedWrites
import com.swent.shifter.model.WriteKind
import com.swent.shifter.model.chat.ChatChannelId
import com.swent.shifter.model.event.EventSchema
import io.mockk.CapturingSlot
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import io.mockk.verify
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * What [FirestoreReportRepository] does with what Firestore answers, on mocks: the documents it
 * writes and reads, the errors it translates and the refused writes it logs. That the rules let a
 * member report what they can see, and only the organizer read and handle it, is checked on the
 * emulator by `ReportRulesTest` and `FirestoreReportRepositoryTest`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FirestoreReportRepositoryUnitTest {

  private val db = mockk<FirebaseFirestore>()
  private val auth = mockk<FirebaseAuth>()
  private val reports = mockk<CollectionReference>()
  private val event = mockk<DocumentReference>()
  private val refusedWrites = RefusedWrites()
  private val repository = FirestoreReportRepository(db, auth, refusedWrites)

  @Before
  fun setUp() {
    val events = mockk<CollectionReference>()
    every { db.collection(EventSchema.COLLECTION) } returns events
    every { events.document(EVENT_ID) } returns event
    // What Firestore throws for an id no document can have.
    every { events.document("") } throws IllegalArgumentException("Invalid document")
    every { event.collection(ReportSchema.COLLECTION) } returns reports
    every { auth.currentUser?.uid } returns REPORTER
    storeEvent(organizerId = ORGANIZER)
    mockkStatic(Log::class)
    every { Log.w(any(), any<String>(), any()) } returns 0
  }

  @After
  fun tearDown() {
    unmockkStatic(Log::class)
  }

  @Test
  fun report_ofAnEventChannel_namesNoTeam_andLeavesOutNoDetails() = runTest {
    val channels =
        mapOf(
            ChatChannelId.General(EVENT_ID) to "GENERAL",
            ChatChannelId.Admin(EVENT_ID) to "ADMIN",
        )
    for ((channel, name) in channels) {
      val subject = ReportSubject.Message(channel, MESSAGE_ID, SENDER, "Hi", SENT_AT)
      val write = writeTo("${MESSAGE_ID}_$REPORTER")

      repository.report(subject, ReportReason.HARASSMENT)

      val fields = write.fields.captured as Map<*, *>
      assertEquals("$channel", name, fields[ReportSchema.CHANNEL])
      assertTrue("$channel", ReportSchema.TEAM_ID !in fields)
      assertTrue("$channel", ReportSchema.DETAILS !in fields)
    }
  }

  @Test
  fun report_ofMyOwnMessage_throwsWithoutWriting() = runTest {
    every { auth.currentUser?.uid } returns SENDER

    val thrown = runCatching { repository.report(teamMessage(), ReportReason.SPAM) }

    assertTrue("Got $thrown", thrown.exceptionOrNull() is IllegalArgumentException)
    verify(exactly = 0) { reports.document(any()) }
  }

  @Test
  fun report_withTooLongDetails_throwsWithoutWriting() = runTest {
    val details = "a".repeat(ReportRules.MAX_DETAILS_LENGTH + 1)

    val thrown = runCatching { repository.report(teamMessage(), ReportReason.OTHER, details) }

    assertTrue("Got $thrown", thrown.exceptionOrNull() is IllegalArgumentException)
    verify(exactly = 0) { reports.document(any()) }
  }

  @Test
  fun report_whenSignedOut_throwsNotAllowed() = runTest {
    every { auth.currentUser } returns null

    val thrown = runCatching { repository.report(teamMessage(), ReportReason.SPAM) }

    assertTrue("Got $thrown", thrown.exceptionOrNull() is ReportRepositoryException.NotAllowed)
  }

  @Test
  fun report_withAnIdNoDocumentCanHave_failsUnknown() = runTest {
    val subjects =
        listOf(
            ReportSubject.Message(ChatChannelId.General(""), MESSAGE_ID, SENDER, "Hi", SENT_AT),
            ReportSubject.Message(ChatChannelId.General(EVENT_ID), "a/b", SENDER, "Hi", SENT_AT),
        )
    for (subject in subjects) {
      val thrown = runCatching { repository.report(subject, ReportReason.SPAM) }

      assertTrue("Got $thrown", thrown.exceptionOrNull() is ReportRepositoryException.Unknown)
    }
  }

  @Test
  fun report_refused_reportsIt() = runTest {
    val write = writeTo("${MESSAGE_ID}_$REPORTER")

    repository.report(teamMessage(), ReportReason.SPAM)
    assertEquals(emptyList<RefusedWrite>(), refusedWrites.refused.value)
    write.task.setException(FirebaseFirestoreException("denied", Code.PERMISSION_DENIED))

    // Without a label: the message's text is someone else's.
    assertEquals(listOf(RefusedWrite(WriteKind.MESSAGE_REPORTED)), refusedWrites.refused.value)
  }

  @Test
  fun openReports_readsEveryReport_mostRecentFirst_skippingWhatItCannotRead() = runTest {
    every { auth.currentUser?.uid } returns ORGANIZER
    val listener = captureListener()
    val seen = mutableListOf<List<Report>>()
    val job = backgroundScope.launch { repository.openReports(EVENT_ID).collect { seen += it } }
    runCurrent()

    listener.captured.onEvent(
        snapshotOf(
            // Made at the same time as r-team: the id orders them.
            stored("r-team-b", createdAt = 10),
            stored("r-team", createdAt = 10),
            stored("r-general", createdAt = 30, channel = "GENERAL"),
            stored("r-unknown-channel", channel = "DIRECT"),
            stored("r-admin", createdAt = 20, channel = "ADMIN", reason = "IMPERSONATION"),
            stored("r-team-without-team", without = ReportSchema.TEAM_ID),
            stored("r-without-date", without = ReportSchema.CREATED_AT),
        ),
        null,
    )
    runCurrent()
    job.cancel()

    val open = seen.single()
    assertEquals(listOf("r-general", "r-admin", "r-team", "r-team-b"), open.map { it.id })
    assertEquals(
        Report(
            id = "r-team",
            subject =
                ReportSubject.Message(
                    ChatChannelId.Team(EVENT_ID, TEAM_ID),
                    MESSAGE_ID,
                    SENDER,
                    "Tickets for sale",
                    SENT_AT,
                ),
            reporterId = REPORTER,
            reason = ReportReason.SPAM,
            details = "Sells tickets",
            createdAt = Instant.ofEpochSecond(10),
        ),
        open[2],
    )
    assertEquals(
        ChatChannelId.General(EVENT_ID),
        (open[0].subject as ReportSubject.Message).channel,
    )
    // A reason a later version added still reaches the organizer.
    assertEquals(ReportReason.OTHER, open[1].reason)
    verify(exactly = 3) { Log.w(any(), match<String> { "malformed report" in it }, any()) }
  }

  @Test
  fun openReports_whenTheListenerFails_endsWithTheTranslatedError() = runTest {
    every { auth.currentUser?.uid } returns ORGANIZER
    val expected =
        mapOf(
            Code.PERMISSION_DENIED to ReportRepositoryException.NotAllowed::class,
            Code.UNAUTHENTICATED to ReportRepositoryException.NotAllowed::class,
            Code.UNAVAILABLE to ReportRepositoryException.Unavailable::class,
            Code.DEADLINE_EXCEEDED to ReportRepositoryException.Unavailable::class,
            Code.INTERNAL to ReportRepositoryException.Unknown::class,
        )
    for ((code, type) in expected) {
      val listener = captureListener()

      val thrown =
          failureOf(repository.openReports(EVENT_ID)) {
            listener.captured.onEvent(null, FirebaseFirestoreException("error", code))
          }

      assertTrue("$code gave $thrown", type.isInstance(thrown))
    }
  }

  @Test
  fun openReports_byAnyoneButTheOrganizer_failsNotAllowed_withoutListening() = runTest {
    val listener = captureListener()
    val cases =
        listOf<Pair<String, () -> Unit>>(
            "another user" to { every { auth.currentUser?.uid } returns REPORTER },
            "nobody signed in" to { every { auth.currentUser } returns null },
            "an event that does not exist" to
                {
                  every { auth.currentUser?.uid } returns ORGANIZER
                  storeEvent(organizerId = null)
                },
        )
    for ((case, arrange) in cases) {
      arrange()

      val thrown = failureOf(repository.openReports(EVENT_ID)) {}

      assertTrue("$case got $thrown", thrown is ReportRepositoryException.NotAllowed)
    }
    // The cached reports are never listened to, so none reaches them.
    assertFalse(listener.isCaptured)
  }

  @Test
  fun openReports_whenTheEventCannotBeRead_endsWithTheTranslatedError() = runTest {
    every { auth.currentUser?.uid } returns ORGANIZER
    every { event.get() } returns
        Tasks.forException(FirebaseFirestoreException("offline", Code.UNAVAILABLE))

    val thrown = failureOf(repository.openReports(EVENT_ID)) {}

    assertTrue("Got $thrown", thrown is ReportRepositoryException.Unavailable)
  }

  @Test
  fun openReports_ofAnEventIdNoDocumentCanHave_failsUnknown() = runTest {
    for (eventId in listOf("", "a/b")) {
      val thrown = failureOf(repository.openReports(eventId)) {}

      assertTrue("Got $thrown for '$eventId'", thrown is ReportRepositoryException.Unknown)
    }
  }

  @Test
  fun handle_withNoId_writesNothing() = runTest {
    repository.handle(EVENT_ID, emptyList())

    verify(exactly = 0) { db.batch() }
  }

  @Test
  fun handle_deletesEachReportOnce_inBatchesOfAtMost500() = runTest {
    val batches = mutableListOf<WriteBatch>()
    every { db.batch() } answers { mockk<WriteBatch>(relaxed = true).also { batches += it } }
    every { reports.document(any()) } answers { mockk<DocumentReference>(name = firstArg()) }
    val ids = (1..BATCH_LIMIT + 1).map { "r-$it" }

    repository.handle(EVENT_ID, ids + "r-1")

    assertEquals(2, batches.size)
    verify(exactly = BATCH_LIMIT) { batches[0].delete(any()) }
    verify(exactly = 1) { batches[1].delete(any()) }
    batches.forEach { verify(exactly = 0) { it.update(any(), any<Map<String, Any>>()) } }
    batches.forEach { verify(exactly = 1) { it.commit() } }
  }

  @Test
  fun handle_withAnIdNoReportCanHave_handlesNothing() = runTest {
    every { reports.document("r-1") } returns mockk()

    val thrown = runCatching { repository.handle(EVENT_ID, listOf("r-1", "a/b")) }

    assertTrue("Got $thrown", thrown.exceptionOrNull() is ReportRepositoryException.Unknown)
    verify(exactly = 0) { db.batch() }
  }

  @Test
  fun handle_withSeveralBatchesRefused_reportsItOnce() = runTest {
    val commits = mutableListOf<TaskCompletionSource<Void>>()
    every { db.batch() } answers
        {
          mockk<WriteBatch>(relaxed = true).also { batch ->
            val commit = TaskCompletionSource<Void>().also { commits += it }
            every { batch.commit() } returns commit.task
          }
        }
    every { reports.document(any()) } answers { mockk<DocumentReference>(name = firstArg()) }

    repository.handle(EVENT_ID, List(BATCH_LIMIT + 1) { "r-$it" })
    assertEquals(emptyList<RefusedWrite>(), refusedWrites.refused.value)
    commits.forEach {
      it.setException(FirebaseFirestoreException("denied", Code.PERMISSION_DENIED))
    }

    assertEquals(2, commits.size)
    assertEquals(listOf(RefusedWrite(WriteKind.REPORTS_HANDLED)), refusedWrites.refused.value)
  }

  @Test
  fun handle_confirmed_reportsNothing() = runTest {
    val commit = TaskCompletionSource<Void>()
    every { db.batch() } returns
        mockk<WriteBatch>(relaxed = true).also { every { it.commit() } returns commit.task }
    every { reports.document("r-1") } returns mockk()

    repository.handle(EVENT_ID, listOf("r-1"))
    commit.setResult(null)

    assertEquals(emptyList<RefusedWrite>(), refusedWrites.refused.value)
  }

  private fun teamMessage() =
      ReportSubject.Message(
          ChatChannelId.Team(EVENT_ID, TEAM_ID),
          MESSAGE_ID,
          SENDER,
          "Tickets for sale",
          SENT_AT,
      )

  /** What is written to a report, and its write, still waiting for the server, to refuse it. */
  private class Write(
      val fields: CapturingSlot<Any> = slot(),
      val task: TaskCompletionSource<Void> = TaskCompletionSource(),
  )

  /** Makes the report [id] a document whose writes the test sees, and can refuse. */
  private fun writeTo(id: String): Write {
    val document = mockk<DocumentReference>()
    val write = Write()
    every { reports.document(id) } returns document
    every { document.set(capture(write.fields)) } returns write.task.task
    return write
  }

  /** Stores the event as Firestore reads it, with [organizerId], or none when it is null. */
  private fun storeEvent(organizerId: String?) {
    val snapshot = mockk<DocumentSnapshot>()
    every { snapshot.getString(EventSchema.ORGANIZER_ID) } returns organizerId
    every { event.get() } returns Tasks.forResult(snapshot)
  }

  private fun captureListener() =
      slot<EventListener<QuerySnapshot>>().also {
        every { reports.addSnapshotListener(capture(it)) } returns
            mockk<ListenerRegistration>(relaxed = true)
      }

  /** What [flow] fails with once [event] is delivered. */
  private fun TestScope.failureOf(flow: Flow<*>, event: () -> Unit): Throwable? {
    var thrown: Throwable? = null
    backgroundScope.launch {
      try {
        flow.collect {}
      } catch (e: Throwable) {
        thrown = e
      }
    }
    runCurrent()
    event()
    runCurrent()
    return thrown
  }

  private fun snapshotOf(vararg documents: DocumentSnapshot): QuerySnapshot =
      mockk<QuerySnapshot>().also { every { it.documents } returns documents.toList() }

  /**
   * A report of [EVENT_ID] as the rules store it, in a team's channel unless [channel] names
   * another, made [createdAt] seconds after the epoch, without the field [without].
   */
  private fun stored(
      id: String,
      createdAt: Long = 0,
      channel: String = "TEAM",
      reason: String = "SPAM",
      without: String? = null,
  ): DocumentSnapshot {
    val fields =
        mapOf(
            ReportSchema.CHANNEL to channel,
            ReportSchema.TEAM_ID to TEAM_ID.takeIf { channel == "TEAM" },
            ReportSchema.MESSAGE_ID to MESSAGE_ID,
            ReportSchema.SENDER_ID to SENDER,
            ReportSchema.TEXT to "Tickets for sale",
            ReportSchema.SENT_AT to Timestamp(SENT_AT.epochSecond, 0),
            ReportSchema.REPORTER_ID to REPORTER,
            ReportSchema.REASON to reason,
            ReportSchema.DETAILS to "Sells tickets",
            ReportSchema.CREATED_AT to Timestamp(createdAt, 0),
        ) - setOfNotNull(without)
    return mockk<DocumentSnapshot>().also {
      every { it.id } returns id
      every { it.get(any<String>()) } answers { fields[firstArg()] }
      every { it.get(any<String>(), any<ServerTimestampBehavior>()) } answers { fields[firstArg()] }
      every { it.reference.parent.parent?.id } returns EVENT_ID
    }
  }

  private companion object {
    const val EVENT_ID = "event-1"
    const val TEAM_ID = "team-1"
    const val MESSAGE_ID = "message-1"
    const val SENDER = "sender-1"
    const val REPORTER = "reporter-1"
    const val ORGANIZER = "organizer-1"
    val SENT_AT: Instant = Instant.parse("2026-11-29T09:00:00Z")

    /** The most writes a Firestore batch holds. */
    const val BATCH_LIMIT = 500
  }
}
