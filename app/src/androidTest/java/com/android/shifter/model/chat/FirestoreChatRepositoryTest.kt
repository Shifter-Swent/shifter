// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.chat

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.firestore.Source
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.firebase.emulatorTest
import com.swent.shifter.firebase.signInForFirestore
import com.swent.shifter.firebase.step
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * [FirestoreChatRepository] against the emulators, with the real `firestore.rules`.
 * `TeamChatRulesTest`, `GeneralChatRulesTest` and `AdminChatRulesTest` cover each rule on their
 * own; these tests check what the repository makes of them: the document it writes, the errors it
 * throws, and what its flow emits.
 */
@RunWith(AndroidJUnit4::class)
class FirestoreChatRepositoryTest {
  private val auth = FirestoreEmulator.auth
  private val db = FirestoreEmulator.firestore
  private val repository = FirestoreChatRepository(db, auth)
  private val paths = mutableSetOf<String>()
  private lateinit var organizer: Account
  private lateinit var manager: Account
  private lateinit var member: Account
  private lateinit var outsider: Account
  private lateinit var eventId: String

  private val channel
    get() = ChatChannelId.Team(eventId, TEAM_ID)

  private val teamPath
    get() = "events/$eventId/teams/$TEAM_ID"

  private val general
    get() = ChatChannelId.General(eventId)

  private val generalPath
    get() = "events/$eventId/channels/general"

  private val admin
    get() = ChatChannelId.Admin(eventId)

  private val adminPath
    get() = "events/$eventId/channels/admin"

  @Before
  fun setUp() = emulatorTest {
    organizer = account()
    manager = account()
    member = account()
    outsider = account()
    eventId = event()
  }

  @After
  fun cleanUp() = emulatorTest {
    try {
      step("cleanup") {
        // The messages sent through the repository are only known by their path once listed. In
        // parallel, since a test stores over a hundred of them.
        val all = channelPaths() + paths
        coroutineScope {
          all.toSet().map { async { FirestoreEmulatorAdmin.deleteDocument(it) } }.awaitAll()
        }
      }
    } finally {
      auth.signOut()
    }
  }

  @Test
  fun send_storesTheTrimmedTextInTheSignedInUsersName() = emulatorTest {
    signIn(member)
    val before = Instant.now()

    repository.send(channel, "  Hello team  ")

    val stored = db.collection("$teamPath/messages").get(Source.SERVER).await().documents.single()
    assertEquals(setOf("senderId", "text", "sentAt", "announcement"), stored.data?.keys)
    assertEquals(false, stored.getBoolean("announcement"))
    val message = repository.messages(channel).first().single()
    assertEquals(ChatMessage(stored.id, member.uid, "Hello team", message.sentAt), message)
    assertNear(before, message.sentAt)
  }

  @Test
  fun send_asAnAnnouncementByTheManager_isReadAsAnAnnouncement() = emulatorTest {
    signIn(manager)

    repository.send(channel, "Briefing at 18:00", announcement = true)

    assertTrue(repository.messages(channel).first().single().announcement)
  }

  @Test
  fun send_asAnAnnouncementByAMember_failsWithNotAllowed() = emulatorTest {
    signIn(member)
    // A normal message of the same member goes through.
    repository.send(channel, "Hello team")

    assertFailsWith<ChatRepositoryException.NotAllowed> {
      repository.send(channel, "Briefing at 18:00", announcement = true)
    }

    // The refused announcement is taken out of the channel again.
    assertEquals(listOf("Hello team"), repository.messages(channel).first().texts())
  }

  @Test
  fun messages_emitsEmptyThenEachMessageOldestFirst() = emulatorTest {
    signIn(member)
    coroutineScope {
      val emissions = repository.messages(channel).produceIn(this)
      try {
        assertEquals(emptyList<ChatMessage>(), emissions.receive())

        repository.send(channel, "First")
        assertEquals(listOf("First"), emissions.receiveUntil { it.size == 1 }.texts())

        // Through the admin API, so the member stays signed in and the listener keeps their access.
        messageAsAdmin("second", manager, "Second", Instant.now().plus(Duration.ofHours(1)))
        val both = emissions.receiveUntil { it.size == 2 }
        assertEquals(listOf("First", "Second"), both.texts())
        assertEquals(listOf(member.uid, manager.uid), both.map { it.senderId })
      } finally {
        emissions.cancel()
      }
    }
  }

