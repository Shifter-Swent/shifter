// Co-authored-by: OpenAI Codex (GPT-6) <codex@openai.com>
// Co-authored-by: Codex <codex@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Codex (GPT-6) <noreply@openai.com>
package com.swent.shifter.ui.event

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.swent.shifter.R
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.shift.Shift
import com.swent.shifter.model.shift.ShiftSlot
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.time.formatTime
import com.swent.shifter.model.time.formatWeekday
import com.swent.shifter.ui.components.EventCover
import com.swent.shifter.ui.components.FailureSnackbar
import com.swent.shifter.ui.components.FormFieldFocus
import com.swent.shifter.ui.components.FormPrimaryButton
import com.swent.shifter.ui.components.JoinCodeCard
import com.swent.shifter.ui.components.OfflineNotice
import com.swent.shifter.ui.components.PhotoPickerFactory
import com.swent.shifter.ui.components.RevealFormError
import com.swent.shifter.ui.components.StepFlowCloseConfirmation
import com.swent.shifter.ui.components.StepFlowSheet
import com.swent.shifter.ui.components.StepFlowSheetState
import com.swent.shifter.ui.components.label
import com.swent.shifter.ui.components.rememberCopyJoinCode
import com.swent.shifter.ui.components.rememberStepFlowSheetState
import com.swent.shifter.ui.components.rememberSystemPhotoPicker
import com.swent.shifter.ui.components.shifts.ShiftGrid
import com.swent.shifter.ui.components.shifts.ShiftGridMode
import com.swent.shifter.ui.team.CreateTeamActions
import com.swent.shifter.ui.team.CreateTeamContent
import com.swent.shifter.ui.team.CreateTeamUiState
import com.swent.shifter.ui.team.TeamCard
import com.swent.shifter.ui.theme.shifterColors
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/** Tags of the steps and buttons of the event creation; the fields keep their form's tags. */
object CreateEventFlowTestTags {
  const val NEXT_BUTTON = "CreateEventFlowNext"
  const val BACK_BUTTON = "CreateEventFlowBack"
  const val REVIEW_COVER = "CreateEventReviewCover"
  const val CREATED_COVER = "CreateEventCreatedCover"
  const val DONE_BUTTON = "CreateEventFlowDone"
  const val ADD_TEAM_BUTTON = "CreateEventAddTeam"
  const val TEAM_FORM = "CreateEventTeamForm"
  const val SAVE_TEAM_BUTTON = "CreateEventSaveTeam"
  const val CANCEL_TEAM_BUTTON = "CreateEventCancelTeam"
  const val TEAMS_FULL = "CreateEventTeamsFull"
  const val OFFLINE_NOTICE = "CreateEventOfflineNotice"
  const val SLOTS_MISSING_ERROR = "CreateEventSlotsMissing"
  const val SLOTS_OPEN_ERROR = "CreateEventSlotsOpenError"
  const val SKIP_SLOTS_BUTTON = "CreateEventSkipSlots"

  /** The card of the team [teamId] of the draft. */
  fun team(teamId: String) = "CreateEventTeam_$teamId"

  /** The scrolling body of [step]. */
  fun step(step: CreateEventStep) = "CreateEventFlowStep_${step.name}"

  /** What the part of Review about [step] shows, read as one. */
  fun reviewPart(step: CreateEventStep) = "CreateEventReviewPart_${step.name}"

  /** The Edit of the part of Review that opens [step]. */
  fun reviewEdit(step: CreateEventStep) = "CreateEventReviewEdit_${step.name}"
}

/**
 * What the organizer does to move through the steps, apart from filling them in.
 *
 * @property onNext goes on from a step, or creates the event on Review.
 * @property onBack goes back to the previous step.
 * @property onEdit opens a step from its part of Review.
 * @property onClose called once the sheet slid down, to leave the creation.
 * @property onRetry creates the event again, from the Retry of a failed save.
 * @property onErrorShown reports the failed save said, once its Snackbar is gone.
 * @property onSlot opens or closes a slot of Shift selection.
 * @property onSkipSlots goes on without the slots that could not be opened with the event.
 */
