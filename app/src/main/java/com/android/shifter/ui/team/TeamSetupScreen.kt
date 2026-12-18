// Co-authored-by: Codex <codex@openai.com>
// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
package com.swent.shifter.ui.team

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.swent.shifter.R
import com.swent.shifter.model.Saved
import com.swent.shifter.model.team.Team
import com.swent.shifter.ui.components.ErrorMessage
import com.swent.shifter.ui.components.FailureSnackbar
import com.swent.shifter.ui.components.FormPrimaryButton
import com.swent.shifter.ui.components.PendingSyncLabel
import com.swent.shifter.ui.components.ShifterLoadingIndicator
import com.swent.shifter.ui.components.ShifterTopBar
import com.swent.shifter.ui.components.showFailure
import com.swent.shifter.ui.theme.shifterColors
import kotlinx.coroutines.launch

/** Tags of the team setup step: its states, the teams it lists and the two actions under them. */
object TeamSetupScreenTestTags {
  const val LOADING_INDICATOR = "TeamSetupLoadingIndicator"
  const val LOAD_ERROR = "TeamSetupLoadError"
  const val RETRY_BUTTON = "TeamSetupRetryButton"
  const val SECTION_TITLE = "TeamSetupSectionTitle"
  const val SUBTITLE = "TeamSetupSubtitle"
  const val ACTIVE_FORM = "TeamSetupActiveForm"
  const val ADD_ANOTHER_BUTTON = "TeamSetupAddAnotherButton"
  const val PROCEED_BUTTON = "TeamSetupProceedButton"

  fun savedTeam(teamId: String) = "TeamSetupSavedTeam_$teamId"

  /** "Not synced yet", under a team the backend has not confirmed. */
  fun pendingSync(teamId: String) = "TeamSetupPendingSync_$teamId"
}

/**
 * Lets an organizer manage the teams of a saved event, opened from its Overview (#1083): the teams
 * set up while creating the event are written with it (#415), and this adds, edits and deletes them
 * later. Each new team is persisted as it is created.
 *
 * @param onBack called from the header, to leave the screen.
 * @param onProceed called once the organizer is done with the teams, which needs none: the event
 *   exists already.
 */