  @Test
  fun messages_withMoreThanTheMaximum_keepsTheMostRecent() =
      emulatorTest(FULL_CHANNEL_TIMEOUT_MILLIS) {
        val start = Instant.parse("2026-07-04T18:00:00Z")
        for (i in 0..ChatRules.MAX_MESSAGES) {
          messageAsAdmin("message-$i", member, "Message $i", start.plusSeconds(i.toLong()))
        }
        signIn(member)

        val listed = repository.messages(channel).first()

        assertEquals((1..ChatRules.MAX_MESSAGES).map { "Message $it" }, listed.texts())
      }

  @Test
  fun messagesAndSend_byAnOutsider_failWithNotAllowed() = emulatorTest {
    signIn(outsider)

    assertFailsWith<ChatRepositoryException.NotAllowed> { repository.messages(channel).first() }
    assertFailsWith<ChatRepositoryException.NotAllowed> { repository.send(channel, "Hello team") }
  }

  /** The promise of [ChatRepository.messages]: losing access ends an open observation. */
  @Test
  fun messages_afterBeingRemovedFromTheTeam_failsWithNotAllowed() = emulatorTest {
    signIn(member)
    var removed = false

    // Collected here rather than through a channel, whose producer would also fail this test's
    // scope with the very error it expects.
    val failure = runCatching {
      step("denial") {
        repository.messages(channel).collect {
          // Only once the listener is active, so the refusal cannot be it never having been
          // allowed.
          if (removed) return@collect
          removed = true
          // Through the admin API so the member stays signed in: signing the organizer in would
          // take the permission away by itself and prove nothing about the rules.
          FirestoreEmulatorAdmin.deleteDocument(teamPath)
          FirestoreEmulatorAdmin.createDocument(
              teamPath,
              mapOf("managerId" to manager.uid, "memberIds" to emptyList<String>()),
          )
          // Firestore checks the rules again when the query's result changes, not when the team
          // document does, so a message has to be sent for the listener to notice.
          messageAsAdmin("after", manager, "Briefing at 18:00", Instant.now())
        }
      }
    }

    assertTrue("the listener never emitted", removed)
    assertTrue(
        "Expected NotAllowed, got ${failure.exceptionOrNull()}",
        failure.exceptionOrNull() is ChatRepositoryException.NotAllowed,
    )
  }

  @Test
  fun messages_withAMalformedMessage_failsWithUnknown() = emulatorTest {
    // No client may write it: the rules only accept a well-formed message.
    FirestoreEmulatorAdmin.createDocument(
        "$teamPath/messages/malformed",
        mapOf("senderId" to member.uid, "sentAt" to Instant.now()),
    )
    signIn(member)

    assertFailsWith<ChatRepositoryException.Unknown> { repository.messages(channel).first() }
  }

  @Test
  fun general_sendAndMessages_byAParticipant_storesTheMessageUnderTheEvent() = emulatorTest {
    signIn(member)
    coroutineScope {
      val emissions = repository.messages(general).produceIn(this)
      try {
        assertEquals(emptyList<ChatMessage>(), emissions.receive())

        repository.send(general, "  Hello everyone  ")

        val listed = emissions.receiveUntil { list -> list.any { !it.pending } }.single()
        assertEquals("Hello everyone", listed.text)
        assertEquals(member.uid, listed.senderId)
        val stored = db.collection("$generalPath/messages").get(Source.SERVER).await()
        assertEquals(listOf(listed.id), stored.documents.map { it.id })
        // Not in the team's channel, though the member is in the team.
        assertEquals(emptyList<ChatMessage>(), repository.messages(channel).first())
      } finally {
        emissions.cancel()
      }
    }
  }

  @Test
  fun general_byTheOrganizer_isAllowed() = emulatorTest {
    signIn(organizer)

    repository.send(general, "Welcome to the festival")

    assertEquals(listOf("Welcome to the festival"), repository.messages(general).first().texts())
  }

  @Test
  fun general_byAnOutsider_failsWithNotAllowed() = emulatorTest {
    signIn(outsider)

    assertFailsWith<ChatRepositoryException.NotAllowed> { repository.messages(general).first() }
    assertFailsWith<ChatRepositoryException.NotAllowed> {
      repository.send(general, "Hello everyone")
    }
  }