data class CreateEventFlowActions(
    val onNext: () -> Unit = {},
    val onBack: () -> Unit = {},
    val onEdit: (CreateEventStep) -> Unit = {},
    val onClose: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onErrorShown: () -> Unit = {},
    val onSlot: (ShiftSlot) -> Unit = {},
    val onSkipSlots: () -> Unit = {},
)

/**
 * What the organizer does on Teams, to the teams of the draft, none of which writes anything.
 *
 * @property form the edits of the team form.
 * @property onAdd opens the form for a new team.
 * @property onEdit opens the form on a team, by its id.
 * @property onDelete takes a team out of the draft, by its id.
 * @property onSave keeps the team of the form and closes it, once it is valid.
 * @property onCancel closes the form, dropping what it holds.
 */
data class CreateEventTeamActions(
    val form: CreateTeamActions = CreateTeamActions(),
    val onAdd: () -> Unit = {},
    val onEdit: (String) -> Unit = {},
    val onDelete: (String) -> Unit = {},
    val onSave: () -> Unit = {},
    val onCancel: () -> Unit = {},
)

/**
 * Lets an organizer create an event in steps (#1155): Event details, Location selection, Dates,
 * Team creation (#1158), Shift selection (#1157) and Review, in the [StepFlowSheet]. The event is
 * written by Create, on Review, with its teams in the same commit (#415), then its slots are
 * opened, and nothing before; once they are, or the organizer went on without them, the sheet shows
 * its join code.
 *
 * @param flow holds the step, the teams and the slots, and opens the slots once the event exists.
 * @param form holds the event's fields, checks them and saves the event with its teams; the
 *   [flow]'s own.
 * @param onClose called once the sheet slid down: before the event exists, to leave the creation;
 *   after, to leave its join code, or the event without the slots that failed, which can be opened
 *   from its Shifts tab.
 * @param photoPicker builds the picker "Choose a photo" and "Change" open: the system's Photo
 *   Picker, or a fake in tests.
 */
@Composable
fun CreateEventFlowScreen(
    flow: CreateEventFlowViewModel,
    form: CreateEventViewModel,
    onClose: () -> Unit,
    photoPicker: PhotoPickerFactory = { rememberSystemPhotoPicker(it) },
) = CreateEventFlowScreen(flow, form, onClose, photoPicker, DefaultEventPlacePicker)

/** The [CreateEventFlowScreen] drawing the map of the location step with [placePicker]. */
@Composable
internal fun CreateEventFlowScreen(
    flow: CreateEventFlowViewModel,
    form: CreateEventViewModel,
    onClose: () -> Unit,
    photoPicker: PhotoPickerFactory,
    placePicker: EventPlacePicker,
) {
  val state by form.uiState.collectAsState()
  val offline by flow.offline.collectAsState()
  val step by flow.step.collectAsState()
  val teams by flow.teams.collectAsState()
  val shifts by flow.shifts.collectAsState()
  val picker = photoPicker(form::onCoverPhotoPicked)
  val sheet = rememberStepFlowSheetState()

  BackHandler {
    when {
      state.isSaving || shifts.isOpening -> Unit
      state.createdEvent != null -> sheet.close()
      step == CreateEventStep.DETAILS -> sheet.requestClose()
      else -> flow.back()
    }
  }

  CreateEventFlowContent(
      step = step,
      state = state,
      actions =
          CreateEventActions(
              onTitleChange = form::onTitleChange,
              onDescriptionChange = form::onDescriptionChange,
              onTypeChange = form::onTypeChange,
              onAddressChange = form::onAddressChange,
              onLocationPicked = form::onLocationPicked,
              onClearLocation = form::onClearLocation,
              onStartDateChange = form::onStartDateChange,
              onStartTimeChange = form::onStartTimeChange,
              onEndDateChange = form::onEndDateChange,
              onEndTimeChange = form::onEndTimeChange,
              onChoosePhoto = picker::pick,
              onRemovePhoto = form::onRemoveCoverPhoto,
          ),
      flowActions =
          CreateEventFlowActions(
              onNext = flow::next,
              onBack = flow::back,
              onEdit = flow::edit,
              onClose = onClose,
              onRetry = flow::retry,
              onErrorShown = form::onErrorShown,
              onSlot = flow::toggleSlot,
              onSkipSlots = flow::skipSlots,
          ),
      sheetState = sheet,
      placePicker = placePicker,
      teams = teams,
      teamActions =
          CreateEventTeamActions(
              form =
                  CreateTeamActions(
                      onNameChange = flow::onTeamNameChange,
                      onIconChange = flow::onTeamIconChange,
                      onDescriptionChange = flow::onTeamDescriptionChange,
                  ),
              onAdd = flow::addTeam,
              onEdit = flow::editTeam,
              onDelete = flow::deleteTeam,
              onSave = { flow.saveTeam() },
              onCancel = flow::cancelTeam,
          ),
      shifts = shifts,
      offline = offline,
  )
}

