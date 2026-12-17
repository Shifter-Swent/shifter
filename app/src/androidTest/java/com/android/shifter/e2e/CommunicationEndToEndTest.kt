// Co-authored-by: Codex <codex@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.e2e

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.R
import com.swent.shifter.e2e.EndToEndDriver.Companion.TIMEOUT_MILLIS
import com.swent.shifter.e2e.EndToEndDriver.GoogleAccount
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.model.chat.ChatChannelId
import com.swent.shifter.model.chat.ChatMessage
import com.swent.shifter.model.report.ReportReason
import com.swent.shifter.model.user.UserMode
import com.swent.shifter.ui.chat.BlockDialogTestTags
import com.swent.shifter.ui.chat.ChatChannelsTestTags
import com.swent.shifter.ui.chat.ChatTestTags
import com.swent.shifter.ui.chat.MessageActionsTestTags
import com.swent.shifter.ui.chat.ReportDialogTestTags
import com.swent.shifter.ui.components.JoinCodeCardTestTags
import com.swent.shifter.ui.event.CreateEventFlowTestTags
import com.swent.shifter.ui.events.MyEventsTestTags
import com.swent.shifter.ui.navigation.NavigationTestTags
import com.swent.shifter.ui.navigation.OrganizerTabs
import com.swent.shifter.ui.people.PeopleScreenTestTags
import com.swent.shifter.ui.people.ReportsTabTestTags
import com.swent.shifter.ui.team.TeamSetupScreenTestTags
import java.time.LocalDateTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The end-to-end flow of the Communication epic, through the whole app as three people use it on
 * one phone.
 *
 * An organizer creates an event and its team, and accepts two volunteers into it. The organizer
 * posts an announcement in the general channel, and one volunteer writes in the team's channel. The
 * other volunteer sees the channel's unread count, reads the announcement and the message, reports
 * the message and blocks its author, whose messages leave their screen. The organizer finally finds
 * the report in People → Reports and deletes the message for everyone.
 *
 * Everything goes through the screens and the production repositories, on the Auth and Firestore
 * emulators, driven by [EndToEndDriver]. Firestore is read along the way to check that what the
 * screens show is what was stored.
 */
@RunWith(AndroidJUnit4::class)
class CommunicationEndToEndTest {

  @get:Rule val composeTestRule = createAndroidComposeRule<ComponentActivity>()

  private val app = EndToEndDriver(composeTestRule)
  private val repositories = app.repositories

  private val organizer = GoogleAccount("Olga")
  private val author = GoogleAccount("Victor")
  private val reporter = GoogleAccount("Wanda")

  /** The ids of the people signed in, whose inboxes the announcement and requests write to. */
  private val userIds = mutableListOf<String>()

  @After
  fun tearDown() {
    try {
      // The notifications have ids of their own, so they are listed rather than registered.
      runBlocking {
        userIds.forEach { id ->
          app.createdPaths.addAll(
              0,
              FirestoreEmulatorAdmin.documentPaths("users/$id/notifications"),
          )
        }
      }
    } finally {
      app.cleanUp()
    }
  }