  /** Like for a team: leaving the event ends an open observation of its general channel. */
  @Test
  fun general_afterLeavingTheEvent_failsWithNotAllowed() = emulatorTest {
    signIn(member)
    var left = false

    // Collected here rather than through a channel, as in the team's case above.
    val failure = runCatching {
      step("denial") {
        repository.messages(general).collect {
          if (left) return@collect
          left = true
          // Through the admin API, so the member stays signed in.
          FirestoreEmulatorAdmin.deleteDocument(participantsPath)
          FirestoreEmulatorAdmin.createParticipants(eventId, listOf(manager.uid))
          // The rules are checked again when the query's result changes.
          messageAsAdmin("after", manager, "Doors open", Instant.now(), generalPath)
        }
      }
    }

    assertTrue("the listener never emitted", left)
    assertTrue(
        "Expected NotAllowed, got ${failure.exceptionOrNull()}",
        failure.exceptionOrNull() is ChatRepositoryException.NotAllowed,
    )
  }

  @Test
  fun admin_sendAndMessages_byAManager_storesTheMessageUnderTheEvent() = emulatorTest {
    signIn(manager)

    repository.send(admin, "  The bar needs two more people  ")

    val listed = repository.messages(admin).first().single()
    assertEquals("The bar needs two more people", listed.text)
    assertEquals(manager.uid, listed.senderId)
    val stored = db.collection("$adminPath/messages").get(Source.SERVER).await()
    assertEquals(listOf(listed.id), stored.documents.map { it.id })
    // Not in the general channel, though the manager takes part in the event.
    assertEquals(emptyList<ChatMessage>(), repository.messages(general).first())
  }

  @Test
  fun admin_byTheOrganizer_isAllowed() = emulatorTest {
    signIn(organizer)

    repository.send(admin, "Briefing of the managers at 17:00")

    assertEquals(
        listOf("Briefing of the managers at 17:00"),
        repository.messages(admin).first().texts(),
    )
  }

  @Test
  fun admin_byAMemberWhoManagesNoTeam_failsWithNotAllowed() = emulatorTest {
    signIn(member)
    // The general channel of the same event is open to them.
    repository.send(general, "Hello everyone")

    assertFailsWith<ChatRepositoryException.NotAllowed> { repository.messages(admin).first() }
    assertFailsWith<ChatRepositoryException.NotAllowed> { repository.send(admin, "Hello managers") }
  }

  /** Like leaving a team: losing the management ends an open observation of the admin channel. */
  @Test
  fun admin_afterNoLongerManagingATeam_failsWithNotAllowed() = emulatorTest {
    signIn(manager)
    var replaced = false

    val failure = runCatching {
      step("denial") {
        repository.messages(admin).collect {
          if (replaced) return@collect
          replaced = true
          // Through the admin API, so the manager stays signed in: their entry no longer lists
          // a team, as when they are replaced.
          FirestoreEmulatorAdmin.deleteDocument(managerEntryPath)
          FirestoreEmulatorAdmin.createDocument(
              managerEntryPath,
              mapOf("teamIds" to emptyList<String>()),
          )
          // The rules are checked again when the query's result changes.
          messageAsAdmin("after", organizer, "Briefing at 17:00", Instant.now(), adminPath)
        }
      }
    }

    assertTrue("the listener never emitted", replaced)
    assertTrue(
        "Expected NotAllowed, got ${failure.exceptionOrNull()}",
        failure.exceptionOrNull() is ChatRepositoryException.NotAllowed,
    )
  }

  @Test
  fun latest_emitsNullThenTheNewestMessage() = emulatorTest {
    signIn(member)
    assertLatestFollowsTheChannel(channel, teamPath)
  }

  /**
   * The promise of [ChatRepository.latest] offline: a pending message has no server time yet, and
   * still comes before an older confirmed one, at once, then again once the server confirms it.
   */
  @Test
  fun latest_whileOffline_emitsThePendingMessageThenConfirmsIt() =
      emulatorTest(OFFLINE_TIMEOUT_MILLIS) {
        messageAsAdmin("old", organizer, "Old", Instant.now().minus(Duration.ofHours(1)))
        signIn(member)
        coroutineScope {
          val emissions = repository.latest(channel).produceIn(this)
          try {
            assertEquals("Old", emissions.receiveUntil { it != null }?.text)
            db.disableNetwork().await()
            val sending =
                async(start = CoroutineStart.UNDISPATCHED) {
                  runCatching { repository.send(channel, "Hello team") }
                }

            val pending = emissions.receive()
            assertEquals("Hello team", pending?.text)
            assertTrue("an unsent message must be marked pending", pending?.pending == true)
            step("offline send") { sending.await() }

            db.enableNetwork().await()
            val confirmed = emissions.receiveUntil { it?.pending == false }
            assertEquals(pending?.id, confirmed?.id)
          } finally {
            db.enableNetwork().await()
            db.waitForPendingWrites().await()
            emissions.cancel()
          }
        }
      }

