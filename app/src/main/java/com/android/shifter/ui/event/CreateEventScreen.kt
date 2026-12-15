// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Fable 5.1 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
package com.swent.shifter.ui.event

import android.graphics.BitmapFactory
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.swent.shifter.R
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.ui.components.EventCover
import com.swent.shifter.ui.components.FailureSnackbar
import com.swent.shifter.ui.components.FieldLabel
import com.swent.shifter.ui.components.FormPrimaryButton
import com.swent.shifter.ui.components.FormTextField
import com.swent.shifter.ui.components.PhotoPickerFactory
import com.swent.shifter.ui.components.ShifterLoadingIndicator
import com.swent.shifter.ui.components.ShifterTopBar
import com.swent.shifter.ui.components.icon
import com.swent.shifter.ui.components.isWindowShortForACalendar
import com.swent.shifter.ui.components.label
import com.swent.shifter.ui.components.rememberSystemPhotoPicker
import com.swent.shifter.ui.components.toPickerDate
import com.swent.shifter.ui.components.toPickerMillis
import com.swent.shifter.ui.map.PlaceOnMap
import com.swent.shifter.ui.map.PlaceOnMapTestTags
import com.swent.shifter.ui.theme.ShifterTheme
import com.swent.shifter.ui.theme.shifterColors
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

object CreateEventScreenTestTags {
  const val COVER = "CreateEventCover"
  const val COVER_TYPE = "CreateEventCoverType"
  const val COVER_TITLE = "CreateEventCoverTitle"
  const val CHOOSE_PHOTO_BUTTON = "CreateEventChoosePhotoButton"
  const val COVER_PHOTO = "CreateEventCoverPhoto"
  const val CHANGE_PHOTO_BUTTON = "CreateEventChangePhotoButton"
  const val REMOVE_PHOTO_BUTTON = "CreateEventRemovePhotoButton"
  const val COVER_PREPARING = "CreateEventCoverPreparing"
  const val COVER_UNREADABLE_ERROR = "CreateEventCoverUnreadableError"
  const val COVER_UPLOAD_ERROR = "CreateEventCoverUploadError"
  const val TITLE_FIELD = "CreateEventTitleField"
  const val DESCRIPTION_FIELD = "CreateEventDescriptionField"
  const val ADDRESS_FIELD = "CreateEventAddressField"
  const val LOCATION_RULE = "CreateEventLocationRule"
  const val LOCATION_MAP = "CreateEventLocationMap"
  const val CLEAR_LOCATION_BUTTON = "CreateEventClearLocationButton"
  const val START_FIELD = "CreateEventStartField"
  const val END_FIELD = "CreateEventEndField"
  const val SUBMIT_BUTTON = "CreateEventSubmitButton"
  const val SAVING_INDICATOR = "CreateEventSavingIndicator"
  const val NOT_SIGNED_IN_ERROR = "CreateEventNotSignedInError"
  const val OFFLINE_ERROR = "CreateEventOfflineError"
  const val SAVE_UNCONFIRMED = "CreateEventSaveUnconfirmed"
  const val SAVE_UNCONFIRMED_ICON = "CreateEventSaveUnconfirmedIcon"

  /** Confirm button shared by the date and the time dialogs: only one is ever open at a time. */
  const val PICKER_CONFIRM = "CreateEventPickerConfirm"
  const val DATE_PICKER = "CreateEventDatePicker"
  const val TIME_PICKER = "CreateEventTimePicker"

  fun typeChip(type: EventType) = "CreateEventTypeChip_${type.name}"

  fun error(field: EventFormField) = "CreateEventError_${field.name}"
}

/**
 * Lets an organizer create an event.
 *
 * @param onEventCreated called once with the persisted event, e.g. to open it, even if the screen
 *   is recomposed or recreated afterwards.
 * @param onBack called when the organizer leaves without creating the event.
 * @param photoPicker builds the picker "Choose a photo" and "Change" open: the system's Photo
 *   Picker, or a fake in tests.
 */