@Composable
fun TeamSetupScreen(
    viewModel: TeamSetupViewModel,
    onBack: () -> Unit,
    onProceed: () -> Unit,
) {
  val state by viewModel.uiState.collectAsState()
  val newTeamFactory = remember(viewModel) { viewModel.newTeamFactory() }

  // Only one team is created at a time, and each gets a fresh ViewModel: a key that moves on after
  // every creation, since a CreateTeamViewModel refuses to create a second team, and every cancel.
  var formKey by rememberSaveable { mutableIntStateOf(0) }
  // Null until the teams tell whether the event has any, which decides whether the step opens on a
  // form: an event without teams does, one the organizer comes back to lists what it has instead.
  // Until then, e.g. offline over a cache that never held them, the form shows while no team the
  // backend confirmed is listed.
  var formShown by rememberSaveable { mutableStateOf<Boolean?>(null) }
  // Whether the form shown is still blank, as it reports it.
  var formIsBlank by remember { mutableStateOf(true) }
  // Decided once: the teams are followed, so the team the form saves is listed before the form
  // reports it, and deciding on every load would close the form under it.
  LaunchedEffect(state.knowsIfEventHasTeams) {
    if (formShown == null && state.knowsIfEventHasTeams) formShown = state.isEmpty
  }
  // The one team being edited, if any.
  var editingTeamId by rememberSaveable { mutableStateOf<String?>(null) }
  // A team gone from the list, e.g. deleted from another phone, is no longer being edited.
  LaunchedEffect(state.teams, state.isLoading) {
    if (!state.isLoading && state.teams.none { it.id == editingTeamId }) editingTeamId = null
  }
  val snackbarHostState = remember { SnackbarHostState() }
  val focusManager = LocalFocusManager.current
  // What Back does while a team is being edited, set by its card, which may ask what to do with
  // the changes first.
  val editBack = remember { EditBack() }
  val back = { editBack.onBack?.invoke() ?: onBack() }
  BackHandler(onBack = back)
  val deleteFailed = stringResource(R.string.team_setup_delete_failed)
  val deleteNeedsConnection = stringResource(R.string.team_setup_delete_needs_connection)
  val resources = LocalResources.current
  val scope = rememberCoroutineScope()
  val retry = stringResource(R.string.retry)
  // Said as every failed action is (see FailureSnackbar), one at a time.
  LaunchedEffect(viewModel) {
    viewModel.deleteFailures.collect { failure ->
      val message = if (failure.needsConnection) deleteNeedsConnection else deleteFailed
      if (snackbarHostState.showFailure(message, retry)) viewModel.deleteTeam(failure.team)
    }
  }

  // A tap on nothing closes the keyboard, and does nothing else: leaving an edit is Save, Cancel or
  // Back (#1078). A field or a button taps first, so the keyboard stays for the field.
  Box(
      Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { focusManager.clearFocus() } }
  ) {
    TeamSetupContent(
        state = state,
        snackbarHostState = snackbarHostState,
        editingTeamId = editingTeamId,
        onEditTeam = { team -> editingTeamId = team.id },
        editCard = { team, enabled ->
          EditableTeamCard(
              team = team,
              factory = remember(team.id) { viewModel.editTeamFactory(team) },
              enabled = enabled,
              editBack = editBack,
              snackbarHostState = snackbarHostState,
              onFinish = { editingTeamId = null },
              onSaved = { saved ->
                editingTeamId = null
                val message =
                    if (saved.pending) R.string.team_setup_saved_offline
                    else R.string.team_setup_saved
                scope.launch {
                  snackbarHostState.showSnackbar(resources.getString(message, saved.value.name))
                }
              },
          )
        },
        onDeleteTeam = viewModel::deleteTeam,
        onKeptApplicationsSeen = viewModel::onKeptApplicationsSeen,
        onBack = back,
        onProceed = onProceed,
        onRetry = viewModel::refresh,
        onAddAnotherTeam = { formShown = true },
        form =
            if (formShown ?: state.mayHaveNoTeam) {
              {
                NewTeamForm(
                    factory = newTeamFactory,
                    formKey = formKey,
                    snackbarHostState = snackbarHostState,
                    onBlankChanged = { formIsBlank = it },
                    onTeamCreated = { created ->
                      viewModel.onTeamCreated(created)
                      formKey++
                      formShown = false
                      // The form goes away, so the organizer is told what became of it, and
                      // whether it still waits for the connection.
                      val message =
                          if (created.pending) R.string.team_setup_created_offline
                          else R.string.team_setup_created
                      scope.launch {
                        snackbarHostState.showSnackbar(
                            resources.getString(message, created.value.name)
                        )
                      }
                    },
                    // A fresh form next time too: the one given up on, and a failure it may
                    // still keep, are not brought back with a Retry that would submit it.
                    onCancel = {
                      formKey++
                      formShown = false
                    },
                )
              }
            } else {
              null
            },
        formIsBlank = formIsBlank,
    )
  }
}

/**
 * Stateless content of [TeamSetupScreen]: renders [state] and reports every interaction.
 *
 * @param form the creation form to show under the teams, or null while none is open. A slot, so
 *   this stays free of the [CreateTeamViewModel] one needs. Adding a team waits for it to close,
 *   and so does proceeding once something is typed in it, which would be dropped without a word.
 * @param formIsBlank whether nothing is typed or chosen in [form] yet, so proceeding drops nothing.
 * @param editingTeamId the team being edited, drawn by [editCard]; every other team is a read-only
 *   [TeamCard] whose menu edits it, through [onEditTeam], or deletes it, usable once no team is
 *   being edited. Proceeding and adding a team wait for that too, for the same reason.
 * @param editCard draws the team being edited. A slot, like [form], so this stays free of the
 *   [CreateTeamViewModel] it needs; enabled is false while the team's deletion runs, e.g. retried
 *   from its Snackbar.
 * @param onDeleteTeam called once the organizer has confirmed the deletion of a team.
 * @param onKeptApplicationsSeen called once the organizer closed the dialog of the oldest of
 *   [TeamSetupUiState.keptApplications].
 */