/**
 * Stateless sheet of [CreateEventFlowScreen]: shows [step] of the form [state], of the [teams] and
 * of the slots [shifts], and reports every interaction. When [offline], Details and Review say that
 * creating the event needs a connection.
 */
@Composable
fun CreateEventFlowContent(
    step: CreateEventStep,
    state: CreateEventUiState,
    actions: CreateEventActions,
    flowActions: CreateEventFlowActions,
    sheetState: StepFlowSheetState = rememberStepFlowSheetState(),
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    teams: CreateEventTeamsUiState = CreateEventTeamsUiState(),
    teamActions: CreateEventTeamActions = CreateEventTeamActions(),
    shifts: ShiftSelectionUiState = ShiftSelectionUiState(),
    offline: Boolean = false,
) =
    CreateEventFlowContent(
        step,
        state,
        actions,
        flowActions,
        sheetState,
        DefaultEventPlacePicker,
        snackbarHostState,
        teams,
        teamActions,
        shifts,
        offline,
    )

/** The [CreateEventFlowContent] drawing the map of the location step with [placePicker]. */
@Composable
internal fun CreateEventFlowContent(
    step: CreateEventStep,
    state: CreateEventUiState,
    actions: CreateEventActions,
    flowActions: CreateEventFlowActions,
    sheetState: StepFlowSheetState,
    placePicker: EventPlacePicker,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    teams: CreateEventTeamsUiState = CreateEventTeamsUiState(),
    teamActions: CreateEventTeamActions = CreateEventTeamActions(),
    shifts: ShiftSelectionUiState = ShiftSelectionUiState(),
    offline: Boolean = false,
) {
  FailureSnackbar(
      failure = state.saveFailure,
      message = stringResource(R.string.create_event_error_save_failed),
      hostState = snackbarHostState,
      onShown = flowActions.onErrorShown,
      onRetry = { flowActions.onRetry() },
  )
  // The event with its teams, or its slots, are being written: nothing may change, nor the sheet
  // close.
  val busy = state.isSaving || shifts.isOpening
  // Once the event exists, only Try again, which opens the slots left, still does something.
  val canMove = !busy && state.createdEvent == null
  // Set once the event, its teams and its slots are written, or the slots skipped: the sheet then
  // shows its join code.
  val createdEvent = shifts.readyEvent
  val createdIndex = CreateEventStep.entries.size
  val copy = rememberCopyJoinCode(snackbarHostState)
  val focus = remember { EventFormField.entries.associateWith { FormFieldFocus() } }
  val target =
      state.firstRejectedField
          ?.takeIf { canMove && it in step.fields && state.errorFor(it) != null }
          ?.let(focus::getValue)
  RevealFormError(state.rejectedSubmissions, target)
  StepFlowSheet(
      stepCount = createdIndex + 1,
      currentStep = if (createdEvent != null) createdIndex else step.ordinal,
      title =
          stringResource(if (createdEvent != null) R.string.event_created_title else step.title),
      onClose = flowActions.onClose,
      state = sheetState,
      // Leaving while the event is written would leave it without its slots.
      dismissible = !busy,
      // Once the event is saved, closing keeps it, even with slots left to open: no need to ask.
      confirmClose =
          if (state.createdEvent != null) null
          else
              StepFlowCloseConfirmation(
                  title = stringResource(R.string.create_event_leave_title),
                  message = stringResource(R.string.create_event_leave_message),
                  confirmLabel = stringResource(R.string.create_event_leave_confirm),
                  dismissLabel = stringResource(R.string.create_event_leave_dismiss),
              ),
      bottomBar = {
        SnackbarHost(snackbarHostState)
        if (createdEvent != null) {
          Box(
              Modifier.fillMaxWidth()
                  .padding(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 16.dp)
          ) {
            FormPrimaryButton(
                text = stringResource(R.string.event_created_done),
                onClick = sheetState::close,
                enabled = !sheetState.isClosing,
                testTag = CreateEventFlowTestTags.DONE_BUTTON,
            )
          }
        } else {
          StepButtons(step, state, shifts, flowActions, busy, canMove, offline)
        }
      },
  ) { index ->
    // Both steps are drawn during the slide. The outgoing one keeps its original index.
    if (index == createdIndex && createdEvent != null) {
      CreatedStep(createdEvent, state.cover) { copy(createdEvent.joinCode) }
    } else if (index < createdIndex) {
      when (val shown = CreateEventStep.entries[index]) {
        CreateEventStep.TEAMS ->
            StepColumn(shown) { TeamsStep(teams, teamActions, keepTeams = state.mayBeWritten) }
        CreateEventStep.SHIFTS -> StepColumn(shown) { ShiftsStep(shifts, flowActions.onSlot) }
        CreateEventStep.REVIEW ->
            StepColumn(shown) {
              ReviewStep(state, teams.teams, shifts, flowActions.onEdit, canMove)
            }
        else -> StepBody(shown, state, actions, flowActions, placePicker, offline, focus)
      }
    }
  }
}