@Composable
fun CreateEventScreen(
    viewModel: CreateEventViewModel,
    onEventCreated: (Event) -> Unit,
    onBack: () -> Unit,
    photoPicker: PhotoPickerFactory = { rememberSystemPhotoPicker(it) },
) {
  val uiState by viewModel.uiState.collectAsState()
  val picker = photoPicker(viewModel::onCoverPhotoPicked)

  val createdEvent = uiState.createdEvent
  LaunchedEffect(createdEvent, uiState.createdEventHandled) {
    if (createdEvent != null && !uiState.createdEventHandled) {
      viewModel.onEventCreatedHandled()
      onEventCreated(createdEvent)
    }
  }

  CreateEventContent(
      state = uiState,
      actions =
          CreateEventActions(
              onTitleChange = viewModel::onTitleChange,
              onDescriptionChange = viewModel::onDescriptionChange,
              onTypeChange = viewModel::onTypeChange,
              onAddressChange = viewModel::onAddressChange,
              onLocationPicked = viewModel::onLocationPicked,
              onClearLocation = viewModel::onClearLocation,
              onStartAtChange = viewModel::onStartAtChange,
              onEndAtChange = viewModel::onEndAtChange,
              onChoosePhoto = picker::pick,
              onRemovePhoto = viewModel::onRemoveCoverPhoto,
              onSubmit = viewModel::createEvent,
              onErrorShown = viewModel::onErrorShown,
              onBack = onBack,
          ),
  )
}

/** Every interaction of the event creation form, grouped so the form takes a single parameter. */
data class CreateEventActions(
    val onTitleChange: (String) -> Unit = {},
    val onDescriptionChange: (String) -> Unit = {},
    val onTypeChange: (EventType) -> Unit = {},
    val onAddressChange: (String) -> Unit = {},
    val onLocationPicked: (GeoPosition) -> Unit = {},
    val onClearLocation: () -> Unit = {},
    val onStartAtChange: (String) -> Unit = {},
    val onEndAtChange: (String) -> Unit = {},
    /** Opens the picker, to choose the cover photo or to change it. */
    val onChoosePhoto: () -> Unit = {},
    val onRemovePhoto: () -> Unit = {},
    val onSubmit: () -> Unit = {},
    /** Reports the failed save said, once its Snackbar is gone. */
    val onErrorShown: () -> Unit = {},
    val onBack: () -> Unit = {},
)

/**
 * Stateless form of [CreateEventScreen]: renders [state] and reports every interaction.
 *
 * A failed save is said in a Snackbar of [snackbarHostState], whose Retry submits the form again,
 * as it is when tapped: edits made meanwhile are saved with it.
 */
