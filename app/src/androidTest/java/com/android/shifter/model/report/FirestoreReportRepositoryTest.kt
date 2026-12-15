// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.report

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.firebase.Account
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.firebase.emulatorTest
import com.swent.shifter.firebase.signIn
import com.swent.shifter.model.chat.ChatChannelId
import com.swent.shifter.model.chat.ChatMessage
import com.swent.shifter.model.report.ReportScene.Companion.SETUP_TIMEOUT_MILLIS
import java.time.Instant
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * [FirestoreReportRepository] against the Firestore emulator and the real rules: a member reports a
 * message, online and offline, and the organizer reads and handles it. The event, its channels and
 * who is in them are those of [ReportScene]. The reports a test reads without making them are
 * written with [FirestoreEmulatorAdmin], each with its own time, so their order is known. What the
 * rules let a client store is checked by [ReportRulesTest].
 */
@RunWith(AndroidJUnit4::class)
class FirestoreReportRepositoryTest {
  private val db = FirestoreEmulator.firestore
  private val repository = FirestoreReportRepository(db, FirestoreEmulator.auth)
  private lateinit var scene: ReportScene

  @Before fun setUp() = emulatorTest(SETUP_TIMEOUT_MILLIS) { scene = ReportScene.create() }

  @After
  fun cleanUp() = emulatorTest {
    try {
      // A test may fail while offline, which would leave the next ones without a server.
      db.enableNetwork().await()
      if (::scene.isInitialized) scene.cleanUp()
    } finally {
      FirestoreEmulator.auth.signOut()
    }
  }

  @Test
  fun report_reachesTheOrganizer_withTheMessageAsTheChatShowedIt() = emulatorTest {
    val message = scene.teamMessage
    val shown = ChatMessage(message.messageId, message.senderId, message.text, message.sentAt)
    val subject = ReportSubject.Message(message.channel, shown)
    signIn(scene.member)

    repository.report(subject, ReportReason.SPAM, " Sells tickets ")
    db.waitForPendingWrites().await()

    signIn(scene.organizer)
    val report = repository.openReports(scene.eventId).first().single()
    assertEquals(
        Report(
            id = idOf(message, scene.member),
            subject = subject,
            reporterId = scene.member.uid,
            reason = ReportReason.SPAM,
            details = "Sells tickets",
            createdAt = report.createdAt,
        ),
        report,
    )
  }

  @Test
  fun report_twice_keepsTheFirstReport() = emulatorTest {
    signIn(scene.member)

    repository.report(scene.teamMessage, ReportReason.SPAM)
    db.waitForPendingWrites().await()
    repository.report(scene.teamMessage, ReportReason.HARASSMENT, "Again")
    // Done once the server has refused the second one.
    runCatching { db.waitForPendingWrites().await() }

    signIn(scene.organizer)
    val reports = repository.openReports(scene.eventId).first()
    assertEquals(listOf(ReportReason.SPAM), reports.map { it.reason })
    assertEquals(listOf(null), reports.map { it.details })
  }

  @Test
  fun report_ofAMessageICannotSee_doesNotThrowAndIsNotStored() = emulatorTest {
    signIn(scene.outsider)

    // Recorded on the phone without asking the server, so it does not throw.
    repository.report(scene.teamMessage, ReportReason.SPAM)
    runCatching { db.waitForPendingWrites().await() }

    // The refusal itself is checked by ReportRulesTest.
    assertFalse(FirestoreEmulatorAdmin.documentExists(pathOf(scene.teamMessage, scene.outsider)))
  }

  @Test
  fun report_offline_reachesTheOrganizerOnceOnline() = emulatorTest {
    signIn(scene.member)
    db.disableNetwork().await()
    try {
      withTimeout(OFFLINE_TIMEOUT_MILLIS) {
        repository.report(scene.teamMessage, ReportReason.HATE_SPEECH)
      }

      assertFalse(FirestoreEmulatorAdmin.documentExists(pathOf(scene.teamMessage, scene.member)))
    } finally {
      db.enableNetwork().await()
    }
    db.waitForPendingWrites().await()

    signIn(scene.organizer)
    assertEquals(
        listOf(idOf(scene.teamMessage, scene.member)),
        repository.openReports(scene.eventId).first().map { it.id },
    )
  }

  @Test
  fun openReports_areMostRecentFirst_withoutWhatTheAppCannotRead() = emulatorTest {
    val first = store(scene.teamMessage, scene.member, at = T0)
    val second = store(scene.generalMessage, scene.otherTeamMember, at = T0.plusSeconds(60))
    // Without its reporter: the rules refuse it, so only a write outside the app could leave it.
    val malformed = scene.reportPath("malformed")
    scene.storeAsAdmin(malformed, mapOf(ReportSchema.REASON to ReportReason.SPAM.name))
    signIn(scene.organizer)

    val reports = repository.openReports(scene.eventId).first()

    assertEquals(listOf(second, first), reports.map { it.id })
    assertEquals(listOf(T0.plusSeconds(60), T0), reports.map { it.createdAt })
    assertEquals(scene.generalMessage, reports.first().subject)
  }

  @Test
  fun openReports_bySomeoneOtherThanTheOrganizer_endsNotAllowed() = emulatorTest {
    store(scene.teamMessage, scene.member, at = T0)

    for (user in listOf(scene.member, scene.manager)) {
      signIn(user)

      val thrown = runCatching { repository.openReports(scene.eventId).first() }.exceptionOrNull()

      assertTrue("Got $thrown", thrown is ReportRepositoryException.NotAllowed)
    }
  }