@get:StringRes
private val CreateEventStep.title: Int
  get() =
      when (this) {
        CreateEventStep.DETAILS -> R.string.create_event_step_details
        CreateEventStep.LOCATION -> R.string.create_event_step_location
        CreateEventStep.DATES -> R.string.create_event_step_dates
        CreateEventStep.TEAMS -> R.string.create_event_step_teams
        CreateEventStep.SHIFTS -> R.string.create_event_step_shifts
        CreateEventStep.REVIEW -> R.string.create_event_step_review
      }

/**
 * The fields of [step], in a column that scrolls, so the sheet takes a pull at its top and the
 * keyboard does not hide the field typed in. It holds its scroll while a finger is on the map.
 */
@Composable
private fun StepBody(
    step: CreateEventStep,
    state: CreateEventUiState,
    actions: CreateEventActions,
    flowActions: CreateEventFlowActions,
    placePicker: EventPlacePicker,
    offline: Boolean,
    focus: Map<EventFormField, FormFieldFocus>,
) {
  var mapTouched by remember { mutableStateOf(false) }
  StepColumn(step, scrollable = !mapTouched) {
    when (step) {
      CreateEventStep.DETAILS -> {
        if (offline) ConnectionNotice()
        DetailsStep(state, actions, flowActions.onNext, focus)
      }
      CreateEventStep.LOCATION ->
          LocationStep(
              state,
              actions,
              placePicker,
              focus.getValue(EventFormField.ADDRESS),
              onMapTouchChange = { mapTouched = it },
          )
      // The dates; Teams, Shift selection and Review hold no field of the form, and are drawn on
      // their own.
      else -> ActivityPeriod(state, actions, focus)
    }
  }
}

/** The scrolling column of [step], which stops scrolling while [scrollable] is false. */
@Composable
private fun StepColumn(
    step: CreateEventStep,
    scrollable: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
  Column(
      modifier =
          Modifier.fillMaxSize()
              .verticalScroll(rememberScrollState(), enabled = scrollable)
              .padding(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 24.dp)
              .testTag(CreateEventFlowTestTags.step(step)),
      verticalArrangement = Arrangement.spacedBy(20.dp),
      content = content,
  )
}

/**
 * The teams of the draft, each as its [TeamCard], whose menu edits or deletes it; the one edited is
 * its form instead. Under them, the form of a new team, or the button that opens it, until the
 * draft [CreateEventTeamsUiState.isFull], when a line says where to add the others. A team is not
 * required. Nothing is written here. [keepTeams] hides Delete after an unconfirmed save: the event
 * may exist with these teams, which its retry would not take back.
 */