@Composable
fun CreateEventContent(
    state: CreateEventUiState,
    actions: CreateEventActions,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
  // The keyboard's Next goes from one text field to the next, over the type buttons between them.
  val descriptionFocus = remember { FocusRequester() }
  val addressFocus = remember { FocusRequester() }
  FailureSnackbar(
      failure = state.saveFailure,
      message = stringResource(R.string.create_event_error_save_failed),
      hostState = snackbarHostState,
      onShown = actions.onErrorShown,
      onRetry = { actions.onSubmit() },
  )
  Scaffold(
      snackbarHost = { SnackbarHost(snackbarHostState) },
      topBar = {
        ShifterTopBar(
            title = stringResource(R.string.create_event_title),
            onBack = actions.onBack,
        )
      },
  ) { padding ->
    // Held while a finger is on the map, so the page does not take the drags meant for it.
    var mapTouched by remember { mutableStateOf(false) }
    Column(
        modifier =
            Modifier.fillMaxSize()
                .padding(padding)
                // The Scaffold leaves room for the bars, not the keyboard: the fields scroll above
                // it.
                .consumeWindowInsets(padding)
                .imePadding()
                .verticalScroll(rememberScrollState(), enabled = !mapTouched)
                .padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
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
          onImeAction = { descriptionFocus.requestFocus() },
      )
      TypeSelector(
          selected = state.type,
          error = state.errorFor(EventFormField.TYPE),
          onTypeChange = actions.onTypeChange,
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
          onImeAction = { addressFocus.requestFocus() },
          focusRequester = descriptionFocus,
      )
      Text(
          text = stringResource(R.string.create_event_description_hint),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.shifterColors.mutedText,
      )
      EventTextField(
          value = state.address,
          onValueChange = actions.onAddressChange,
          label = R.string.create_event_field_address,
          field = EventFormField.ADDRESS,
          state = state,
          testTag = CreateEventScreenTestTags.ADDRESS_FIELD,
          // The last text field: the dates below are picked, so Done closes the keyboard.
          imeAction = ImeAction.Done,
          focusRequester = addressFocus,
      )
      LocationSection(state, actions, onMapTouchChange = { mapTouched = it })
      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
      ActivityPeriod(state, actions.onStartAtChange, actions.onEndAtChange)

      if (state.coverUploadFailed) {
        ErrorText(
            text = R.string.create_event_error_cover_upload,
            testTag = CreateEventScreenTestTags.COVER_UPLOAD_ERROR,
        )
      }

      if (state.notSignedIn) {
        Text(
            text = stringResource(R.string.create_event_error_not_signed_in),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.testTag(CreateEventScreenTestTags.NOT_SIGNED_IN_ERROR),
        )
      }

      if (state.offline) {
        Text(
            text = stringResource(R.string.create_event_error_offline),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.testTag(CreateEventScreenTestTags.OFFLINE_ERROR),
        )
      }

      if (state.saveUnconfirmed) {
        // A warning rather than an error: the event may have been created, so it must not read as
        // a failure, but a muted line was missed. The theme is dark only, which the warning colour
        // is chosen for.
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          Icon(
              imageVector = Icons.Filled.Warning,
              // The text says it all; the icon only draws the eye.
              contentDescription = null,
              tint = MaterialTheme.shifterColors.warning,
              modifier =
                  Modifier.size(16.dp).testTag(CreateEventScreenTestTags.SAVE_UNCONFIRMED_ICON),
          )
          Text(
              text = stringResource(R.string.create_event_save_unconfirmed),
              color = MaterialTheme.shifterColors.warning,
              style = MaterialTheme.typography.bodySmall,
              modifier = Modifier.testTag(CreateEventScreenTestTags.SAVE_UNCONFIRMED),
          )
        }
      }

      FormPrimaryButton(
          text = stringResource(R.string.create_event_submit),
          onClick = actions.onSubmit,
          testTag = CreateEventScreenTestTags.SUBMIT_BUTTON,
          enabled = !state.isSaving && !state.isPreparingCover,
          isLoading = state.isSaving,
          loadingIndicatorTestTag = CreateEventScreenTestTags.SAVING_INDICATOR,
      )
    }
  }
}

/**
 * The optional point of the event, picked on the map, never typed as numbers (#747). The address
 * above stays mandatory, unlike a mission's, and removing the point keeps it. The map is the
 * [PlaceOnMap] the mission form shows too.
 */
@Composable
private fun LocationSection(
    state: CreateEventUiState,
    actions: CreateEventActions,
    onMapTouchChange: (Boolean) -> Unit,
) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    PlaceOnMap(
        position = state.position,
        onPick = actions.onLocationPicked,
        onRemove = actions.onClearLocation,
        pinLabel = stringResource(R.string.map_pin_event_location),
        tags = PLACE_ON_MAP_TAGS,
        modifier = Modifier.fillMaxWidth().height(PLACE_MAP_HEIGHT),
        enabled = !state.isSaving,
        onTouchChange = onMapTouchChange,
    )
    Text(
        text = stringResource(R.string.create_event_location_rule),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.shifterColors.mutedText,
        modifier = Modifier.testTag(CreateEventScreenTestTags.LOCATION_RULE),
    )
  }
}

