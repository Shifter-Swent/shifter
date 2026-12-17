// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.people

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.swent.shifter.R
import com.swent.shifter.model.membership.AvailabilitySlot
import com.swent.shifter.model.membership.MembershipRequest
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.time.MinuteClock
import com.swent.shifter.ui.components.ActionFailure
import com.swent.shifter.ui.membership.FailedDecision
import com.swent.shifter.ui.membership.JustRejected
import com.swent.shifter.ui.membership.MembershipRequestCard
import com.swent.shifter.ui.membership.MembershipRequestItemUIState
import com.swent.shifter.ui.membership.MembershipRequestUIState
import com.swent.shifter.ui.membership.MembershipRequestsScreen
import com.swent.shifter.ui.membership.MembershipRequestsTestTags
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PeopleScreenTest {
  @get:Rule val compose = createComposeRule()

  /** A clock stopped at the start of the test: these tests do not watch the dates age. */
  private val clock =
      object : MinuteClock {
        private val start = Instant.now()

        override fun now(): Instant = start

        override val ticks = flowOf(start)
      }
  private val item =
      MembershipRequestItemUIState(
          MembershipRequest(
              id = "alice",
              userId = "alice",
              teamId = "bar",
              availability =
                  listOf(AvailabilitySlot(Instant.EPOCH, Instant.EPOCH.plusSeconds(3600))),
              createdAt = Instant.EPOCH,
          ),
          "Alice Martin",
      )
  private val withoutShifts =
      item.copy(request = item.request.copy(id = "bob", userId = "bob"), displayName = "Bob Rossi")

  @Test
  fun tabs_showRequestsAndButtonsSendApplicantUid() {
    var accepted: String? = null
    var rejected: String? = null
    compose.setContent {
      MaterialTheme {
        PeopleScreen(
            uiState = MembershipRequestUIState(requests = listOf(item), isLoading = false),
            onAccept = { accepted = it },
            onReject = { rejected = it },
            onRetry = {},
            participants = ParticipantsUiState(),
            onReloadParticipants = {},
            onAppointManager = { _, _ -> },
            onRemoveManager = {},
            onMoveToTeam = { _, _ -> },
            eventTitle = "City Marathon",
            onManagerChangeFailureShown = {},
            onSelectTeamFilter = {},
            clock = clock,
        )
      }
    }
    compose.onNodeWithText("Participants").assertIsSelected()
    compose.onNodeWithText("Requests").performClick()
    compose.onNodeWithText("Alice Martin").assertIsDisplayed()
    compose.onNodeWithText("Accept").performClick()
    compose.onNodeWithText("Reject").performClick()
    compose.runOnIdle {
      assertEquals("alice", accepted)
      assertEquals("alice", rejected)
    }
    compose.onNodeWithText("Participants").performClick()
    compose.onNodeWithText("Alice Martin").assertDoesNotExist()
  }

  @Test
  fun requests_ofAnEndedEvent_hideAcceptButKeepTheRequest() {
    compose.setContent {
      MaterialTheme {
        MembershipRequestsScreen(
            uiState =
                MembershipRequestUIState(
                    requests = listOf(item),
                    isLoading = false,
                    hasEnded = true,
                ),
            onAccept = {},
            onReject = {},
            onRetry = {},
            onSelectTeamFilter = {},
            now = Instant.now(),
        )
      }
    }

    compose.onNodeWithTag(MembershipRequestsTestTags.card("alice")).assertIsDisplayed()
    compose.onNodeWithText("Reject").assertIsDisplayed()
    compose.onNodeWithTag(MembershipRequestsTestTags.acceptButton("alice")).assertDoesNotExist()
  }

  @Test
  fun requestCard_unfoldsTheChosenShiftsInOrderThenFoldsThem() {
    val zurich = ZoneId.of("Europe/Zurich")
    fun at(day: Int, hour: Int) = LocalDateTime.of(2026, 7, day, hour, 0).atZone(zurich).toInstant()
    // Friday 3 July 2026, 18–20, then Saturday 10–14 (two shifts joined).
    val chosen =
        item.copy(
            shifts =
                listOf(
                    AvailabilitySlot(at(3, 18), at(3, 20)),
                    AvailabilitySlot(at(4, 10), at(4, 14)),
                ),
            shiftCount = 3,
        )
    compose.setContent {
      MaterialTheme {
        Column {
          MembershipRequestCard(
              chosen,
              false,
              {},
              {},
              canAccept = true,
              now = Instant.now(),
              zone = zurich,
          )
          MembershipRequestCard(
              withoutShifts,
              false,
              {},
              {},
              canAccept = true,
              now = Instant.now(),
              zone = zurich,
          )
        }
      }
    }

    val fold = compose.onNodeWithTag(MembershipRequestsTestTags.shiftsFold("alice"))
    fold.assertTextContains("6 hours").assertTextContains("Fri 3, Sat 4")
    fold.assert(stateIs("Collapsed")).assert(clickLabelIs("Show the shifts"))
    fold.assert(SemanticsMatcher.keyIsDefined(SemanticsActions.Expand))
    compose.onNodeWithTag(MembershipRequestsTestTags.shiftRow("alice", 0)).assertDoesNotExist()
    compose.onNodeWithTag(MembershipRequestsTestTags.shiftsFold("bob")).assertDoesNotExist()

    fold.performClick()

    fold.assertTextContains("3 shifts")
    fold.assert(stateIs("Expanded")).assert(clickLabelIs("Hide the shifts"))
    fold.assert(SemanticsMatcher.keyIsDefined(SemanticsActions.Collapse))
    compose
        .onNodeWithTag(MembershipRequestsTestTags.shiftRow("alice", 0))
        .assertTextContains("Fri 3: 18h – 20h")
        .assertTextContains("2 hours")
    compose
        .onNodeWithTag(MembershipRequestsTestTags.shiftRow("alice", 1))
        .assertTextContains("Sat 4: 10h – 14h")
        .assertTextContains("4 hours")
    compose.onNodeWithTag(MembershipRequestsTestTags.shiftRow("alice", 2)).assertDoesNotExist()

    // TalkBack folds them back with the collapse action, as with a click.
    fold.performSemanticsAction(SemanticsActions.Collapse)

    fold.assertTextContains("6 hours").assert(stateIs("Collapsed"))
    compose.onNodeWithTag(MembershipRequestsTestTags.shiftRow("alice", 0)).assertDoesNotExist()
  }

  private fun stateIs(state: String) =
      SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, state)

  private fun clickLabelIs(label: String) =
      SemanticsMatcher("has the click label $label") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == label
      }

  @Test
  fun participantsTab_showsTheParticipantsAndReloadsThemOnlyWhenComingBack() {
    var reloads = 0
    compose.setContent {
      MaterialTheme {
        PeopleScreen(
            uiState = MembershipRequestUIState(isLoading = false),
            onAccept = {},
            onReject = {},
            onRetry = {},
            participants =
                ParticipantsUiState(
                    groups =
                        listOf(ParticipantGroup(null, listOf(ParticipantItem("bob", "Bob", false))))
                ),
            onReloadParticipants = { reloads++ },
            onAppointManager = { _, _ -> },
            onRemoveManager = {},
            onMoveToTeam = { _, _ -> },
            eventTitle = "City Marathon",
            onManagerChangeFailureShown = {},
            onSelectTeamFilter = {},
            clock = clock,
        )
      }
    }
    compose.onNodeWithTag(ParticipantsListTestTags.participantCard("bob")).assertIsDisplayed()
    compose.onNodeWithText("Participants").performClick()
    compose.runOnIdle { assertEquals(0, reloads) }

    compose.onNodeWithText("Requests").performClick()
    compose.onNodeWithText("Participants").performClick()

    compose.runOnIdle { assertEquals(1, reloads) }
    compose.onNodeWithTag(ParticipantsListTestTags.participantCard("bob")).assertIsDisplayed()
  }

  private val bar =
      Team(
          id = "bar",
          eventId = "event",
          name = "Bar",
          description = "Serve drinks",
          icon = "wine",
          managerId = "ann",
          memberIds = listOf("bob"),
          createdAt = Instant.EPOCH,
      )
  private val kitchen =
      bar.copy(id = "kitchen", name = "Kitchen", managerId = null, memberIds = emptyList())
  private val cat = ParticipantItem("cat", "Cat Diaz", isManager = false)
  private val ann = ParticipantItem("ann", "Ann Lee", isManager = true)
  private val bob = ParticipantItem("bob", "Bob Rossi", isManager = false)

  /** The Participants tab of Bar, managed by Ann, recording the confirmed changes. */
  private fun setParticipants(
      onAppointManager: (String, String) -> Unit = { _, _ -> },
      onRemoveManager: (String) -> Unit = {},
      onMoveToTeam: (String, String) -> Unit = { _, _ -> },
  ) {
    compose.setContent {
      MaterialTheme {
        PeopleScreen(
            uiState = MembershipRequestUIState(isLoading = false),
            onAccept = {},
            onReject = {},
            onRetry = {},
            participants =
                ParticipantsUiState(
                    groups =
                        listOf(
                            ParticipantGroup(bar, listOf(ann, bob)),
                            ParticipantGroup(kitchen, emptyList()),
                            ParticipantGroup(null, listOf(cat)),
                        )
                ),
            onReloadParticipants = {},
            onAppointManager = onAppointManager,
            onRemoveManager = onRemoveManager,
            onMoveToTeam = onMoveToTeam,
            eventTitle = "City Marathon",
            onManagerChangeFailureShown = {},
            onSelectTeamFilter = {},
            clock = clock,
        )
      }
    }
  }

  /** Unfolds the card of [userId] and taps its manager action, as the organizer does. */
  private fun unfoldAndAct(userId: String) {
    compose.onNodeWithTag(ParticipantsListTestTags.participantCard(userId)).performClick()
    compose.onNodeWithTag(ParticipantsListTestTags.managerButton(userId)).performClick()
  }

  @Test
  fun changeTeam_thenPickATeam_movesTheVolunteerThere() {
    var moved: Pair<String, String>? = null
    setParticipants(onMoveToTeam = { userId, teamId -> moved = userId to teamId })

    compose.onNodeWithTag(ParticipantsListTestTags.participantCard("bob")).performClick()
    compose.onNodeWithTag(ParticipantsListTestTags.moveButton("bob")).performClick()
    compose.onNodeWithText("Move Bob Rossi").assertIsDisplayed()
    compose.onNodeWithText("Bob Rossi leaves Bar and its next missions.").assertIsDisplayed()
    // Bar is the team he is in, so only Kitchen is offered.
    compose.onNodeWithTag(MoveDialogTestTags.teamOption("bar")).assertDoesNotExist()
    compose.onNodeWithTag(MoveDialogTestTags.CONFIRM_BUTTON).assertIsNotEnabled()
    compose.onNodeWithTag(MoveDialogTestTags.teamOption("kitchen")).performClick()
    compose.onNodeWithTag(MoveDialogTestTags.CONFIRM_BUTTON).performClick()

    compose.runOnIdle { assertEquals("bob" to "kitchen", moved) }
    compose.onNodeWithTag(MoveDialogTestTags.DIALOG).assertDoesNotExist()
  }

  @Test
  fun addToATeam_ofAVolunteerWithoutTeam_offersEveryTeam() {
    var moved: Pair<String, String>? = null
    setParticipants(onMoveToTeam = { userId, teamId -> moved = userId to teamId })

    compose.onNodeWithTag(ParticipantsListTestTags.participantCard("cat")).performScrollTo()
    compose.onNodeWithTag(ParticipantsListTestTags.participantCard("cat")).performClick()
    compose.onNodeWithTag(ParticipantsListTestTags.moveButton("cat")).performClick()
    compose.onNodeWithText("Add Cat Diaz to a team").assertIsDisplayed()
    compose.onNodeWithTag(MoveDialogTestTags.teamOption("kitchen")).assertIsDisplayed()
    compose.onNodeWithTag(MoveDialogTestTags.teamOption("bar")).performClick()
    compose.onNodeWithTag(MoveDialogTestTags.CONFIRM_BUTTON).performClick()

    compose.runOnIdle { assertEquals("cat" to "bar", moved) }
  }

  @Test
  fun changeTeam_thenCancel_movesNobody() {
    var moves = 0
    setParticipants(onMoveToTeam = { _, _ -> moves++ })

    compose.onNodeWithTag(ParticipantsListTestTags.participantCard("bob")).performClick()
    compose.onNodeWithTag(ParticipantsListTestTags.moveButton("bob")).performClick()
    compose.onNodeWithTag(MoveDialogTestTags.CANCEL_BUTTON).performClick()

    compose.onNodeWithTag(MoveDialogTestTags.DIALOG).assertDoesNotExist()
    compose.runOnIdle { assertEquals(0, moves) }
  }

  @Test
  fun makeManager_thenConfirm_appointsThemAndSaysWhoGoesBack() {
    var appointed: Pair<String, String>? = null
    setParticipants(onAppointManager = { teamId, userId -> appointed = teamId to userId })

    unfoldAndAct("bob")
    compose.onNodeWithText("Make Bob Rossi manager?").assertIsDisplayed()
    compose
        .onNodeWithText("Bob Rossi will manage Bar, and Ann Lee goes back to the team.")
        .assertIsDisplayed()
    compose.onNodeWithTag(ManagerDialogTestTags.CONFIRM_BUTTON).performClick()

    compose.runOnIdle { assertEquals("bar" to "bob", appointed) }
    compose.onNodeWithTag(ManagerDialogTestTags.DIALOG).assertDoesNotExist()
  }

  @Test
  fun stopManaging_thenConfirm_removesThem() {
    var removed: String? = null
    setParticipants(onRemoveManager = { removed = it })

    unfoldAndAct("ann")
    compose.onNodeWithText("Remove Ann Lee as manager?").assertIsDisplayed()
    compose.onNodeWithText("Ann Lee goes back to the members of Bar.").assertIsDisplayed()
    compose.onNodeWithTag(ManagerDialogTestTags.CONFIRM_BUTTON).performClick()

    compose.runOnIdle { assertEquals("bar", removed) }
  }

  @Test
  fun makeManager_thenCancel_changesNothing() {
    var changes = 0
    setParticipants(onAppointManager = { _, _ -> changes++ }, onRemoveManager = { changes++ })

    unfoldAndAct("bob")
    compose.onNodeWithTag(ManagerDialogTestTags.CANCEL_BUTTON).performClick()

    compose.onNodeWithTag(ManagerDialogTestTags.DIALOG).assertDoesNotExist()
    compose.runOnIdle { assertEquals(0, changes) }
  }

  @Test
  fun participantGoneFromTheList_closesTheDialog() {
    var participants by
        mutableStateOf(
            ParticipantsUiState(groups = listOf(ParticipantGroup(bar, listOf(ann, bob))))
        )
    compose.setContent {
      MaterialTheme {
        PeopleScreen(
            uiState = MembershipRequestUIState(isLoading = false),
            onAccept = {},
            onReject = {},
            onRetry = {},
            participants = participants,
            onReloadParticipants = {},
            onAppointManager = { _, _ -> },
            onRemoveManager = {},
            onMoveToTeam = { _, _ -> },
            eventTitle = "City Marathon",
            onManagerChangeFailureShown = {},
            onSelectTeamFilter = {},
            clock = clock,
        )
      }
    }
    unfoldAndAct("bob")
    compose.onNodeWithTag(ManagerDialogTestTags.DIALOG).assertIsDisplayed()

    // A reload no longer lists Bob, e.g. because he withdrew meanwhile.
    participants = ParticipantsUiState(groups = listOf(ParticipantGroup(bar, listOf(ann))))

    compose.onNodeWithTag(ManagerDialogTestTags.DIALOG).assertDoesNotExist()
  }

  /** The Participants tab in [state], recording what the screen reports. */
  private fun setParticipantsState(
      state: () -> ParticipantsUiState,
      onAppointManager: (String, String) -> Unit = { _, _ -> },
      onRemoveManager: (String) -> Unit = {},
      onFailureShown: () -> Unit = {},
  ) {
    compose.setContent {
      MaterialTheme {
        PeopleScreen(
            uiState = MembershipRequestUIState(isLoading = false),
            onAccept = {},
            onReject = {},
            onRetry = {},
            participants = state(),
            onReloadParticipants = {},
            onAppointManager = onAppointManager,
            onRemoveManager = onRemoveManager,
            onMoveToTeam = { _, _ -> },
            eventTitle = "City Marathon",
            onManagerChangeFailureShown = onFailureShown,
            onSelectTeamFilter = {},
            clock = clock,
        )
      }
    }
  }

  /** The requests in [state], recording what the screen reports of its rejection snackbar. */
  private fun setRequestsState(
      state: () -> MembershipRequestUIState,
      onUndoRejection: (String) -> Unit = {},
      onRejectionShown: (JustRejected) -> Unit = {},
  ) {
    compose.setContent {
      MaterialTheme {
        PeopleScreen(
            uiState = state(),
            onAccept = {},
            onReject = {},
            onRetry = {},
            participants = ParticipantsUiState(),
            onReloadParticipants = {},
            onAppointManager = { _, _ -> },
            onRemoveManager = {},
            onMoveToTeam = { _, _ -> },
            eventTitle = "City Marathon",
            onManagerChangeFailureShown = {},
            onSelectTeamFilter = {},
            clock = clock,
            onUndoRejection = onUndoRejection,
            onRejectionShown = onRejectionShown,
        )
      }
    }
  }

  @Test
  fun rejection_showsTheSnackbar_andItsUndoUndoesIt() {
    var state by
        mutableStateOf(
            MembershipRequestUIState(
                isLoading = false,
                justRejected = JustRejected("alice", "Alice Martin"),
            )
        )
    val undone = mutableListOf<String>()
    var shown = 0
    setRequestsState(
        state = { state },
        onUndoRejection = { undone += it },
        onRejectionShown = {
          shown++
          state = state.copy(justRejected = null)
        },
    )

    compose.onNodeWithText("Alice Martin rejected").assertIsDisplayed()
    compose.onNodeWithText("Undo").performClick()

    compose.runOnIdle {
      assertEquals(listOf("alice"), undone)
      assertEquals(1, shown)
    }
    compose.onNodeWithText("Alice Martin rejected").assertDoesNotExist()
  }

  @Test
  fun rejection_whenTheSnackbarGoesAway_undoesNothing() {
    val undone = mutableListOf<String>()
    var shown = 0
    setRequestsState(
        state = {
          MembershipRequestUIState(
              isLoading = false,
              justRejected = JustRejected("alice", "Alice Martin"),
          )
        },
        onUndoRejection = { undone += it },
        onRejectionShown = { shown++ },
    )
    compose.onNodeWithText("Alice Martin rejected").assertIsDisplayed()

    // The long duration of a Snackbar: with the default of an action, it would never end.
    compose.mainClock.advanceTimeBy(11_000)

    compose.runOnIdle {
      assertEquals(1, shown)
      assertEquals(emptyList<String>(), undone)
    }
  }

  @Test
  fun rejection_cutShortByANewerOne_saysTheOlderShown() {
    // The effect of alice's offer is cancelled when bob's replaces it: alice's is still said shown,
    // so it never comes back, and bob's is offered in its turn.
    var state by
        mutableStateOf(
            MembershipRequestUIState(
                isLoading = false,
                justRejected = JustRejected("alice", "Alice Martin"),
            )
        )
    val shown = mutableListOf<String>()
    setRequestsState(state = { state }, onRejectionShown = { shown += it.userId })
    compose.onNodeWithText("Alice Martin rejected").assertIsDisplayed()

    state = state.copy(justRejected = JustRejected("bob", "Bob Durand"))

    compose.onNodeWithText("Bob Durand rejected").assertIsDisplayed()
    compose.runOnIdle { assertEquals(listOf("alice"), shown) }
  }

  @Test
  fun requestsTab_offersNoUndoOnTheDecidedRows() {
    val rejected =
        item.copy(
            request = item.request.copy(status = MembershipRequestStatus.REJECTED),
            teamName = "Bar",
        )
    setRequestsState(
        state = { MembershipRequestUIState(requests = listOf(rejected), isLoading = false) }
    )
    compose.onNodeWithTag(PeopleScreenTestTags.REQUESTS_TAB).performClick()

    compose.onNodeWithTag(MembershipRequestsTestTags.decided("alice")).assertExists()
    compose.onNodeWithText("Undo").assertDoesNotExist()
  }

  private fun failed(managerId: String?, canRetry: Boolean) =
      ParticipantsUiState(
          groups = listOf(ParticipantGroup(bar, listOf(ann, bob))),
          managerChangeFailure = ActionFailure(FailedManagerChange("bar", managerId), canRetry),
      )

  @Test
  fun failedAppointment_showsASnackbarWhoseRetryAppointsAgain() {
    var appointed: Pair<String, String>? = null
    var shown = 0
    setParticipantsState(
        state = { failed("bob", canRetry = true) },
        onAppointManager = { teamId, userId -> appointed = teamId to userId },
        onFailureShown = { shown++ },
    )

    compose.onNodeWithText("The manager could not be changed").assertIsDisplayed()
    compose.onNodeWithText("Retry").performClick()

    compose.runOnIdle {
      assertEquals("bar" to "bob", appointed)
      assertEquals(1, shown)
    }
  }

  @Test
  fun makeManagerFromTheCard_thatFails_showsTheSnackbarAndRetriesTheSameChange() {
    val loaded = ParticipantsUiState(groups = listOf(ParticipantGroup(bar, listOf(ann, bob))))
    var participants by mutableStateOf(loaded)
    val appointed = mutableListOf<Pair<String, String>>()
    setParticipantsState(
        state = { participants },
        onAppointManager = { teamId, userId ->
          appointed += teamId to userId
          participants =
              loaded.copy(managerChangeFailure = ActionFailure(FailedManagerChange(teamId, userId)))
        },
        onFailureShown = { participants = participants.copy(managerChangeFailure = null) },
    )

    unfoldAndAct("bob")
    compose.onNodeWithTag(ManagerDialogTestTags.CONFIRM_BUTTON).performClick()
    compose.onNodeWithText("The manager could not be changed").assertIsDisplayed()
    compose.onNodeWithText("Retry").performClick()

    compose.runOnIdle { assertEquals(listOf("bar" to "bob", "bar" to "bob"), appointed) }
  }

  @Test
  fun failedRemoval_showsASnackbarWhoseRetryRemovesAgain() {
    var removed: String? = null
    setParticipantsState(
        state = { failed(null, canRetry = true) },
        onRemoveManager = { removed = it },
    )

    compose.onNodeWithText("Retry").performClick()

    compose.runOnIdle { assertEquals("bar", removed) }
  }

  @Test
  fun failedChange_withoutRetrying_endsAndIsReportedAsShown() {
    var changes = 0
    var shown = 0
    setParticipantsState(
        state = { failed("bob", canRetry = true) },
        onAppointManager = { _, _ -> changes++ },
        onFailureShown = { shown++ },
    )
    compose.onNodeWithText("Retry").assertIsDisplayed()

    // The long duration of a Snackbar: with the default of an action, it would never end.
    compose.mainClock.advanceTimeBy(11_000)

    compose.runOnIdle {
      assertEquals(1, shown)
      assertEquals(0, changes)
    }
  }

  @Test
  fun failedChange_thatCannotBeRetried_saysSoWithoutARetry() {
    var shown = 0
    setParticipantsState(
        state = { failed("bob", canRetry = false) },
        onFailureShown = { shown++ },
    )

    compose.onNodeWithText("This change is no longer possible").assertIsDisplayed()
    compose.onNodeWithText("Retry").assertDoesNotExist()

    compose.mainClock.advanceTimeBy(5_000)
    compose.runOnIdle { assertEquals(1, shown) }
  }

  @Test
  fun managerChangeNeedingAConnection_saysSoWithoutARetry() {
    var shown = 0
    setParticipantsState(
        state = {
          ParticipantsUiState(
              groups = listOf(ParticipantGroup(bar, listOf(ann, bob))),
              managerChangeFailure =
                  ActionFailure(
                      FailedManagerChange("bar", "bob", needsConnection = true),
                      retryable = false,
                  ),
          )
        },
        onFailureShown = { shown++ },
    )

    compose.onNodeWithText("Changing a team's manager needs a connection").assertIsDisplayed()
    compose.onNodeWithText("Retry").assertDoesNotExist()

    compose.mainClock.advanceTimeBy(5_000)
    compose.runOnIdle { assertEquals(1, shown) }
  }

  @Test
  fun moveNeedingAConnection_saysSoInTheSnackbarWithoutARetry() {
    var shown = 0
    setPeopleScreen(
        participants =
            ParticipantsUiState(
                groups = listOf(ParticipantGroup(bar, listOf(ann, bob))),
                moveFailure = ActionFailure(FailedMove("bob", "kitchen", true), retryable = false),
            ),
        onMoveFailureShown = { shown++ },
    )

    compose.onNodeWithText("Moving a volunteer needs a connection").assertIsDisplayed()
    compose.onNodeWithText("Retry").assertDoesNotExist()
    // The list stays, with no error above it.
    compose.onNodeWithTag(ParticipantsListTestTags.ERROR).assertDoesNotExist()

    compose.mainClock.advanceTimeBy(5_000)
    compose.runOnIdle { assertEquals(1, shown) }
  }

  @Test
  fun failedMove_saysSoInTheSnackbarWhoseRetryMovesAgain() {
    var moved: Pair<String, String>? = null
    var shown = 0
    setPeopleScreen(
        participants =
            ParticipantsUiState(
                groups = listOf(ParticipantGroup(bar, listOf(ann, bob))),
                moveFailure = ActionFailure(FailedMove("bob", "kitchen", false)),
            ),
        onMoveToTeam = { userId, teamId -> moved = userId to teamId },
        onMoveFailureShown = { shown++ },
    )

    compose.onNodeWithText("The volunteer could not be moved").assertIsDisplayed()
    compose.onNodeWithTag(ParticipantsListTestTags.ERROR).assertDoesNotExist()
    compose.onNodeWithText("Retry").performClick()

    compose.runOnIdle {
      assertEquals("bob" to "kitchen", moved)
      assertEquals(1, shown)
    }
  }

  @Test
  fun decisionNeedingAConnection_saysSoInTheSnackbarWithoutARetry() {
    var shown = 0
    setPeopleScreen(
        requests =
            MembershipRequestUIState(
                isLoading = false,
                decisionFailure =
                    ActionFailure(
                        FailedDecision(
                            "alice",
                            MembershipRequestStatus.ACCEPTED,
                            R.string.membership_requests_needs_connection,
                        ),
                        retryable = false,
                    ),
            ),
        onDecisionFailureShown = { shown++ },
    )

    compose
        .onNodeWithText("Accepting or rejecting a request needs a connection")
        .assertIsDisplayed()
    compose.onNodeWithText("Retry").assertDoesNotExist()

    compose.mainClock.advanceTimeBy(5_000)
    compose.runOnIdle { assertEquals(1, shown) }
  }

  @Test
  fun failedDecision_saysSoInTheSnackbarWhoseRetryDecidesAgain() {
    var accepted: String? = null
    var rejected: String? = null
    var failure by
        mutableStateOf(
            ActionFailure(
                FailedDecision(
                    "alice",
                    MembershipRequestStatus.ACCEPTED,
                    R.string.membership_requests_error_unavailable,
                )
            )
        )
    setPeopleScreen(
        requests = { MembershipRequestUIState(isLoading = false, decisionFailure = failure) },
        onAccept = { accepted = it },
        onReject = { rejected = it },
    )

    compose
        .onNodeWithText("The membership service is unavailable. Please try again.")
        .assertIsDisplayed()
    compose.onNodeWithText("Retry").performClick()
    compose.runOnIdle { assertEquals("alice", accepted) }

    // A rejection is retried as a rejection.
    failure =
        ActionFailure(
            FailedDecision(
                "bob",
                MembershipRequestStatus.REJECTED,
                R.string.membership_requests_error_unknown,
            )
        )
    compose.onNodeWithText("Retry").performClick()
    compose.runOnIdle { assertEquals("bob", rejected) }
  }

  /** The People screen with [requests] and [participants], recording the Snackbars said. */
  private fun setPeopleScreen(
      requests: MembershipRequestUIState = MembershipRequestUIState(isLoading = false),
      participants: ParticipantsUiState = ParticipantsUiState(),
      onMoveToTeam: (String, String) -> Unit = { _, _ -> },
      onMoveFailureShown: () -> Unit = {},
      onDecisionFailureShown: () -> Unit = {},
  ) =
      setPeopleScreen(
          { requests },
          participants,
          onMoveToTeam = onMoveToTeam,
          onMoveFailureShown = onMoveFailureShown,
          onDecisionFailureShown = onDecisionFailureShown,
      )

  /** The People screen with the requests [requests] gives, which a test may change. */
  private fun setPeopleScreen(
      requests: () -> MembershipRequestUIState,
      participants: ParticipantsUiState = ParticipantsUiState(),
      onAccept: (String) -> Unit = {},
      onReject: (String) -> Unit = {},
      onUndoRejection: (String) -> Unit = {},
      onMoveToTeam: (String, String) -> Unit = { _, _ -> },
      onMoveFailureShown: () -> Unit = {},
      onDecisionFailureShown: () -> Unit = {},
  ) {
    compose.setContent {
      MaterialTheme {
        PeopleScreen(
            uiState = requests(),
            onAccept = onAccept,
            onReject = onReject,
            onRetry = {},
            participants = participants,
            onReloadParticipants = {},
            onAppointManager = { _, _ -> },
            onRemoveManager = {},
            onMoveToTeam = onMoveToTeam,
            eventTitle = "City Marathon",
            onManagerChangeFailureShown = {},
            onSelectTeamFilter = {},
            clock = clock,
            onMoveFailureShown = onMoveFailureShown,
            onDecisionFailureShown = onDecisionFailureShown,
            onUndoRejection = onUndoRejection,
        )
      }
    }
  }

  @Test
  fun failedUndo_isRetriedAsAnUndoNeverAsARejection() {
    val undone = mutableListOf<String>()
    val rejected = mutableListOf<String>()
    val failure =
        ActionFailure(
            FailedDecision(
                "alice",
                MembershipRequestStatus.PENDING,
                R.string.membership_requests_error_unavailable,
            )
        )
    setPeopleScreen(
        requests = { MembershipRequestUIState(isLoading = false, decisionFailure = failure) },
        onReject = { rejected += it },
        onUndoRejection = { undone += it },
    )

    compose.onNodeWithText("Retry").performClick()

    compose.runOnIdle {
      assertEquals(listOf("alice"), undone)
      assertEquals(emptyList<String>(), rejected)
    }
  }

  @Test
  fun failedChange_withTheListScrolled_showsTheSnackbar() {
    val many = (1..40).map { ParticipantItem("user$it", "User $it", isManager = false) }
    val loaded = ParticipantsUiState(groups = listOf(ParticipantGroup(bar, many)))
    var participants by mutableStateOf(loaded)
    setParticipantsState(state = { participants })
    compose
        .onNode(hasScrollToNodeAction())
        .performScrollToNode(hasTestTag(ParticipantsListTestTags.participantCard("user40")))
    compose.onNodeWithTag(ParticipantsListTestTags.participantCard("user1")).assertDoesNotExist()

    participants =
        loaded.copy(managerChangeFailure = ActionFailure(FailedManagerChange("bar", "user40")))

    compose.onNodeWithText("The manager could not be changed").assertIsDisplayed()
    compose.onNodeWithTag(ParticipantsListTestTags.participantCard("user40")).assertIsDisplayed()
  }

  @Test
  fun updating_showsTheProgressOnTheParticipantsTabOnly() {
    val updating =
        ParticipantsUiState(
            groups = listOf(ParticipantGroup(bar, listOf(ann, bob))),
            isUpdating = true,
        )
    setParticipantsState(state = { updating })

    compose
        .onNodeWithTag(PeopleScreenTestTags.UPDATE_PROGRESS)
        .assertIsDisplayed()
        .assertContentDescriptionEquals("Updating participants")

    compose.onNodeWithTag(PeopleScreenTestTags.REQUESTS_TAB).performClick()

    compose.onNodeWithTag(PeopleScreenTestTags.UPDATE_PROGRESS).assertDoesNotExist()
  }

  @Test
  fun notUpdating_showsNoProgress() {
    setParticipants()

    compose.onNodeWithTag(PeopleScreenTestTags.UPDATE_PROGRESS).assertDoesNotExist()
  }

  @Test
  fun participantGoneFromTheList_closesTheMoveDialogForGood() {
    val kitchenGroup = ParticipantGroup(kitchen, emptyList())
    val withBob =
        ParticipantsUiState(groups = listOf(ParticipantGroup(bar, listOf(ann, bob)), kitchenGroup))
    var participants by mutableStateOf(withBob)
    compose.setContent {
      MaterialTheme {
        PeopleScreen(
            uiState = MembershipRequestUIState(isLoading = false),
            onAccept = {},
            onReject = {},
            onRetry = {},
            participants = participants,
            onReloadParticipants = {},
            onAppointManager = { _, _ -> },
            onRemoveManager = {},
            onMoveToTeam = { _, _ -> },
            eventTitle = "City Marathon",
            onManagerChangeFailureShown = {},
            onSelectTeamFilter = {},
            clock = clock,
        )
      }
    }
    compose.onNodeWithTag(ParticipantsListTestTags.participantCard("bob")).performClick()
    compose.onNodeWithTag(ParticipantsListTestTags.moveButton("bob")).performClick()
    compose.onNodeWithTag(MoveDialogTestTags.DIALOG).assertIsDisplayed()

    // A reload no longer lists Bob, e.g. because he withdrew meanwhile.
    participants =
        ParticipantsUiState(groups = listOf(ParticipantGroup(bar, listOf(ann)), kitchenGroup))
    compose.onNodeWithTag(MoveDialogTestTags.DIALOG).assertDoesNotExist()

    // Listed again later, he does not bring the dialog back on his own.
    participants = withBob
    compose.onNodeWithTag(MoveDialogTestTags.DIALOG).assertDoesNotExist()
  }

  @Test
  fun participantMadeManager_closesTheMoveDialog() {
    val kitchenGroup = ParticipantGroup(kitchen, emptyList())
    var participants by
        mutableStateOf(
            ParticipantsUiState(
                groups = listOf(ParticipantGroup(bar, listOf(ann, bob)), kitchenGroup)
            )
        )
    var moves = 0
    compose.setContent {
      MaterialTheme {
        PeopleScreen(
            uiState = MembershipRequestUIState(isLoading = false),
            onAccept = {},
            onReject = {},
            onRetry = {},
            participants = participants,
            onReloadParticipants = {},
            onAppointManager = { _, _ -> },
            onRemoveManager = {},
            onMoveToTeam = { _, _ -> moves++ },
            eventTitle = "City Marathon",
            onManagerChangeFailureShown = {},
            onSelectTeamFilter = {},
            clock = clock,
        )
      }
    }
    compose.onNodeWithTag(ParticipantsListTestTags.participantCard("bob")).performClick()
    compose.onNodeWithTag(ParticipantsListTestTags.moveButton("bob")).performClick()
    compose.onNodeWithTag(MoveDialogTestTags.DIALOG).assertIsDisplayed()

    // A reload shows Bob as the manager of Bar now: a manager is never moved.
    participants =
        ParticipantsUiState(
            groups =
                listOf(
                    ParticipantGroup(
                        bar,
                        listOf(bob.copy(isManager = true), ann.copy(isManager = false)),
                    ),
                    kitchenGroup,
                )
        )
    compose.onNodeWithTag(MoveDialogTestTags.DIALOG).assertDoesNotExist()
    compose.runOnIdle { assertEquals(0, moves) }
  }

  @Test
  fun processingRequest_disablesBothActions() {
    compose.setContent {
      MaterialTheme {
        MembershipRequestsScreen(
            MembershipRequestUIState(
                requests = listOf(item),
                isLoading = false,
                processingRequestIds = setOf("alice"),
            ),
            {},
            {},
            {},
            onSelectTeamFilter = {},
            now = Instant.now(),
        )
      }
    }
    compose.onNodeWithText("Accept").assertIsNotEnabled()
    compose.onNodeWithText("Reject").assertIsNotEnabled()
  }

  @Test
  fun reload_keepsTheRequestsActionableWithoutTheSpinner() {
    compose.setContent {
      MaterialTheme {
        MembershipRequestsScreen(
            MembershipRequestUIState(requests = listOf(item), isLoading = true, hasLoaded = true),
            {},
            {},
            {},
            onSelectTeamFilter = {},
            now = Instant.now(),
        )
      }
    }
    compose.onNodeWithText("Accept").assertIsEnabled()
    compose.onNodeWithText("Reject").assertIsEnabled()
    compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertDoesNotExist()
  }

  private fun setRequests(onRetry: () -> Unit) {
    compose.setContent {
      MaterialTheme {
        MembershipRequestsScreen(
            MembershipRequestUIState(requests = listOf(item), isLoading = false),
            {},
            {},
            onRetry,
            onSelectTeamFilter = {},
            now = Instant.now(),
        )
      }
    }
  }

  @Test
  fun pull_reloadsTheRequests() {
    var retries = 0
    setRequests { retries++ }

    compose.onRoot().performTouchInput { swipeDown() }

    compose.runOnIdle { assertEquals(1, retries) }
  }

  @Test
  @OptIn(ExperimentalTestApi::class)
  fun refreshAction_onARequestsName_reloadsTheRequests() {
    var retries = 0
    setRequests { retries++ }

    compose.onNodeWithText("Alice Martin").performCustomAccessibilityActionWithLabel("Refresh")

    compose.runOnIdle { assertEquals(1, retries) }
  }

  @Test
  fun decidedRequests_remainVisibleWithTheirStatus() {
    compose.setContent {
      MaterialTheme {
        MembershipRequestsScreen(
            MembershipRequestUIState(
                requests =
                    listOf(
                        item.copy(
                            request = item.request.copy(status = MembershipRequestStatus.REJECTED)
                        ),
                        item.copy(
                            request =
                                item.request.copy(
                                    id = "bob",
                                    userId = "bob",
                                    status = MembershipRequestStatus.ACCEPTED,
                                ),
                            displayName = "Bob Smith",
                        ),
                    ),
                isLoading = false,
            ),
            {},
            {},
            {},
            onSelectTeamFilter = {},
            now = Instant.now(),
        )
      }
    }
    compose.onNodeWithText("Alice Martin").assertIsDisplayed()
    compose.onNodeWithText("Rejected").assertIsDisplayed()
    compose.onNodeWithText("Bob Smith").assertIsDisplayed()
    compose.onNodeWithText("Accepted").assertIsDisplayed()
    compose.onNodeWithText("Accept").assertDoesNotExist()
    compose.onNodeWithText("Reject").assertDoesNotExist()
  }

  @Test
  fun emptyListAndProfileError_haveVisibleFeedback() {
    var retried = false
    compose.setContent {
      MaterialTheme {
        MembershipRequestsScreen(
            MembershipRequestUIState(
                isLoading = false,
                errorMsg = R.string.membership_requests_names_failed,
            ),
            {},
            {},
            { retried = true },
            onSelectTeamFilter = {},
            now = Instant.now(),
        )
      }
    }
    val namesFailed =
        InstrumentationRegistry.getInstrumentation()
            .targetContext
            .getString(R.string.membership_requests_names_failed)
    compose.onNodeWithText(namesFailed).assertIsDisplayed()
    compose.onNodeWithText("Retry").performClick()
    compose.runOnIdle { assertEquals(true, retried) }
  }

  @Test
  fun emptyList_showsEmptyMessage() {
    compose.setContent {
      MaterialTheme {
        MembershipRequestsScreen(
            MembershipRequestUIState(isLoading = false),
            {},
            {},
            {},
            {},
            Instant.now(),
        )
      }
    }
    compose.onNodeWithText("No membership requests yet.").assertIsDisplayed()
  }

  @Test
  fun reload_ofNoRequests_keepsTheEmptyMessageWithoutTheSpinner() {
    compose.setContent {
      MaterialTheme {
        MembershipRequestsScreen(
            MembershipRequestUIState(isLoading = true, hasLoaded = true),
            {},
            {},
            {},
            onSelectTeamFilter = {},
            now = Instant.now(),
        )
      }
    }
    compose.onNodeWithText("No membership requests yet.").assertIsDisplayed()
    compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertDoesNotExist()
  }

  @Test
  fun initialTab_requests_opensOnTheRequests() {
    compose.setContent {
      MaterialTheme {
        PeopleScreen(
            uiState = MembershipRequestUIState(requests = listOf(item), isLoading = false),
            onAccept = {},
            onReject = {},
            onRetry = {},
            participants = ParticipantsUiState(),
            onReloadParticipants = {},
            onAppointManager = { _, _ -> },
            onRemoveManager = {},
            onMoveToTeam = { _, _ -> },
            eventTitle = "City Marathon",
            onManagerChangeFailureShown = {},
            initialTab = PeopleTab.REQUESTS,
            onSelectTeamFilter = {},
            clock = clock,
        )
      }
    }

    compose.onNodeWithText("Requests").assertIsSelected()
    compose.onNodeWithText("Alice Martin").assertIsDisplayed()
  }
}