@Composable
private fun TeamsStep(
    teams: CreateEventTeamsUiState,
    actions: CreateEventTeamActions,
    keepTeams: Boolean,
) {
  Text(
      text = stringResource(R.string.create_event_teams_intro),
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.shifterColors.mutedText,
  )
  teams.teams.forEach { team ->
    key(team.id) {
      val form = teams.form
      if (form != null && team.id == teams.editingTeamId) {
        TeamForm(form, actions)
      } else {
        TeamCard(
            team = team,
            canOpenMenu = form == null,
            deleting = false,
            onEdit = { actions.onEdit(team.id) },
            onDelete =
                if (keepTeams) null
                else {
                  { actions.onDelete(team.id) }
                },
            modifier = Modifier.testTag(CreateEventFlowTestTags.team(team.id)),
        )
      }
    }
  }
  val form = teams.form
  if (form != null && teams.editingTeamId == null) TeamForm(form, actions)
  if (form == null && teams.isFull) {
    Text(
        text =
            pluralStringResource(
                R.plurals.create_event_teams_full,
                CreateEventTeamsUiState.MAX_NEW_TEAMS,
                CreateEventTeamsUiState.MAX_NEW_TEAMS,
            ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.shifterColors.mutedText,
        modifier = Modifier.testTag(CreateEventFlowTestTags.TEAMS_FULL),
    )
  } else if (form == null) {
    OutlinedButton(
        onClick = actions.onAdd,
        shape = MaterialTheme.shapes.medium,
        modifier =
            Modifier.fillMaxWidth().height(48.dp).testTag(CreateEventFlowTestTags.ADD_TEAM_BUTTON),
    ) {
      Text(stringResource(R.string.create_event_teams_add), fontWeight = FontWeight.SemiBold)
    }
  }
}

/**
 * The team form of [state], with its rules, and the buttons that keep the team or drop the form.
 */
@Composable
private fun TeamForm(state: CreateTeamUiState, actions: CreateEventTeamActions) {
  Column(
      modifier = Modifier.testTag(CreateEventFlowTestTags.TEAM_FORM),
      verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    CreateTeamContent(state = state, actions = actions.form)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      OutlinedButton(
          onClick = actions.onCancel,
          shape = MaterialTheme.shapes.medium,
          modifier =
              Modifier.weight(1f).height(48.dp).testTag(CreateEventFlowTestTags.CANCEL_TEAM_BUTTON),
      ) {
        Text(stringResource(R.string.create_event_teams_cancel), fontWeight = FontWeight.SemiBold)
      }
      Box(Modifier.weight(1f)) {
        FormPrimaryButton(
            text = stringResource(R.string.create_event_teams_save),
            onClick = actions.onSave,
            testTag = CreateEventFlowTestTags.SAVE_TEAM_BUTTON,
        )
      }
    }
  }
}

/**
 * The cover, the title, the type and the description. The keyboard's Next goes from the title to
 * the description, over the type buttons between them, and from the description to the next step.
 */
@Composable
private fun DetailsStep(
    state: CreateEventUiState,
    actions: CreateEventActions,
    onNext: () -> Unit,
    focus: Map<EventFormField, FormFieldFocus>,
) {
  val descriptionFocus = focus.getValue(EventFormField.DESCRIPTION)
  Text(
      text = stringResource(R.string.create_event_intro),
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.shifterColors.mutedText,
  )
  CoverSection(state, actions)
  EventTextField(
      value = state.title,
      onValueChange = actions.onTitleChange,
      label = R.string.create_event_field_title,
      field = EventFormField.TITLE,
      state = state,
      testTag = CreateEventScreenTestTags.TITLE_FIELD,
      onImeAction = { descriptionFocus.focusRequester.requestFocus() },
      focus = focus.getValue(EventFormField.TITLE),
  )
  TypeSelector(
      selected = state.type,
      error = state.errorFor(EventFormField.TYPE),
      onTypeChange = actions.onTypeChange,
      focus = focus.getValue(EventFormField.TYPE),
  )
  EventTextField(
      value = state.description,
      onValueChange = actions.onDescriptionChange,
      label = R.string.create_event_field_description,
      field = EventFormField.DESCRIPTION,
      state = state,
      testTag = CreateEventScreenTestTags.DESCRIPTION_FIELD,
      singleLine = false,
      // Next rather than a new line, as on the title: the description is a short text.
      imeAction = ImeAction.Next,
      onImeAction = onNext,
      focus = descriptionFocus,
  )
  Text(
      text = stringResource(R.string.create_event_description_hint),
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.shifterColors.mutedText,
  )
}