private val PLACE_ON_MAP_TAGS =
    PlaceOnMapTestTags(
        map = CreateEventScreenTestTags.LOCATION_MAP,
        remove = CreateEventScreenTestTags.CLEAR_LOCATION_BUTTON,
    )

/** The map's height in the scrolling form: room to aim, with the fields around it still in view. */
private val PLACE_MAP_HEIGHT = 240.dp

/**
 * The cover the event will get: the photo the organizer chose (#921), with "Change" and a bin on
 * it, or else the default cover drawn from the type and the title as they are filled in, before a
 * type is chosen the cover of [EventType.OTHER] and a placeholder until there is a title, with
 * "Choose a photo" under it.
 */
@Composable
private fun CoverSection(state: CreateEventUiState, actions: CreateEventActions) {
  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    // Read once, as "Cover, Optional".
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.semantics(mergeDescendants = true) {},
    ) {
      Text(
          text = stringResource(R.string.create_event_cover_label).uppercase(),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.weight(1f),
      )
      Text(
          text = stringResource(R.string.create_event_cover_optional),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.shifterColors.mutedText,
      )
    }
    val cover = state.cover
    if (cover != null) {
      // Decoded once per photo: a JPEG of at most 1600 px, quick enough for the main thread.
      val photo = remember(cover) { decodeCover(cover) }
      CoverPhoto(photo, state, actions)
    } else {
      DefaultCover(state, actions)
    }
    if (state.coverUnreadable) {
      ErrorText(
          text = R.string.create_event_error_cover_unreadable,
          testTag = CreateEventScreenTestTags.COVER_UNREADABLE_ERROR,
      )
    }
  }
}

/** The cover drawn from the type and the title, with "Choose a photo" under it. */
@Composable
private fun DefaultCover(state: CreateEventUiState, actions: CreateEventActions) {
  Box {
    EventCover(
        type = state.type ?: EventType.OTHER,
        title =
            state.title.trim().ifEmpty { stringResource(R.string.create_event_cover_placeholder) },
        pillModifier = Modifier.testTag(CreateEventScreenTestTags.COVER_TYPE),
        titleModifier = Modifier.testTag(CreateEventScreenTestTags.COVER_TITLE),
        modifier =
            Modifier.fillMaxWidth()
                .aspectRatio(COVER_RATIO)
                .clip(MaterialTheme.shapes.large)
                // One stop for TalkBack, the pill and the title, e.g. "Sport, Paléo Festival".
                .semantics(mergeDescendants = true) {}
                .testTag(CreateEventScreenTestTags.COVER),
    )
    if (state.isPreparingCover) PreparingIndicator()
  }
  OutlinedButton(
      onClick = actions.onChoosePhoto,
      enabled = !state.isSaving && !state.isPreparingCover,
      shape = MaterialTheme.shapes.medium,
      modifier =
          Modifier.fillMaxWidth()
              .height(48.dp)
              .testTag(CreateEventScreenTestTags.CHOOSE_PHOTO_BUTTON),
  ) {
    Icon(Icons.Outlined.Image, contentDescription = null, modifier = Modifier.size(20.dp))
    Text(
        text = stringResource(R.string.create_event_cover_choose_photo),
        modifier = Modifier.padding(start = 8.dp),
    )
  }
}

/** Spins on the cover while the photo just chosen is read and compressed. */
@Composable
private fun BoxScope.PreparingIndicator() {
  ShifterLoadingIndicator(
      modifier = Modifier.align(Alignment.Center).testTag(CreateEventScreenTestTags.COVER_PREPARING)
  )
}

/**
 * The [photo] chosen as the cover, cropped to the cover's shape, with "Change", which opens the
 * picker again, and a bin, which brings back the default cover, both off while the event is saved
 * or another photo is prepared. A photo that does not decode, which the compressor that wrote it
 * makes unlikely, leaves the cover blank rather than hiding that one is chosen.
 */
