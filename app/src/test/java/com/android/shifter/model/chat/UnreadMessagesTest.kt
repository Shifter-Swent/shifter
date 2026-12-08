// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.chat

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

/** Covers [countUnread]. */
class UnreadMessagesTest {

  @Test
  fun countUnread_withNoMarker_countsEveryMessageFromOthers() {
    val messages = listOf(message(BOB, 0), message(ME, 1), message(CAROL, 2))

    assertEquals(2, countUnread(messages, ME, lastRead = null, blockedIds = emptySet()))
  }

  @Test
  fun countUnread_countsTheMessagesFromOthersAfterTheMarker() {
    val messages = listOf(message(BOB, 0), message(BOB, 10), message(CAROL, 20))

    assertEquals(
        2,
        countUnread(messages, ME, lastRead = NOON.plusSeconds(5), blockedIds = emptySet()),
    )
  }

  @Test
  fun countUnread_ignoresYourOwnMessages() {
    val messages = listOf(message(ME, 10), message(ME, 20), message(BOB, 30))

    assertEquals(1, countUnread(messages, ME, lastRead = NOON, blockedIds = emptySet()))
  }

  /** The marker is the last message read: it and every one before it are read. */
  @Test
  fun countUnread_ignoresTheMessagesUpToTheMarker() {
    val messages = listOf(message(BOB, -10), message(BOB, 0), message(BOB, 10))

    assertEquals(1, countUnread(messages, ME, lastRead = NOON, blockedIds = emptySet()))
  }

  @Test
  fun countUnread_ignoresAPendingMessage() {
    val messages = listOf(message(BOB, 10).copy(pending = true), message(BOB, 20))

    assertEquals(1, countUnread(messages, ME, lastRead = NOON, blockedIds = emptySet()))
  }

  /** The chat hides the messages of the people the user blocked, so they are never unread. */
  @Test
  fun countUnread_ignoresTheMessagesOfBlockedPeople() {
    val messages = listOf(message(BOB, 10), message(CAROL, 20), message(BOB, 30))

    assertEquals(1, countUnread(messages, ME, lastRead = NOON, blockedIds = setOf(BOB)))
  }

  /** A removed message only says a message was deleted: there is nothing left to read (#694). */
  @Test
  fun countUnread_ignoresARemovedMessage() {
    val messages = listOf(message(BOB, 10).copy(text = "", removed = true), message(BOB, 20))

    assertEquals(1, countUnread(messages, ME, lastRead = NOON, blockedIds = emptySet()))
  }

  @Test
  fun countUnread_withNoMessages_isZero() {
    assertEquals(0, countUnread(emptyList(), ME, lastRead = null, blockedIds = emptySet()))
  }

  private fun message(senderId: String, secondsAfterNoon: Long) =
      ChatMessage(
          id = "m$secondsAfterNoon-$senderId",
          senderId = senderId,
          text = "Hello",
          sentAt = NOON.plusSeconds(secondsAfterNoon),
      )

  private companion object {
    const val ME = "me"
    const val BOB = "bob"
    const val CAROL = "carol"
    val NOON: Instant = Instant.parse("2026-11-30T12:00:00Z")
  }
}
