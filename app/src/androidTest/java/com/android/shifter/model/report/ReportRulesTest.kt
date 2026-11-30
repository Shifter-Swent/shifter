// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.report

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.emulatorTest
import com.swent.shifter.model.chat.ChatChannelId
import com.swent.shifter.model.report.ReportScene.Companion.SETUP_TIMEOUT_MILLIS
import com.swent.shifter.model.report.ReportScene.Companion.signIn
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The `firestore.rules` of `events/{eventId}/reports/{reportId}`, written with the raw SDK so they
 * are checked on their own, whatever [FirestoreReportRepository] writes. The event, its channels
 * and who is in them are those of [ReportScene].
 *
 * Every denial has an allowed counterpart, mostly with the same user, so a test cannot pass because
 * its setup is broken.
 */
@RunWith(AndroidJUnit4::class)
class ReportRulesTest {
  private val db = FirestoreEmulator.firestore
  private lateinit var scene: ReportScene

  @Before fun setUp() = emulatorTest(SETUP_TIMEOUT_MILLIS) { scene = ReportScene.create() }

  @After
  fun cleanUp() = emulatorTest {
    try {
      if (::scene.isInitialized) scene.cleanUp()
    } finally {
      FirestoreEmulator.auth.signOut()
    }
  }

  @Test
  fun create_byAMemberOfTheChannel_isStoredForTheOrganizer() = emulatorTest {
    signIn(scene.member)
    val ref = reportRef(scene.teamMessage, scene.member)

    ref.set(report(scene.teamMessage, scene.member) + (ReportSchema.DETAILS to "Sells tickets"))
        .await()

    signIn(scene.organizer)
    val stored = ref.get(Source.SERVER).await()
    assertEquals(scene.member.uid, stored.getString(ReportSchema.REPORTER_ID))
    assertEquals("Sells tickets", stored.getString(ReportSchema.DETAILS))
    assertTrue(stored.get(ReportSchema.CREATED_AT) is Timestamp)
    assertEquals(listOf(ref.id), openReports().get(Source.SERVER).await().documents.map { it.id })
  }

  @Test
  fun create_inTheGeneralAndAdminChannels_isAllowedToWhoeverUsesThem() = emulatorTest {
    val allowed =
        listOf(scene.generalMessage to scene.otherTeamMember, scene.adminMessage to scene.manager)
    for ((message, reporter) in allowed) {
      signIn(reporter)

      reportRef(message, reporter).set(report(message, reporter)).await()
    }
  }

  @Test
  fun create_bySomeoneWhoCannotUseTheChannel_isDenied() = emulatorTest {
    val denied =
        listOf(
            // The channel of a team they are not in.
            scene.teamMessage to scene.otherTeamMember,
            // The admin channel, as they manage no team.
            scene.adminMessage to scene.member,
            // Any channel of an event they are not in.
            scene.teamMessage to scene.outsider,
            scene.generalMessage to scene.outsider,
        )
    for ((message, reporter) in denied) {
      signIn(reporter)
      assertDenied("${message.channel}") {
        reportRef(message, reporter).set(report(message, reporter)).await()
      }
    }

    // The general channel is open to the member of the other team, and their team's to the member.
    signIn(scene.otherTeamMember)
    reportRef(scene.generalMessage, scene.otherTeamMember)
        .set(report(scene.generalMessage, scene.otherTeamMember))
        .await()
    signIn(scene.member)
    reportRef(scene.teamMessage, scene.member).set(report(scene.teamMessage, scene.member)).await()
  }

  @Test
  fun create_ofMyOwnMessage_isDenied() = emulatorTest {
    signIn(scene.manager)

    assertDenied {
      reportRef(scene.teamMessage, scene.manager)
          .set(report(scene.teamMessage, scene.manager))
          .await()
    }
    reportRef(scene.generalMessage, scene.manager)
        .set(report(scene.generalMessage, scene.manager))
        .await()
  }