@Composable
private fun CoverPhoto(
    photo: ImageBitmap?,
    state: CreateEventUiState,
    actions: CreateEventActions,
) {
  val enabled = !state.isSaving && !state.isPreparingCover
  Box(
      modifier =
          Modifier.fillMaxWidth()
              .aspectRatio(COVER_RATIO)
              .clip(MaterialTheme.shapes.large)
              .background(MaterialTheme.colorScheme.surfaceVariant)
              .testTag(CreateEventScreenTestTags.COVER)
  ) {
    if (photo != null) {
      Image(
          bitmap = photo,
          contentDescription = stringResource(R.string.create_event_cover_photo_description),
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize().testTag(CreateEventScreenTestTags.COVER_PHOTO),
      )
    }
    if (state.isPreparingCover) PreparingIndicator()
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        // A disabled Surface looks the same: faded, as Material's disabled content, while saving.
        modifier =
            Modifier.align(Alignment.BottomEnd)
                .padding(12.dp)
                .alpha(if (enabled) 1f else DISABLED_ACTION_ALPHA),
    ) {
      // Dark pills, so they read on any photo, light or dark.
      Surface(
          onClick = actions.onChoosePhoto,
          enabled = enabled,
          shape = CircleShape,
          color = MaterialTheme.shifterColors.photoActionBackground,
          contentColor = MaterialTheme.shifterColors.onPhotoAction,
          modifier = Modifier.height(40.dp).testTag(CreateEventScreenTestTags.CHANGE_PHOTO_BUTTON),
      ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 14.dp),
        ) {
          Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text(
              text = stringResource(R.string.create_event_cover_change_photo),
              style = MaterialTheme.typography.labelLarge,
          )
        }
      }
      Surface(
          onClick = actions.onRemovePhoto,
          enabled = enabled,
          shape = CircleShape,
          color = MaterialTheme.shifterColors.photoActionBackground,
          contentColor = MaterialTheme.shifterColors.onPhotoAction,
          modifier = Modifier.size(40.dp).testTag(CreateEventScreenTestTags.REMOVE_PHOTO_BUTTON),
      ) {
        Box(contentAlignment = Alignment.Center) {
          Icon(
              Icons.Outlined.Delete,
              contentDescription = stringResource(R.string.create_event_cover_remove_photo),
              modifier = Modifier.size(18.dp),
          )
        }
      }
    }
  }
}

/** A line in the error colour under the part of the form it is about. */
@Composable
private fun ErrorText(@StringRes text: Int, testTag: String) {
  Text(
      text = stringResource(text),
      color = MaterialTheme.colorScheme.error,
      style = MaterialTheme.typography.bodySmall,
      modifier = Modifier.testTag(testTag),
  )
}

/** The cover chosen, decoded to be drawn, or null in the unlikely case its JPEG does not decode. */
private fun decodeCover(cover: ChosenCover): ImageBitmap? =
    BitmapFactory.decodeByteArray(cover.jpeg, 0, cover.jpeg.size)?.asImageBitmap()

/**
 * How much of the photo's buttons shows while they are disabled, as Material's disabled content.
 */
private const val DISABLED_ACTION_ALPHA = 0.38f

/** The proportion of the cover in the Figma, 358 × 201. */
private const val COVER_RATIO = 16f / 9f

/**
 * A [FormTextField] showing the error of [field], disabled while the event is saved. [imeAction],
 * [onImeAction] and [focusRequester] are passed on to it, to say where the keyboard's action leads.
 */