  @Test
  fun latest_byAnOutsider_failsWithNotAllowed() = emulatorTest {
    signIn(outsider)

    assertFailsWith<ChatRepositoryException.NotAllowed> { repository.latest(channel).first() }
  }

  @Test
  fun general_latest_emitsNullThenTheNewestMessage() = emulatorTest {
    signIn(member)
    assertLatestFollowsTheChannel(general, generalPath)
  }

  @Test
  fun general_latest_byAnOutsider_failsWithNotAllowed() = emulatorTest {
    signIn(outsider)

    assertFailsWith<ChatRepositoryException.NotAllowed> { repository.latest(general).first() }
  }

  @Test
  fun admin_latest_emitsNullThenTheNewestMessage() = emulatorTest {
    signIn(manager)
    assertLatestFollowsTheChannel(admin, adminPath)
  }

  @Test
  fun admin_latest_byAMemberWhoManagesNoTeam_failsWithNotAllowed() = emulatorTest {
    signIn(member)

    assertFailsWith<ChatRepositoryException.NotAllowed> { repository.latest(admin).first() }
  }

  /**
   * The promise of [ChatRepository.send] offline: the message is listed at once as pending, the
   * call gives up with `Unavailable` rather than waiting, and the message still goes out once the
   * connection is back, which the flow reports by emitting it again, confirmed.
   */
  @Test
  fun send_whileOffline_listsThePendingMessageThenConfirmsItOnceOnline() =
      emulatorTest(OFFLINE_TIMEOUT_MILLIS) {
        signIn(member)
        coroutineScope {
          val emissions = repository.messages(channel).produceIn(this)
          try {
            assertEquals(emptyList<ChatMessage>(), emissions.receive())
            db.disableNetwork().await()
            val before = Instant.now()
            val sending =
                async(start = CoroutineStart.UNDISPATCHED) {
                  runCatching { repository.send(channel, "Hello team") }
                }

            val pending = emissions.receiveUntil { it.isNotEmpty() }.single()
            assertEquals("Hello team", pending.text)
            assertTrue("an unsent message must be marked pending", pending.pending)
            assertNear(before, pending.sentAt)
            val failure = step("offline send") { sending.await() }.exceptionOrNull()
            assertTrue(
                "Expected Unavailable, got $failure",
                failure is ChatRepositoryException.Unavailable,
            )

            db.enableNetwork().await()
            // Only its metadata changes when the server confirms it, which must still be emitted.
            val confirmed = emissions.receiveUntil { list -> list.none { it.pending } }.single()
            assertEquals(pending.id, confirmed.id)
            assertFalse(confirmed.pending)
          } finally {
            db.enableNetwork().await()
            db.waitForPendingWrites().await()
            emissions.cancel()
          }
        }
      }

  /**
   * Creates an event of [organizer] with the team [TEAM_ID], led by [manager], of [member], both
   * participants of the event. The manager is in the managers index, as the app writes it with the
   * team. The event and the team are named, as the notifications of an announcement read them.
   */
  private suspend fun event(): String {
    signIn(organizer)
    val ref = db.collection("events").document()
    paths += ref.path
    ref.set(mapOf("organizerId" to organizer.uid, "title" to "Summer Festival")).await()
    val team = ref.collection("teams").document(TEAM_ID)
    paths += team.path
    team
        .set(mapOf("name" to "Bar", "managerId" to manager.uid, "memberIds" to listOf(member.uid)))
        .await()
    paths += FirestoreEmulatorAdmin.createParticipants(ref.id, listOf(manager.uid, member.uid))
    val entry = "events/${ref.id}/managers/${manager.uid}"
    paths += entry
    FirestoreEmulatorAdmin.createDocument(entry, mapOf("teamIds" to listOf(TEAM_ID)))
    return ref.id
  }