/** The address, mandatory, then the point on the map, optional (#747). */
@Composable
private fun LocationStep(
    state: CreateEventUiState,
    actions: CreateEventActions,
    placePicker: EventPlacePicker,
    focus: FormFieldFocus,
    onMapTouchChange: (Boolean) -> Unit,
) {
  EventTextField(
      value = state.address,
      onValueChange = actions.onAddressChange,
      label = R.string.create_event_field_address,
      field = EventFormField.ADDRESS,
      state = state,
      testTag = CreateEventScreenTestTags.ADDRESS_FIELD,
      // The only text field of the step: Done closes the keyboard, to show the map under it.
      imeAction = ImeAction.Done,
      focus = focus,
  )
  LocationSection(state, actions, onMapTouchChange, placePicker)
}

/**
 * The grid of the Shifts tab in its edit mode, over the event's days: a tap opens or closes a slot
 * of the draft, and the slots outside the event are greyed out. Nothing is written before Create.
 */
@Composable
private fun ShiftsStep(shifts: ShiftSelectionUiState, onSlot: (ShiftSlot) -> Unit) {
  Text(
      text = stringResource(R.string.create_event_shifts_intro),
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.shifterColors.mutedText,
  )
  // The grid draws shifts: the draft's are shifts of no event yet, chosen by nobody.
  val drafts =
      remember(shifts.slots) {
        shifts.slots.map {
          Shift(eventId = "", startAt = it.startAt, endAt = it.endAt, createdAt = Instant.EPOCH)
        }
      }
  ShiftGrid(
      days = shifts.days,
      shifts = drafts,
      mode = ShiftGridMode.EDIT,
      zone = shifts.zone,
      period = shifts.period,
      onSlot = onSlot,
  )
  if (shifts.missing) {
    ErrorText(R.string.create_event_error_no_slot, CreateEventFlowTestTags.SLOTS_MISSING_ERROR)
  }
}

/**
 * Every part of the event as it will be created, its [teams] and its [shifts] too, each with an
 * Edit that opens its step, while [canEdit].
 */
@Composable
private fun ReviewStep(
    state: CreateEventUiState,
    teams: List<Team>,
    shifts: ShiftSelectionUiState,
    onEdit: (CreateEventStep) -> Unit,
    canEdit: Boolean,
) {
  Text(
      text = stringResource(R.string.create_event_review_intro),
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.shifterColors.mutedText,
  )
  CreationCover(
      state.type ?: EventType.OTHER,
      state.title.trim(),
      state.cover,
      CreateEventFlowTestTags.REVIEW_COVER,
  )
  ReviewPart(CreateEventStep.DETAILS, canEdit, onEdit) {
    ReviewLine(state.title.trim(), emphasized = true)
    state.type?.let { ReviewLine(stringResource(it.label)) }
    ReviewLine(state.description.trim(), maxLines = REVIEW_DESCRIPTION_LINES)
  }
  ReviewPart(CreateEventStep.LOCATION, canEdit, onEdit) {
    ReviewLine(state.address.trim(), emphasized = true)
    ReviewLine(
        stringResource(
            if (state.position != null) R.string.create_event_review_on_map
            else R.string.create_event_review_not_on_map
        )
    )
  }
  ReviewPart(CreateEventStep.DATES, canEdit, onEdit) {
    ReviewLine(
        stringResource(
            R.string.create_event_review_period,
            periodEndText(state.startDate, state.startTime),
            periodEndText(state.endDate, state.endTime),
        ),
        emphasized = true,
    )
  }
  ReviewPart(CreateEventStep.TEAMS, canEdit, onEdit) {
    if (teams.isEmpty()) ReviewLine(stringResource(R.string.create_event_review_no_team))
    teams.forEach { ReviewLine(it.name, emphasized = true) }
  }
  ReviewPart(CreateEventStep.SHIFTS, canEdit, onEdit) {
    val count = shifts.slots.size
    ReviewLine(
        pluralStringResource(R.plurals.create_event_review_slots, count, count, shifts.openHours),
        emphasized = true,
    )
    ReviewLine(
        pluralStringResource(
            R.plurals.create_event_review_slot_days,
            shifts.slotDays,
            shifts.slotDays,
        )
    )
  }
}