@Composable
private fun EventTextField(
    value: String,
    onValueChange: (String) -> Unit,
    @StringRes label: Int,
    field: EventFormField,
    state: CreateEventUiState,
    testTag: String,
    singleLine: Boolean = true,
    imeAction: ImeAction? = null,
    onImeAction: (() -> Unit)? = null,
    focusRequester: FocusRequester? = null,
) {
  val error = state.errorFor(field)
  FormTextField(
      value = value,
      onValueChange = onValueChange,
      label = stringResource(label),
      isError = error != null,
      enabled = !state.isSaving,
      testTag = testTag,
      singleLine = singleLine,
      minLines = 2,
      imeAction = imeAction,
      onImeAction = onImeAction,
      focusRequester = focusRequester,
      supportingText =
          error?.let {
            {
              Text(
                  text = stringResource(it.message),
                  modifier = Modifier.testTag(CreateEventScreenTestTags.error(field)),
              )
            }
          },
  )
}

/** Second part of the form: when the event takes place. */
@Composable
private fun ActivityPeriod(
    state: CreateEventUiState,
    onStartAtChange: (String) -> Unit,
    onEndAtChange: (String) -> Unit,
) {
  Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
    val summary =
        listOfNotNull(
            state.title.trim().ifEmpty { null },
            state.type?.let { stringResource(it.label) },
        )
    if (summary.isNotEmpty()) {
      Text(
          text = summary.joinToString(" · "),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.shifterColors.mutedText,
      )
    }
    Text(
        text = stringResource(R.string.create_event_period_title),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onBackground,
    )
    Text(
        text = stringResource(R.string.create_event_period_instructions),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      DateCard(
          value = state.startAt,
          onValueChange = onStartAtChange,
          label = R.string.create_event_field_start,
          field = EventFormField.START,
          state = state,
          testTag = CreateEventScreenTestTags.START_FIELD,
          modifier = Modifier.weight(1f),
      )
      DateCard(
          value = state.endAt,
          onValueChange = onEndAtChange,
          label = R.string.create_event_field_end,
          field = EventFormField.END,
          state = state,
          testTag = CreateEventScreenTestTags.END_FIELD,
          modifier = Modifier.weight(1f),
      )
    }
  }
}

/**
 * A start or end date, shown as a highlighted card that opens the pickers when tapped. It cannot be
 * typed, like the fields of the mission form, so it only ever holds a date the pickers wrote.
 */
@Composable
private fun DateCard(
    value: String,
    onValueChange: (String) -> Unit,
    @StringRes label: Int,
    field: EventFormField,
    state: CreateEventUiState,
    testTag: String,
    modifier: Modifier = Modifier,
) {
  var open by rememberSaveable { mutableStateOf(false) }
  val fieldError = state.errorFor(field)
  val labelText = stringResource(label)
  val errorText = fieldError?.let { stringResource(it.message) }
  val displayedValue = value.ifEmpty { stringResource(R.string.create_event_date_time_hint) }
  val colorScheme = MaterialTheme.colorScheme
  val shape = MaterialTheme.shapes.medium
  Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Column(
        modifier =
            Modifier.fillMaxWidth()
                .clip(shape)
                .background(colorScheme.primaryContainer)
                .border(
                    1.dp,
                    if (fieldError != null) colorScheme.error else colorScheme.primary,
                    shape,
                )
                .clickable(
                    enabled = !state.isSaving,
                    onClickLabel = stringResource(R.string.create_event_pick_date_time, labelText),
                    role = Role.Button,
                ) {
                  open = true
                }
                .padding(12.dp)
                .testTag(testTag)
                .semantics {
                  contentDescription = "$labelText, $displayedValue"
                  if (errorText != null) error(errorText)
                },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        // The card's description gives the label and the value to TalkBack, the label text is only
        // visual.
        Text(
            text = labelText,
            style = MaterialTheme.typography.labelSmall,
            color = colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).clearAndSetSemantics {},
        )
        Icon(
            imageVector = Icons.Filled.DateRange,
            contentDescription = null,
        )
      }
      if (value.isEmpty()) {
        Text(
            text = displayedValue,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.shifterColors.mutedText,
        )
      } else {
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
        )
      }
    }
    DateTimePickerDialogs(
        value = value,
        onValueChange = onValueChange,
        open = open,
        onClose = { open = false },
    )
    if (errorText != null) {
      Text(
          text = errorText,
          color = colorScheme.error,
          style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.testTag(CreateEventScreenTestTags.error(field)),
      )
    }
  }
}