@Composable
fun TeamSetupContent(
    state: TeamSetupUiState,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    editingTeamId: String?,
    onEditTeam: (Team) -> Unit,
    editCard: @Composable (team: Team, enabled: Boolean) -> Unit,
    onDeleteTeam: (Team) -> Unit = {},
    onKeptApplicationsSeen: () -> Unit,
    onBack: () -> Unit,
    onProceed: () -> Unit,
    onRetry: () -> Unit,
    onAddAnotherTeam: () -> Unit,
    form: (@Composable () -> Unit)?,
    formIsBlank: Boolean = false,
) {
  // The first load failed and left nothing to show: the error takes the place of the teams.
  val teamsUnknown = state.loadFailed && state.teams.isEmpty()
  // A team is being typed, in the form of a new one or in the card of one being edited.
  val typingATeam = (form != null && !formIsBlank) || editingTeamId != null
  // The id of the team whose deletion waits for the organizer to confirm it.
  var teamToDelete by rememberSaveable { mutableStateOf<String?>(null) }
  // A team gone from the list, e.g. after a reload, is forgotten, so its dialog never comes back
  // by itself. Not while a first load runs, which lists nothing yet.
  LaunchedEffect(state.teams, state.isLoading) {
    if (!state.isLoading && state.teams.none { it.id == teamToDelete }) teamToDelete = null
  }
  Scaffold(
      // Above the keyboard, which a failed create or save is said with: the actions it would
      // otherwise sit on stay under the keyboard.
      snackbarHost = { SnackbarHost(snackbarHostState, Modifier.imePadding()) },
      topBar = {
        ShifterTopBar(
            title = stringResource(R.string.team_setup_manage_title),
            onBack = onBack,
        )
      },
      bottomBar = {
        BottomActions(
            // Not while a team is being typed, which would be dropped. No team is needed: the
            // event exists already.
            canProceed = !typingATeam,
            // Not while a team's form is open either, blank or not: one is typed at a time. A first
            // load that failed leaves the teams unknown, and a team added over them could repeat
            // one the event already has.
            canAddTeam = !teamsUnknown && form == null && editingTeamId == null,
            onAddAnotherTeam = onAddAnotherTeam,
            onProceed = onProceed,
        )
      },
  ) { padding ->
    Column(
        modifier =
            Modifier.fillMaxSize()
                .padding(padding)
                // The keyboard covers the actions of the step: the teams scroll above it instead.
                .consumeWindowInsets(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, top = 10.dp, end = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      // Nothing is known about the teams until the first load answers, so neither the teams nor
      // the form are drawn before it does.
      when {
        state.isLoading && state.teams.isEmpty() ->
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
              ShifterLoadingIndicator(
                  modifier = Modifier.testTag(TeamSetupScreenTestTags.LOADING_INDICATOR)
              )
            }
        teamsUnknown -> LoadError(onRetry)
        else -> {
          SectionHeading(teamCount = state.teams.size)
          state.teams.forEach { team ->
            key(team.id) {
              val deleting = team.id in state.deletingTeamIds
              SavedTeamFrame(team) {
                if (team.id == editingTeamId) WholeAboveTheKeyboard { editCard(team, !deleting) }
                else
                    TeamCard(
                        team = team,
                        canOpenMenu = editingTeamId == null,
                        deleting = deleting,
                        onEdit = { onEditTeam(team) },
                        onDelete = { teamToDelete = team.id },
                    )
              }
            }
          }
          form?.let {
            WholeAboveTheKeyboard(Modifier.testTag(TeamSetupScreenTestTags.ACTIVE_FORM)) { it() }
          }
          // A refresh that failed over teams an earlier load brought in: they stay listed above.
          if (state.loadFailed) LoadError(onRetry)
        }
      }
    }
  }
  state.teams
      .find { it.id == teamToDelete }
      ?.let { team ->
        DeleteTeamDialog(
            team = team,
            onConfirm = {
              teamToDelete = null
              onDeleteTeam(team)
            },
            onDismiss = { teamToDelete = null },
        )
      }
  // Not over a deletion being confirmed, e.g. of a second team while the first one's ran: it waits
  // for that dialog to close.
  if (teamToDelete == null) {
    state.keptApplications.firstOrNull()?.let {
      KeptApplicationsDialog(kept = it, onDismiss = onKeptApplicationsSeen)
    }
  }
}

/**
 * The form of a team, scrolled whole into view while the keyboard is open over one of its fields.
 * The page alone would only keep the field being typed in above the keyboard, and the form's own
 * actions under it out of sight.
 */
@Composable
private fun WholeAboveTheKeyboard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
  val requester = remember { BringIntoViewRequester() }
  var typedIn by remember { mutableStateOf(false) }
  val keyboardHeight = WindowInsets.ime.getBottom(LocalDensity.current)
  // Again as the keyboard grows, so the last request is made over the room it finally leaves.
  LaunchedEffect(typedIn, keyboardHeight) {
    if (typedIn && keyboardHeight > 0) requester.bringIntoView()
  }
  Box(modifier.bringIntoViewRequester(requester).onFocusChanged { typedIn = it.hasFocus }) {
    content()
  }
}