  @Test
  fun openReports_afterTheOrganizerOnTheSamePhone_showsSomeoneElseNoCachedReport() = emulatorTest {
    store(scene.teamMessage, scene.member, at = T0)
    signIn(scene.organizer)
    assertEquals(1, repository.openReports(scene.eventId).first().size)
    FirestoreEmulator.auth.signOut()
    signIn(scene.member)
    val seen = mutableListOf<List<Report>>()
    val reports = repository.openReports(scene.eventId)

    val thrown = runCatching { reports.collect { seen += it } }.exceptionOrNull()

    assertTrue("Got $thrown", thrown is ReportRepositoryException.NotAllowed)
    assertEquals(emptyList<List<Report>>(), seen)
  }

  @Test
  fun handle_takesTheReportsOutOfTheOpenOnes_andDeletesThem() = emulatorTest {
    val first = store(scene.teamMessage, scene.member, at = T0)
    val second = store(scene.teamMessage, scene.otherTeamMember, at = T0.plusSeconds(60))
    signIn(scene.organizer)
    coroutineScope {
      val seen = Channel<List<String>>(Channel.UNLIMITED)
      val job = launch {
        repository.openReports(scene.eventId).collect { seen.send(it.map { report -> report.id }) }
      }
      seen.awaitList(listOf(second, first))

      repository.handle(scene.eventId, listOf(first, second))
      seen.awaitList(emptyList())
      job.cancel()
    }
    db.waitForPendingWrites().await()

    for (id in listOf(first, second)) {
      assertFalse(id, FirestoreEmulatorAdmin.documentExists(scene.reportPath(id)))
    }
  }

  @Test
  fun handle_offline_takesTheReportsOutAtOnce_andReachesTheServerOnceOnline() = emulatorTest {
    val id = store(scene.teamMessage, scene.member, at = T0)
    signIn(scene.organizer)
    assertEquals(listOf(id), repository.openReports(scene.eventId).first().map { it.id })
    db.disableNetwork().await()
    try {
      withTimeout(OFFLINE_TIMEOUT_MILLIS) { repository.handle(scene.eventId, listOf(id)) }

      assertEquals(emptyList<Report>(), repository.openReports(scene.eventId).first())
    } finally {
      db.enableNetwork().await()
    }
    db.waitForPendingWrites().await()

    assertFalse(FirestoreEmulatorAdmin.documentExists(scene.reportPath(id)))
  }

  @Test
  fun handle_bySomeoneOtherThanTheOrganizer_doesNotThrowAndLeavesTheReportOpen() = emulatorTest {
    val id = store(scene.teamMessage, scene.member, at = T0)
    signIn(scene.manager)

    // Recorded on the phone without asking the server, so it does not throw.
    repository.handle(scene.eventId, listOf(id))
    runCatching { db.waitForPendingWrites().await() }

    signIn(scene.organizer)
    assertEquals(listOf(id), repository.openReports(scene.eventId).first().map { it.id })
  }

  /**
   * Stores the report of [message] by [reporter], made at [at], as the rules let them write it, and
   * returns its id.
   */
  private suspend fun store(
      message: ReportSubject.Message,
      reporter: Account,
      at: Instant,
  ): String {
    val id = idOf(message, reporter)
    scene.storeAsAdmin(
        scene.reportPath(id),
        mapOf(
            ReportSchema.REPORTER_ID to reporter.uid,
            ReportSchema.CHANNEL to channelOf(message),
            ReportSchema.MESSAGE_ID to message.messageId,
            ReportSchema.SENDER_ID to message.senderId,
            ReportSchema.TEXT to message.text,
            ReportSchema.SENT_AT to message.sentAt,
            ReportSchema.REASON to ReportReason.SPAM.name,
            ReportSchema.CREATED_AT to at,
        ) + teamOf(message),
    )
    return id
  }

  private fun channelOf(message: ReportSubject.Message): String =
      when (message.channel) {
        is ChatChannelId.Team -> "TEAM"
        is ChatChannelId.General -> "GENERAL"
        is ChatChannelId.Admin -> "ADMIN"
        is ChatChannelId.Direct -> error("No direct conversation in these tests before #401")
      }

  private fun teamOf(message: ReportSubject.Message): Map<String, Any> =
      (message.channel as? ChatChannelId.Team)?.let { mapOf(ReportSchema.TEAM_ID to it.teamId) }
          ?: emptyMap()

  private fun idOf(message: ReportSubject.Message, reporter: Account) =
      "${message.messageId}_${reporter.uid}"

  private fun pathOf(message: ReportSubject.Message, reporter: Account) =
      scene.reportPath(idOf(message, reporter))

  /** Receives lists until [expected] comes, as the first ones may predate the last change. */
  private suspend fun Channel<List<String>>.awaitList(expected: List<String>) {
    withTimeout(LISTENER_TIMEOUT_MILLIS) {
      var last = receive()
      while (last != expected) last = receive()
    }
  }

  private companion object {
    val T0: Instant = Instant.parse("2026-11-29T10:00:00Z")
    const val LISTENER_TIMEOUT_MILLIS = 10_000L
    const val OFFLINE_TIMEOUT_MILLIS = 2_000L
  }
}