/** "Wed 21 Jul 2027 14:00", or what is chosen of it: Review only opens once both are. */
private fun periodEndText(date: LocalDate?, time: LocalTime?): String =
    listOfNotNull(date?.formatWeekday(withYear = true), time?.formatTime()).joinToString(" ")

/** The cover and shareable code of the event that was saved. */
@Composable
private fun CreatedStep(event: CreatedEventSummary, cover: ChosenCover?, onCopy: () -> Unit) {
  Column(
      modifier =
          Modifier.fillMaxSize()
              .verticalScroll(rememberScrollState())
              .padding(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 24.dp),
      verticalArrangement = Arrangement.spacedBy(20.dp),
  ) {
    CreationCover(event.type, event.title, cover, CreateEventFlowTestTags.CREATED_COVER)
    JoinCodeCard(event.joinCode, onCopy = onCopy)
    Text(
        text = stringResource(R.string.event_created_code_hint),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.shifterColors.mutedText,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
  }
}

/** The selected photo or the default cover, shared by Review and the confirmation. */
@Composable
private fun CreationCover(type: EventType, title: String, cover: ChosenCover?, testTag: String) {
  val photo = remember(cover) { cover?.let(::decodeCover) }
  EventCover(
      type = type,
      title = title,
      photo = photo,
      modifier =
          Modifier.fillMaxWidth()
              .aspectRatio(COVER_RATIO)
              .clip(MaterialTheme.shapes.large)
              .semantics(mergeDescendants = true) {}
              .testTag(testTag),
  )
}

/**
 * A card of Review, named after [step], holding [content], with an Edit that opens [step], while
 * [canEdit].
 */
@Composable
private fun ReviewPart(
    step: CreateEventStep,
    canEdit: Boolean,
    onEdit: (CreateEventStep) -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
  Column(
      modifier =
          Modifier.fillMaxWidth()
              .clip(MaterialTheme.shapes.large)
              .background(MaterialTheme.colorScheme.surfaceVariant)
              .padding(start = 16.dp, end = 4.dp, bottom = 12.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
          text = stringResource(step.title).uppercase(),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.weight(1f),
      )
      val editDescription =
          stringResource(R.string.create_event_review_edit_part, stringResource(step.title))
      TextButton(
          onClick = { onEdit(step) },
          enabled = canEdit,
          modifier =
              Modifier.height(48.dp)
                  .semantics { contentDescription = editDescription }
                  .testTag(CreateEventFlowTestTags.reviewEdit(step)),
      ) {
        Text(stringResource(R.string.create_event_review_edit), fontWeight = FontWeight.SemiBold)
      }
    }
    // Read as one by TalkBack, after the name of the part and its Edit, which names the part.
    Column(
        modifier =
            Modifier.padding(end = 12.dp)
                .semantics(mergeDescendants = true) {}
                .testTag(CreateEventFlowTestTags.reviewPart(step)),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        content = content,
    )
  }
}

/** A line of a part of Review; the first one of a part is [emphasized]. */
@Composable
private fun ReviewLine(text: String, emphasized: Boolean = false, maxLines: Int = Int.MAX_VALUE) {
  Text(
      text = text,
      style = MaterialTheme.typography.bodyMedium,
      fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Normal,
      color =
          if (emphasized) MaterialTheme.colorScheme.onSurface
          else MaterialTheme.colorScheme.onSurfaceVariant,
      maxLines = maxLines,
      overflow = TextOverflow.Ellipsis,
  )
}

/** How many lines of the description Review shows: enough to recognise it, the rest elided. */
private const val REVIEW_DESCRIPTION_LINES = 3

/**
 * The buttons of the sheet: Back from the second step on, then Next, or Create on Review, which
 * shows above them why the last Create did not go through. Both are off while the event, its teams
 * or its slots are written ([busy]), Back too once the event exists, and Create while a photo just
 * chosen is prepared, so the event does not go without it. Once the event and its teams exist but
 * its slots could not all be opened, they are Skip and Try again.
 */