  @Test
  fun create_withACopyThatIsNotTheStoredMessage_isDenied() = emulatorTest {
    val message = scene.teamMessage
    val member = scene.member
    signIn(member)
    val forged =
        mapOf(
            "another text" to (ReportSchema.TEXT to "Free tickets"),
            "another sender" to (ReportSchema.SENDER_ID to scene.organizer.uid),
            "another time" to (ReportSchema.SENT_AT to timestampOf(message, plusSeconds = 1)),
        )
    for ((case, field) in forged) {
      assertDenied(case) { reportRef(message, member).set(report(message, member) + field).await() }
    }
    // A message that was never sent, and one moved to the general channel.
    val unknown = message.copy(messageId = "message-never-sent")
    assertDenied("unknown message") {
      reportRef(unknown, member).set(report(unknown, member)).await()
    }
    val moved = message.copy(channel = ChatChannelId.General(scene.eventId))
    assertDenied("moved message") { reportRef(moved, member).set(report(moved, member)).await() }

    reportRef(message, member).set(report(message, member)).await()
  }

  @Test
  fun create_underAnotherIdOrInSomeoneElsesName_isDenied() = emulatorTest {
    val message = scene.teamMessage
    val member = scene.member
    signIn(member)

    assertDenied("another id") {
      db.document(scene.reportPath("report-1")).set(report(message, member)).await()
    }
    assertDenied("someone else's id") {
      reportRef(message, scene.otherTeamMember).set(report(message, member)).await()
    }
    assertDenied("someone else's name") {
      reportRef(message, member).set(report(message, scene.otherTeamMember)).await()
    }

    reportRef(message, member).set(report(message, member)).await()
  }

  @Test
  fun create_withAFieldOutsideTheSchema_isDenied() = emulatorTest {
    val message = scene.teamMessage
    val member = scene.member
    signIn(member)
    val base = report(message, member)
    val invalid =
        mapOf(
            "unknown reason" to base + (ReportSchema.REASON to "IMPERSONATION"),
            "no reason" to base - ReportSchema.REASON,
            "handled already" to base + (ReportSchema.STATUS to ReportSchema.HANDLED),
            "the phone's time" to base + (ReportSchema.CREATED_AT to Timestamp.now()),
            "extra field" to base + ("priority" to "high"),
            "empty details" to base + (ReportSchema.DETAILS to ""),
            "untrimmed details" to base + (ReportSchema.DETAILS to " Sells tickets "),
            "too long details" to
                base + (ReportSchema.DETAILS to "a".repeat(ReportRules.MAX_DETAILS_LENGTH + 1)),
            "details not text" to base + (ReportSchema.DETAILS to 42),
            "no team" to base - ReportSchema.TEAM_ID,
            "unknown channel" to base + (ReportSchema.CHANNEL to "DIRECT"),
        )
    for ((case, fields) in invalid) {
      assertDenied(case) { reportRef(message, member).set(fields).await() }
    }
    val general = scene.generalMessage
    signIn(scene.otherTeamMember)
    assertDenied("a team in the general channel") {
      reportRef(general, scene.otherTeamMember)
          .set(report(general, scene.otherTeamMember) + (ReportSchema.TEAM_ID to "team-1"))
          .await()
    }

    signIn(member)
    val longest = "a".repeat(ReportRules.MAX_DETAILS_LENGTH)
    reportRef(message, member).set(base + (ReportSchema.DETAILS to longest)).await()
  }

  @Test
  fun create_again_isDenied() = emulatorTest {
    signIn(scene.member)
    val ref = reportRef(scene.teamMessage, scene.member)
    ref.set(report(scene.teamMessage, scene.member)).await()

    assertDenied {
      ref.set(report(scene.teamMessage, scene.member) + (ReportSchema.REASON to "HARASSMENT"))
          .await()
    }
  }

  @Test
  fun read_byAnyoneButTheOrganizer_isDenied() = emulatorTest {
    val ref = reportedByMember()

    // Not even the reporter reads it back.
    for (user in listOf(scene.member, scene.manager, scene.otherTeamMember, scene.outsider)) {
      signIn(user)
      assertDenied { ref.get(Source.SERVER).await() }
      assertDenied { openReports().get(Source.SERVER).await() }
    }

    signIn(scene.organizer)
    assertTrue(ref.get(Source.SERVER).await().exists())
  }

  @Test
  fun handle_byTheOrganizer_closesTheReport_evenTwice() = emulatorTest {
    val ref = reportedByMember()
    signIn(scene.organizer)

    ref.update(handled()).await()
    ref.update(handled()).await()

    val stored = ref.get(Source.SERVER).await()
    assertEquals(ReportSchema.HANDLED, stored.getString(ReportSchema.STATUS))
    assertTrue(stored.get(ReportSchema.HANDLED_AT) is Timestamp)
    assertEquals(
        emptyList<String>(),
        openReports().get(Source.SERVER).await().documents.map { it.id },
    )
  }