/** The heading of the step, which says how many teams the event has, over what it is for. */
@Composable
private fun SectionHeading(teamCount: Int) {
  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Text(
        text = sectionTitle(teamCount),
        // The 18sp semibold of the designs, between the theme's 16sp and 22sp titles.
        style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp),
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.testTag(TeamSetupScreenTestTags.SECTION_TITLE),
    )
    Text(
        text = stringResource(R.string.team_setup_subtitle),
        style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp),
        color = MaterialTheme.shifterColors.mutedText,
        modifier = Modifier.testTag(TeamSetupScreenTestTags.SUBTITLE),
    )
  }
}

/**
 * The number of teams, or that there is none: the top bar already says the teams are managed here.
 */
@Composable
private fun sectionTitle(teamCount: Int): String =
    if (teamCount == 0) stringResource(R.string.team_setup_manage_no_team)
    else pluralStringResource(R.plurals.team_setup_team_count, teamCount, teamCount)

/**
 * What Back does while a team is being edited, set by the card of that team for as long as it is
 * shown. The top bar's arrow and the system's Back both go through it, so neither can leave a draft
 * behind unasked.
 */
internal class EditBack {
  var onBack: (() -> Unit)? = null
}

/**
 * The [team], edited in place over the [CreateTeamViewModel] it keeps for as long as the step is
 * open (#226). What the organizer types is a draft: nothing is written until Save (#1078), and
 * Cancel puts the team back as it was. Back closes the card when nothing changed, and otherwise
 * asks whether to save or discard the changes, or to keep editing.
 *
 * Each newer value of [team], e.g. the backend's after the cache it first opened on, or another
 * organizer's save, reaches the fields the organizer has not changed, while one being edited keeps
 * its text: Save then writes only the fields changed, so a newer one is not taken back.
 *
 * @param editBack where the card registers what Back does while it is shown.
 * @param snackbarHostState the screen's, where a save that failed is said, with Retry when trying
 *   again can help.
 * @param onFinish closes the edit, for Cancel, Discard or Back with nothing changed.
 * @param onSaved called once Save wrote the team, for the screen to close the edit and say it.
 */
@Composable
private fun EditableTeamCard(
    team: Team,
    factory: ViewModelProvider.Factory,
    enabled: Boolean,
    editBack: EditBack,
    snackbarHostState: SnackbarHostState,
    onFinish: () -> Unit,
    onSaved: (Saved<Team>) -> Unit,
) {
  val form: CreateTeamViewModel =
      viewModel(key = "$EDIT_TEAM_FORM_KEY${team.id}", factory = factory)
  val state by form.uiState.collectAsState()
  var askingToLeave by rememberSaveable { mutableStateOf(false) }
  // Read when a tap or Back comes, not when the card was drawn: a deletion may have started since.
  val currentEnabled by rememberUpdatedState(enabled)
  val saveIfEnabled = { if (currentEnabled) form.save() }
  LaunchedEffect(form, team) { form.onTeamChanged(team) }
  LaunchedEffect(state.saved) {
    state.saved?.let {
      form.onSavedHandled()
      onSaved(it)
    }
  }
  FailureSnackbar(
      failure = state.saveFailure,
      message = stringResource(R.string.team_setup_save_failed, team.name),
      hostState = snackbarHostState,
      onShown = form::onErrorShown,
      onRetry = { saveIfEnabled() },
  )
  val cancel = {
    form.discard()
    onFinish()
  }
  val currentState by rememberUpdatedState(state)
  DisposableEffect(editBack) {
    editBack.onBack = {
      // A save that runs cannot be taken back, and its card is about to close; a card disabled by a
      // deletion has nothing to leave.
      if (currentEnabled && currentState.isEditable) {
        if (currentState.hasChanges) askingToLeave = true else onFinish()
      }
    }
    onDispose { editBack.onBack = null }
  }
  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    CreateTeamContent(
        state = state,
        actions =
            CreateTeamActions(
                onNameChange = form::onNameChange,
                onIconChange = form::onIconChange,
                onDescriptionChange = form::onDescriptionChange,
            ),
        enabled = enabled,
    )
    TeamFormActions(
        submitLabel = stringResource(R.string.team_setup_save),
        canSubmit = enabled && state.canSubmit,
        isSaving = state.isSaving,
        cancelEnabled = enabled && state.isEditable,
        onSubmit = form::save,
        onCancel = cancel,
        cancelTestTag = EditTeamTestTags.CANCEL_BUTTON,
        submitTestTag = EditTeamTestTags.SAVE_BUTTON,
        savingTestTag = EditTeamTestTags.SAVING_INDICATOR,
    )
  }
  if (askingToLeave) {
    UnsavedChangesDialog(
        team = team,
        onSave = {
          askingToLeave = false
          saveIfEnabled()
        },
        onDiscard = {
          askingToLeave = false
          cancel()
        },
        onKeepEditing = { askingToLeave = false },
    )
  }
}