@Composable
private fun StepButtons(
    step: CreateEventStep,
    state: CreateEventUiState,
    shifts: ShiftSelectionUiState,
    flowActions: CreateEventFlowActions,
    busy: Boolean,
    canGoBack: Boolean,
    offline: Boolean,
) {
  val isReview = step == CreateEventStep.REVIEW
  val openFailed = shifts.openError != null
  if (isReview) SaveProblems(state, shifts.openError, offline)
  Row(
      modifier =
          Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 16.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    if (step.ordinal > 0) {
      OutlinedButton(
          onClick = if (openFailed) flowActions.onSkipSlots else flowActions.onBack,
          enabled = if (openFailed) !busy else canGoBack,
          shape = MaterialTheme.shapes.medium,
          modifier =
              Modifier.weight(1f)
                  .height(48.dp)
                  .testTag(
                      if (openFailed) CreateEventFlowTestTags.SKIP_SLOTS_BUTTON
                      else CreateEventFlowTestTags.BACK_BUTTON
                  ),
      ) {
        Text(
            stringResource(
                if (openFailed) R.string.create_event_skip_slots else R.string.step_flow_back
            ),
            fontWeight = FontWeight.SemiBold,
        )
      }
    }
    Box(Modifier.weight(if (step.ordinal > 0) 2f else 1f)) {
      FormPrimaryButton(
          text = stringResource(primaryLabel(isReview, openFailed)),
          onClick = flowActions.onNext,
          testTag =
              if (isReview) CreateEventScreenTestTags.SUBMIT_BUTTON
              else CreateEventFlowTestTags.NEXT_BUTTON,
          enabled = !busy && !(isReview && state.isPreparingCover),
          isLoading = busy,
          loadingIndicatorTestTag = CreateEventScreenTestTags.SAVING_INDICATOR,
      )
    }
  }
}

/**
 * The label of the main button: Next, or on Review, Create, which reads as Try again once the
 * event's slots failed to open ([openFailed]), so it does not seem to create another event.
 */
@StringRes
private fun primaryLabel(isReview: Boolean, openFailed: Boolean): Int =
    when {
      openFailed -> R.string.create_event_retry_slots
      !isReview -> R.string.step_flow_next
      else -> R.string.create_event_submit
    }

@Composable
private fun ConnectionNotice() {
  OfflineNotice(
      modifier = Modifier.testTag(CreateEventFlowTestTags.OFFLINE_NOTICE),
      text = stringResource(R.string.create_event_needs_connection),
  )
}

/**
 * Why the last Create did not go through, if it did not, above the buttons of Review, or why the
 * slots of the event it created could not all be opened, if [openError].
 */
@Composable
private fun SaveProblems(state: CreateEventUiState, openError: SlotsOpenError?, offline: Boolean) {
  Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    if (state.coverUploadFailed) {
      ErrorText(
          R.string.create_event_error_cover_upload,
          CreateEventScreenTestTags.COVER_UPLOAD_ERROR,
      )
    }
    if (state.notSignedIn) {
      ErrorText(
          R.string.create_event_error_not_signed_in,
          CreateEventScreenTestTags.NOT_SIGNED_IN_ERROR,
      )
    }
    if (state.offline) {
      ErrorText(R.string.create_event_error_offline, CreateEventScreenTestTags.OFFLINE_ERROR)
    } else if (offline && state.createdEvent == null) {
      ConnectionNotice()
    }
    if (state.saveUnconfirmed) SaveUnconfirmed()
    openError?.let {
      ErrorText(
          if (it == SlotsOpenError.OFFLINE) R.string.create_event_error_slots_offline
          else R.string.create_event_error_slots_failed,
          CreateEventFlowTestTags.SLOTS_OPEN_ERROR,
      )
    }
  }
}

/**
 * A warning rather than an error: the event may have been created, so it must not read as a
 * failure, but a muted line was missed.
 */
@Composable
private fun SaveUnconfirmed() {
  Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    Icon(
        imageVector = Icons.Filled.Warning,
        // The text says it all; the icon only draws the eye.
        contentDescription = null,
        tint = MaterialTheme.shifterColors.warning,
        modifier = Modifier.size(16.dp).testTag(CreateEventScreenTestTags.SAVE_UNCONFIRMED_ICON),
    )
    Text(
        text = stringResource(R.string.create_event_save_unconfirmed),
        color = MaterialTheme.shifterColors.warning,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.testTag(CreateEventScreenTestTags.SAVE_UNCONFIRMED),
    )
  }
}