  @Test
  fun handle_byAnyoneButTheOrganizer_isDenied() = emulatorTest {
    val ref = reportedByMember()

    for (user in listOf(scene.member, scene.manager)) {
      signIn(user)
      assertDenied { ref.update(handled()).await() }
    }

    signIn(scene.organizer)
    ref.update(handled()).await()
  }

  @Test
  fun handle_changingAnythingButItsStatusAndTime_isDenied() = emulatorTest {
    val ref = reportedByMember()
    signIn(scene.organizer)

    assertDenied("the phone's time") {
      ref.update(handled() + (ReportSchema.HANDLED_AT to Timestamp.now())).await()
    }
    assertDenied("still open") {
      ref.update(handled() + (ReportSchema.STATUS to ReportSchema.OPEN)).await()
    }
    // The member reported it as SPAM: writing the same value again changes nothing.
    assertDenied("another reason") {
      ref.update(handled() + (ReportSchema.REASON to "HARASSMENT")).await()
    }
    assertDenied("another text") { ref.update(handled() + (ReportSchema.TEXT to "Hi")).await() }

    ref.update(handled()).await()
    assertDenied("reopened") { ref.update(mapOf(ReportSchema.STATUS to ReportSchema.OPEN)).await() }
  }

  @Test
  fun delete_byAnyone_isDenied() = emulatorTest {
    val ref = reportedByMember()

    for (user in listOf(scene.member, scene.organizer)) {
      signIn(user)
      assertDenied { ref.delete().await() }
    }
  }

  /** The member reports the team's message, which also shows they can, and returns the report. */
  private suspend fun reportedByMember(): DocumentReference {
    signIn(scene.member)
    return reportRef(scene.teamMessage, scene.member).also {
      it.set(report(scene.teamMessage, scene.member)).await()
    }
  }

  /** The report of [message] by [reporter], under the id the rules require. */
  private fun reportRef(message: ReportSubject.Message, reporter: ReportTestUser) =
      db.document(scene.reportPath("${message.messageId}_${reporter.uid}"))

  /** The query the organizer's list is read with. */
  private fun openReports() =
      db.collection("events")
          .document(scene.eventId)
          .collection(ReportSchema.COLLECTION)
          .whereEqualTo(ReportSchema.STATUS, ReportSchema.OPEN)

  /** A new report of [message] by [reporter] as the rules require it, with no details. */
  private fun report(message: ReportSubject.Message, reporter: ReportTestUser): Map<String, Any> =
      buildMap {
        put(ReportSchema.REPORTER_ID, reporter.uid)
        when (val channel = message.channel) {
          is ChatChannelId.Team -> {
            put(ReportSchema.CHANNEL, "TEAM")
            put(ReportSchema.TEAM_ID, channel.teamId)
          }
          is ChatChannelId.General -> put(ReportSchema.CHANNEL, "GENERAL")
          is ChatChannelId.Admin -> put(ReportSchema.CHANNEL, "ADMIN")
        }
        put(ReportSchema.MESSAGE_ID, message.messageId)
        put(ReportSchema.SENDER_ID, message.senderId)
        put(ReportSchema.TEXT, message.text)
        put(ReportSchema.SENT_AT, timestampOf(message))
        put(ReportSchema.REASON, "SPAM")
        put(ReportSchema.STATUS, ReportSchema.OPEN)
        put(ReportSchema.CREATED_AT, FieldValue.serverTimestamp())
      }

  private fun handled(): Map<String, Any> =
      mapOf(
          ReportSchema.STATUS to ReportSchema.HANDLED,
          ReportSchema.HANDLED_AT to FieldValue.serverTimestamp(),
      )

  private fun timestampOf(message: ReportSubject.Message, plusSeconds: Long = 0) =
      Timestamp(message.sentAt.epochSecond + plusSeconds, message.sentAt.nano)

  private suspend fun assertDenied(case: String = "", action: suspend () -> Unit) {
    val failure = runCatching { action() }.exceptionOrNull()
    assertTrue(
        "$case: expected a permission denial, got $failure",
        failure is FirebaseFirestoreException &&
            failure.code == FirebaseFirestoreException.Code.PERMISSION_DENIED,
    )
  }
}