/**
 * A team the event already has, drawn by [card], then whether it waits to be synced: saved on this
 * phone, not confirmed by the backend yet.
 */
@Composable
private fun SavedTeamFrame(team: Team, card: @Composable () -> Unit) {
  Column(
      modifier = Modifier.testTag(TeamSetupScreenTestTags.savedTeam(team.id)),
      verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    card()
    if (team.pending) {
      PendingSyncLabel(
          modifier =
              Modifier.padding(start = 4.dp).testTag(TeamSetupScreenTestTags.pendingSync(team.id))
      )
    }
  }
}

/**
 * The form of the next team, over a [CreateTeamViewModel] of its own: [formKey] is what makes it a
 * fresh one, so a completed form is never reopened. Its failed creation is said in
 * [snackbarHostState], the step's, with the other messages of the step. [onBlankChanged] tells
 * whether it is still blank, every time that changes.
 */
@Composable
private fun NewTeamForm(
    factory: ViewModelProvider.Factory,
    formKey: Int,
    snackbarHostState: SnackbarHostState,
    onBlankChanged: (Boolean) -> Unit,
    onTeamCreated: (Saved<Team>) -> Unit,
    onCancel: () -> Unit,
) {
  val formViewModel: CreateTeamViewModel =
      viewModel(key = "$NEW_TEAM_FORM_KEY$formKey", factory = factory)
  val state by formViewModel.uiState.collectAsState()
  LaunchedEffect(state.isBlank) { onBlankChanged(state.isBlank) }
  CreateTeamForm(
      viewModel = formViewModel,
      onTeamCreated = onTeamCreated,
      onCancel = onCancel,
      snackbarHostState = snackbarHostState,
  )
}

/** Why the teams could not be loaded, and the way to ask for them again. */
@Composable
private fun LoadError(onRetry: () -> Unit) =
    ErrorMessage(
        message = stringResource(R.string.team_setup_load_error),
        testTag = TeamSetupScreenTestTags.LOAD_ERROR,
        onRetry = onRetry,
        retryTestTag = TeamSetupScreenTestTags.RETRY_BUTTON,
    )

/**
 * The two actions of the screen, which stay put while the teams above them scroll. [canProceed]
 * says whether Done may be tapped, which the caller works out.
 */
@Composable
private fun BottomActions(
    canProceed: Boolean,
    canAddTeam: Boolean,
    onAddAnotherTeam: () -> Unit,
    onProceed: () -> Unit,
) {
  Column(
      modifier =
          Modifier.fillMaxWidth()
              .background(MaterialTheme.colorScheme.background)
              // Left under the keyboard, which would otherwise lift them over the form being typed.
              .navigationBarsPadding()
              .padding(start = 16.dp, top = 10.dp, end = 16.dp, bottom = 24.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    OutlinedButton(
        onClick = onAddAnotherTeam,
        enabled = canAddTeam,
        shape = MaterialTheme.shapes.medium,
        modifier =
            Modifier.fillMaxWidth()
                .height(ACTION_HEIGHT)
                .testTag(TeamSetupScreenTestTags.ADD_ANOTHER_BUTTON),
    ) {
      Text(
          text = stringResource(R.string.team_setup_add_another),
          style = MaterialTheme.typography.labelLarge,
          fontWeight = FontWeight.SemiBold,
      )
    }
    FormPrimaryButton(
        text = stringResource(R.string.team_setup_done),
        onClick = onProceed,
        testTag = TeamSetupScreenTestTags.PROCEED_BUTTON,
        enabled = canProceed,
    )
  }
}

/** Height of every action of the step, which [FormPrimaryButton] gives itself too. */
private val ACTION_HEIGHT = 48.dp

/** Prefix of the key each creation form keeps its own ViewModel under. */
private const val NEW_TEAM_FORM_KEY = "TeamSetupNewTeam-"
private const val EDIT_TEAM_FORM_KEY = "TeamSetupEditTeam-"