/**
 * The dialogs of a [DateCard]: while [open], a Material3 [DatePicker], then a [TimePicker] once a
 * day is confirmed. They write the result back through [onValueChange] in
 * [EVENT_DATE_TIME_FORMATTER], the format the card shows.
 *
 * The existing [value] is preselected when it parses, read as strictly as the ViewModel reads it,
 * so confirming twice can never write a day the organizer did not choose. The date dialog's OK is
 * disabled while no day is selected, which happens when the year is outside the picker's range, so
 * the time dialog only ever opens with a day to write. Cancelling or dismissing either dialog
 * leaves [value] untouched and forgets the day picked, so a later tap starts over from the date.
 * The date is read and written in UTC midnight millis, the representation Material3 uses, so the
 * chosen day never shifts with the device's zone.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateTimePickerDialogs(
    value: String,
    onValueChange: (String) -> Unit,
    open: Boolean,
    onClose: () -> Unit,
) {
  // The day confirmed in the date dialog, which is what opens the time dialog: that one is open
  // exactly while there is a day to write, and both survive a configuration change as an epoch day.
  var pickedEpochDay by rememberSaveable { mutableStateOf<Long?>(null) }
  val existing = remember(value) { parseEventDateTime(value) }

  if (open) {
    val initialDay = existing?.toLocalDate() ?: LocalDate.now()
    // A day outside the picker's year range is not preselected: the dialog opens with no selection.
    val pickerState =
        rememberDatePickerState(initialSelectedDateMillis = initialDay.toPickerMillis())
    // The calendar is taller than a phone in landscape: there it scrolls under the dialog's
    // buttons, which stay put below, rather than being cut off. Upright it fits and does not move.
    val calendarScroll = rememberScrollState()
    val shortWindow = isWindowShortForACalendar()
    DatePickerDialog(
        onDismissRequest = onClose,
        confirmButton = {
          TextButton(
              onClick = {
                pickerState.selectedDateMillis?.let {
                  pickedEpochDay = it.toPickerDate().toEpochDay()
                }
                onClose()
              },
              // Nothing to confirm without a day: the time dialog would have nothing to write.
              enabled = pickerState.selectedDateMillis != null,
              modifier = Modifier.testTag(CreateEventScreenTestTags.PICKER_CONFIRM),
          ) {
            Text(stringResource(R.string.dialog_confirm))
          }
        },
        dismissButton = {
          TextButton(onClick = onClose) { Text(stringResource(R.string.dialog_cancel)) }
        },
    ) {
      DatePicker(
          state = pickerState,
          modifier =
              Modifier.then(if (shortWindow) Modifier.verticalScroll(calendarScroll) else Modifier)
                  .testTag(CreateEventScreenTestTags.DATE_PICKER),
      )
    }
  }

  val pickedDay = pickedEpochDay
  if (pickedDay != null) {
    val start = existing?.toLocalTime() ?: LocalTime.NOON
    val pickerState =
        rememberTimePickerState(
            initialHour = start.hour,
            initialMinute = start.minute,
            is24Hour = true,
        )
    AlertDialog(
        onDismissRequest = { pickedEpochDay = null },
        // The dial lies down in landscape, wider than a platform dialog: let it size itself.
        properties = DialogProperties(usePlatformDefaultWidth = false),
        confirmButton = {
          TextButton(
              onClick = {
                val dateTime =
                    LocalDateTime.of(
                        LocalDate.ofEpochDay(pickedDay),
                        LocalTime.of(pickerState.hour, pickerState.minute),
                    )
                onValueChange(dateTime.format(EVENT_DATE_TIME_FORMATTER))
                pickedEpochDay = null
              },
              modifier = Modifier.testTag(CreateEventScreenTestTags.PICKER_CONFIRM),
          ) {
            Text(stringResource(R.string.dialog_confirm))
          }
        },
        dismissButton = {
          TextButton(onClick = { pickedEpochDay = null }) {
            Text(stringResource(R.string.dialog_cancel))
          }
        },
        text = {
          TimePicker(
              state = pickerState,
              modifier = Modifier.testTag(CreateEventScreenTestTags.TIME_PICKER),
          )
        },
    )
  }
}

/** Two-column grid of selectable event type cards. */
@Composable
private fun TypeSelector(
    selected: EventType?,
    error: EventFormError?,
    onTypeChange: (EventType) -> Unit,
) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    FieldLabel(
        if (selected == null) stringResource(R.string.create_event_field_type)
        else
            stringResource(
                R.string.create_event_field_type_selected,
                stringResource(selected.label),
            )
    )
    EventType.entries.chunked(2).forEach { rowTypes ->
      Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        rowTypes.forEach { type ->
          TypeOption(
              type = type,
              selected = type == selected,
              onClick = { onTypeChange(type) },
              modifier = Modifier.weight(1f),
          )
        }
        if (rowTypes.size == 1) Spacer(Modifier.weight(1f))
      }
    }
    if (error != null) {
      Text(
          text = stringResource(error.message),
          color = MaterialTheme.colorScheme.error,
          style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.testTag(CreateEventScreenTestTags.error(EventFormField.TYPE)),
      )
    }
  }
}