  /**
   * Checks that [ChatRepository.latest] of [channel], stored at [channelPath], emits `null` while
   * it is empty, then the message the signed-in user sends, then a newer one sent by someone else,
   * but not an older one. The other messages go through the admin API, so the signed-in user keeps
   * their access.
   */
  private suspend fun assertLatestFollowsTheChannel(channel: ChatChannelId, channelPath: String) =
      coroutineScope {
        val emissions = repository.latest(channel).produceIn(this)
        try {
          assertEquals(null, emissions.receive())

          repository.send(channel, "  First  ")
          val first = emissions.receiveUntil { it?.pending == false }
          assertEquals("First", first?.text)
          assertEquals(auth.currentUser?.uid, first?.senderId)

          val now = Instant.now()
          // Older than the first message: the newest one stays the first message.
          messageAsAdmin("older", organizer, "Older", now.minus(Duration.ofHours(1)), channelPath)
          messageAsAdmin("newer", organizer, "Newer", now.plus(Duration.ofHours(1)), channelPath)
          assertEquals("Newer", emissions.receiveUntil { it?.id != first?.id }?.text)
        } finally {
          emissions.cancel()
        }
      }

  private val participantsPath
    get() = "eventParticipants/$eventId"

  private val managerEntryPath
    get() = "events/$eventId/managers/${manager.uid}"

  /**
   * Stores a message of [sender] sent at [sentAt] in the channel at [channelPath], whatever the
   * rules say about it.
   */
  private suspend fun messageAsAdmin(
      id: String,
      sender: Account,
      text: String,
      sentAt: Instant,
      channelPath: String = teamPath,
  ) {
    val path = "$channelPath/messages/$id"
    paths += path
    FirestoreEmulatorAdmin.createDocument(
        path,
        mapOf("senderId" to sender.uid, "text" to text, "sentAt" to sentAt),
    )
  }

  /**
   * The paths of every message of the team's, the general and the admin channels, read as the
   * organizer, who may read them all.
   */
  private suspend fun channelPaths(): List<String> {
    signIn(organizer)
    return listOf(teamPath, generalPath, adminPath).flatMap { channelPath ->
      db.collection("$channelPath/messages").get(Source.SERVER).await().documents.map {
        it.reference.path
      }
    }
  }

  private suspend fun account(): Account {
    val email = "team-chat-repo-${UUID.randomUUID()}@example.test"
    val password = "test-password-123"
    val user =
        checkNotNull(
            auth
                .signInForFirestore { auth.createUserWithEmailAndPassword(email, password).await() }
                .user
        )
    return Account(user.uid, EmailAuthProvider.getCredential(email, password))
  }

  private suspend fun signIn(user: Account) {
    auth.signInForFirestore { auth.signInWithCredential(user.credential).await() }
  }

  private fun List<ChatMessage>.texts() = map { it.text }

  /** Skips the emissions before the first one [predicate] accepts. */
  private suspend fun <T> ReceiveChannel<T>.receiveUntil(predicate: (T) -> Boolean): T {
    while (true) {
      val emission = receive()
      if (predicate(emission)) return emission
    }
  }

  private fun assertNear(expected: Instant, actual: Instant) {
    assertTrue(
        "Expected about $expected, got $actual",
        Duration.between(expected, actual).abs() <= CLOCK_TOLERANCE,
    )
  }

  private inline fun <reified T : Throwable> assertFailsWith(block: () -> Unit) {
    val failure = runCatching { block() }.exceptionOrNull()
    assertTrue("Expected ${T::class.simpleName}, got $failure", failure is T)
  }

  private data class Account(val uid: String, val credential: AuthCredential)

  private companion object {
    const val TEAM_ID = "team-bar"

    /**
     * Room for [FirestoreChatRepository.SEND_TIMEOUT_MILLIS] to expire for real, plus the round
     * trips around it: the default budget of an emulator test does not leave enough.
     */
    const val OFFLINE_TIMEOUT_MILLIS = 60_000L

    /**
     * Room to write a full channel, [ChatRules.MAX_MESSAGES] + 1 messages one request each, which
     * alone can take the default budget of an emulator test on the CI's emulator (#385).
     */
    const val FULL_CHANNEL_TIMEOUT_MILLIS = 90_000L

    /** The device and the emulator host keep their own clocks, so a little drift is allowed. */
    val CLOCK_TOLERANCE: Duration = Duration.ofMinutes(2)
  }
}