  @Test
  fun communication_fromTeamChatToHandledReport_deletesTheMessage() {
    app.launchApp()

    // ── 1. The organizer creates the event and its team, and accepts two volunteers ──
    val organizerId = app.signInAs(organizer, chooses = UserMode.ORGANIZER)
    userIds += organizerId
    val (eventId, teamId, joinCode) = createEventAndTeam(organizerId)
    val authorId = applyAs(author, joinCode, teamId)
    val reporterId = applyAs(reporter, joinCode, teamId)
    app.createdPaths.add(0, "eventParticipants/$eventId")
    for (id in listOf(authorId, reporterId)) {
      app.createdPaths.add(0, "events/$eventId/membershipRequests/$id")
    }

    app.signInAs(organizer, enters = UserMode.ORGANIZER)
    app.click(MyEventsTestTags.eventCard(eventId))
    app.acceptRequests(authorId, reporterId)
    assertEquals(
        listOf(authorId, reporterId).toSet(),
        runBlocking { repositories.teamRepository.getTeam(eventId, teamId) }?.memberIds?.toSet(),
    )

    // ── 2. The organizer posts an announcement in the general channel ──
    val general = ChatChannelId.General(eventId)
    openChannel(ChatChannelsTestTags.GENERAL)
    app.sendChatMessage(ANNOUNCEMENT, announcement = true)
    val announcement = messageOf(general) { it.text == ANNOUNCEMENT }
    app.createdPaths.add(0, "events/$eventId/channels/general/messages/${announcement.id}")
    assertTrue(announcement.announcement)
    assertEquals(organizerId, announcement.senderId)
    app.backTo(MyEventsTestTags.ORGANIZER_SCREEN)
    app.signOut()

    // ── 3. A volunteer writes in the team's channel ──
    val team = ChatChannelId.Team(eventId, teamId)
    app.signInAs(author)
    app.click(MyEventsTestTags.eventCard(eventId))
    openChannel(ChatChannelsTestTags.channel(teamId))
    app.sendChatMessage(MESSAGE)
    val message = messageOf(team) { it.text == MESSAGE }
    app.createdPaths.add(0, "events/$eventId/teams/$teamId/messages/${message.id}")
    // Only the organizer announces in the general channel, and only a manager in a team's. Checked
    // once the server has the message: the screen reads the team as it opens, so by then it knows
    // who manages it, and a toggle it would show for a manager is there. The title is no sign of
    // it, as the channel's row already gives the team's name.
    composeTestRule.onNodeWithTag(ChatTestTags.ANNOUNCEMENT_TOGGLE).assertDoesNotExist()
    assertEquals(authorId, message.senderId)
    assertFalse(message.announcement)
    app.backTo(MyEventsTestTags.STAFF_SCREEN)
    app.signOut()

    // ── 4. The other volunteer sees the unread message and the announcement ──
    app.signInAs(reporter)
    app.click(MyEventsTestTags.eventCard(eventId))
    app.click(NavigationTestTags.CHAT_TAB)
    val teamRow = ChatChannelsTestTags.channel(teamId)
    // The row merges its preview into itself, and reads the count of its badge as its state.
    val preview = app.context.getString(R.string.chat_channels_preview, author.name, MESSAGE)
    val oneUnread = app.context.resources.getQuantityString(R.plurals.chat_channels_unread, 1, 1)
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      app.textOrNull(ChatChannelsTestTags.preview(teamRow), useUnmergedTree = true) == preview &&
          composeTestRule
              .onAllNodes(
                  hasTestTag(teamRow) and
                      SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, oneUnread)
              )
              .fetchSemanticsNodes()
              .isNotEmpty()
    }
    app.waitForNode(ChatChannelsTestTags.unread(teamRow), useUnmergedTree = true)

    app.click(ChatChannelsTestTags.GENERAL)
    app.waitForNode(ChatTestTags.message(announcement.id))
    // The card merges its "Announcement" label into itself.
    app.waitForNode(ChatTestTags.announcementTag(announcement.id), useUnmergedTree = true)
    app.backTo(ChatChannelsTestTags.LIST)

    // ── 5. They report the message, then block its author, whose messages leave the channel ──
    app.click(teamRow)
    app.openMessageActions(message.id)
    app.click(MessageActionsTestTags.REPORT)
    app.click(ReportDialogTestTags.reason(ReportReason.HARASSMENT))
    app.click(ReportDialogTestTags.SEND)
    val report = "events/$eventId/reports/${message.id}_$reporterId"
    app.createdPaths.add(0, report)
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      runBlocking { FirestoreEmulatorAdmin.documentExists(report) }
    }

    app.openMessageActions(message.id)
    app.click(MessageActionsTestTags.BLOCK)
    app.click(BlockDialogTestTags.CONFIRM)
    app.createdPaths.add(0, "users/$reporterId/blockedUsers/$authorId")
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule
          .onAllNodesWithTag(ChatTestTags.message(message.id))
          .fetchSemanticsNodes()
          .isEmpty()
    }
    app.waitForNode(ChatTestTags.EMPTY)
    val blocked = runBlocking {
      withTimeout(TIMEOUT_MILLIS) { repositories.blockRepository.blocked(reporterId).first() }
    }
    assertEquals(listOf(authorId), blocked.map { it.userId })
    app.backTo(MyEventsTestTags.STAFF_SCREEN)
    app.signOut()

    // ── 6. The organizer deletes the reported message from People → Reports ──
    app.signInAs(organizer, enters = UserMode.ORGANIZER)
    app.click(MyEventsTestTags.eventCard(eventId))
    app.click(OrganizerTabs.People.testTag)
    app.click(PeopleScreenTestTags.REPORTS_TAB)
    app.waitForNode(ReportsTabTestTags.card(message.id))
    app.click(ReportsTabTestTags.deleteMessage(message.id))
    app.waitForNode(ReportsTabTestTags.EMPTY)

    // The message stays in the channel, removed and without its text, and its report is handled.
    // The text is checked on the server's document: the app reads a removed message with an empty
    // text whatever the document holds.
    messageOf(team) { it.id == message.id && it.removed }
    val stored = runBlocking {
      FirestoreEmulatorAdmin.fieldNames("events/$eventId/teams/$teamId/messages/${message.id}")
    }
    assertTrue("the removed message is kept, as $stored", stored != null && "removed" in stored)
    assertFalse("the removed message's text is deleted, as $stored", "text" in stored.orEmpty())
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      !runBlocking { FirestoreEmulatorAdmin.documentExists(report) }
    }
  }

  /**
   * Creates the event and its team from the organizer's events, and returns their ids and the join
   * code the screen shows. Signs out at the end.
   */
  private fun createEventAndTeam(organizerId: String): Triple<String, String, String> {
    app.click(MyEventsTestTags.CREATE_EVENT_BUTTON)
    app.fillAndSubmitEventForm(
        "Paléo Festival",
        start = LocalDateTime.of(2099, 7, 21, 14, 0),
        end = LocalDateTime.of(2099, 7, 26, 23, 30),
    )
    app.waitForNode(JoinCodeCardTestTags.CODE)
    val event = runBlocking {
      repositories.eventRepository.getEventsByOrganizer(organizerId).single()
    }
    app.createdPaths += "events/${event.id}"

    val joinCode = app.textOf(composeTestRule.onNodeWithTag(JoinCodeCardTestTags.CODE))
    // Closing the code opens the teams of the event, which volunteers pick when they apply.
    app.click(CreateEventFlowTestTags.DONE_BUTTON)
    app.waitForNode(TeamSetupScreenTestTags.ACTIVE_FORM)

    app.createTeam("Logistics")
    val team = runBlocking { repositories.teamRepository.getTeamsByEvent(event.id).single() }
    // Deleted before its event, as Firestore does not cascade the deletion.
    app.createdPaths.add(0, "events/${event.id}/teams/${team.id}")
    app.waitForNode(TeamSetupScreenTestTags.savedTeam(team.id))
    app.click(TeamSetupScreenTestTags.PROCEED_BUTTON)
    app.waitForNode(MyEventsTestTags.eventCard(event.id))
    app.signOut()
    return Triple(event.id, team.id, joinCode)
  }

  /** Signs [account] in, applies to [teamId] with [joinCode], signs out, and returns their id. */
  private fun applyAs(account: GoogleAccount, joinCode: String, teamId: String): String {
    val id = app.signInAs(account)
    userIds += id
    app.waitForNode(MyEventsTestTags.EMPTY_STATE)
    app.applyWithCode(joinCode, "Paléo Festival", teamId)
    app.backTo(MyEventsTestTags.STAFF_SCREEN)
    app.signOut()
    return id
  }

  /** From the event on screen, opens the Chat tab, then the channel of the row tagged [row]. */
  private fun openChannel(row: String) {
    app.click(NavigationTestTags.CHAT_TAB)
    app.click(row)
    app.waitForNode(ChatTestTags.INPUT)
  }

  /**
   * The first message of [channel] that matches [predicate], once the server has it, as the
   * signed-in user may read it: not a copy only this phone holds.
   */
  private fun messageOf(channel: ChatChannelId, predicate: (ChatMessage) -> Boolean): ChatMessage =
      runBlocking {
        withTimeout(TIMEOUT_MILLIS) {
          repositories.chatRepository.messages(channel).first { messages ->
            messages.any { !it.pending && predicate(it) }
          }
        }
      }
      .first { !it.pending && predicate(it) }

  private companion object {
    const val ANNOUNCEMENT = "Gates open at 18:00"
    const val MESSAGE = "Who brings the cables?"
  }
}