@Composable
private fun TypeOption(
    type: EventType,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
  val colorScheme = MaterialTheme.colorScheme
  val shape = MaterialTheme.shapes.medium
  val accent = if (selected) colorScheme.primary else colorScheme.onSurfaceVariant
  Row(
      modifier =
          modifier
              .height(76.dp)
              .clip(shape)
              .background(
                  if (selected) colorScheme.primaryContainer else colorScheme.surfaceVariant
              )
              .border(
                  width = if (selected) 2.dp else 1.dp,
                  color = if (selected) colorScheme.primary else colorScheme.outline,
                  shape = shape,
              )
              .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
              .padding(12.dp)
              .testTag(CreateEventScreenTestTags.typeChip(type)),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
        imageVector = type.icon,
        contentDescription = null,
        tint = accent,
        modifier = Modifier.size(22.dp),
    )
    Text(
        text = stringResource(type.label),
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        color = colorScheme.onSurface,
        modifier = Modifier.weight(1f),
    )
    Icon(
        imageVector = if (selected) Icons.Outlined.CheckCircle else Icons.Outlined.Circle,
        contentDescription = null,
        tint = accent,
        modifier = Modifier.size(16.dp),
    )
  }
}

@get:StringRes
private val EventFormError.message: Int
  get() =
      when (this) {
        EventFormError.TITLE_EMPTY -> R.string.create_event_error_title_empty
        EventFormError.TITLE_TOO_LONG -> R.string.create_event_error_title_too_long
        EventFormError.DESCRIPTION_EMPTY -> R.string.create_event_error_description_empty
        EventFormError.DESCRIPTION_TOO_LONG -> R.string.create_event_error_description_too_long
        EventFormError.TYPE_MISSING -> R.string.create_event_error_type_missing
        EventFormError.ADDRESS_EMPTY -> R.string.create_event_error_address_empty
        EventFormError.START_INVALID,
        EventFormError.END_INVALID -> R.string.create_event_error_date_invalid
        EventFormError.START_IN_PAST -> R.string.create_event_error_start_in_past
        EventFormError.END_NOT_AFTER_START -> R.string.create_event_error_end_not_after_start
      }

@Preview(showBackground = true)
@Composable
private fun CreateEventContentPreview() {
  ShifterTheme {
    CreateEventContent(
        state =
            CreateEventUiState(
                title = "Paléo Festival",
                type = EventType.MUSIC,
                errors = setOf(EventFormError.START_INVALID),
            ),
        actions = CreateEventActions(),
    )
  }
}
