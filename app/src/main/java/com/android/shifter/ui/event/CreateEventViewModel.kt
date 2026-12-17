// Co-authored-by: OpenAI Codex (GPT-6) <codex@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Fable 5.1 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
package com.swent.shifter.ui.event

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.model.event.CoverPhotoCompressor
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventCoverRepository
import com.swent.shifter.model.event.EventCoverRepositoryException
import com.swent.shifter.model.event.EventLocation
import com.swent.shifter.model.event.EventRepository
import com.swent.shifter.model.event.EventRepositoryException
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.model.team.Team
import com.swent.shifter.ui.components.ActionFailure
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeParseException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** A field of the event creation form, in screen order. */
enum class EventFormField {
  TITLE,
  TYPE,
  DESCRIPTION,
  ADDRESS,
  START,
  END,
}

/** Why a field of the event creation form is invalid. Each error belongs to exactly one [field]. */
enum class EventFormError(val field: EventFormField) {
  TITLE_EMPTY(EventFormField.TITLE),
  TITLE_TOO_LONG(EventFormField.TITLE),
  DESCRIPTION_EMPTY(EventFormField.DESCRIPTION),
  DESCRIPTION_TOO_LONG(EventFormField.DESCRIPTION),
  TYPE_MISSING(EventFormField.TYPE),
  ADDRESS_EMPTY(EventFormField.ADDRESS),
  START_MISSING(EventFormField.START),
  START_IN_PAST(EventFormField.START),
  END_MISSING(EventFormField.END),
  END_NOT_AFTER_START(EventFormField.END),
}

/**
 * The photo the organizer chose as the cover of the event (#921), already compressed by
 * [CoverPhotoCompressor]: the JPEG uploaded with the event and shown on the form.
 *
 * A plain class rather than a data class, so two choices of the same photo stay two choices: the
 * one uploaded is told apart from one chosen since by identity.
 */
class ChosenCover(val jpeg: ByteArray)

/**
 * State of the event creation screen.
 *
 * Each end of the event is kept as its day and its time, picked apart like a mission's (#1080), so
 * one chosen without the other is kept until the organizer picks the other.
 *
 * @property rejectedSubmissions increments when Next or Create finds validation errors.
 * @property firstRejectedField the first invalid field of the last rejected action.
 * @property today the first day the event can start, by the ViewModel's clock, so the pickers and
 *   the validation agree on it.
 * @property errors the current validation errors, of the fields already checked: by a step's Next
 *   ([CreateEventViewModel.checkFields]) or by a submit, which checks them all. Empty until then,
 *   so an untouched field is not shown in red; from then on they are kept up to date on every edit.
 *   A start in the past and an end before the start are the exception, shown as soon as the dates
 *   are chosen (#746): they only exist once they are, so an empty form never opens in red.
 * @property saveFailure the backend refused or failed the last save, so the event was not created;
 *   a refusal offers no Retry. Kept, with everything typed, until the screen has said it
 *   ([CreateEventViewModel.onErrorShown]): an edit meanwhile does not take it back, so its Snackbar
 *   stays until it times out.
 * @property notSignedIn the last submit found nobody signed in, so nothing was saved.
 * @property offline the last save found no connection: creating an event needs the server, which
 *   reserves its join code, so nothing was queued and the organizer has to try again online.
 * @property saveUnconfirmed the last save timed out on a slow connection: the backend has not
 *   confirmed it, but it may still have created the event. Trying again is safe: it writes the same
 *   event, which keeps its join code.
 * @property mayBeWritten a save went unconfirmed once, so the event may exist with the teams it was
 *   sent with, whatever the attempts since: unlike [saveUnconfirmed], it is never cleared, and it
 *   is kept while Android stops the app. The flow then keeps those teams (#415).
 * @property createdEvent the confirmation details of the persisted event, null before success.
 * @property position the optional point of the event, picked on the map, never typed as numbers
 *   (#747). The address stays mandatory on its own.
 * @property cover the photo chosen as the cover, null for the default cover drawn from the type.
 * @property isPreparingCover whether a photo just chosen is still being read and compressed: the
 *   event is not created meanwhile, so it does not go without it.
 * @property coverUnreadable the last photo chosen could not be read, so the cover did not change.
 * @property coverUploadFailed the last save could not upload the cover for another reason than
 *   being offline (e.g. refused), so the event was not created. Removing the cover is then how the
 *   organizer creates the event anyway; offline, [offline] is set instead.
 */
data class CreateEventUiState(
    val title: String = "",
    val description: String = "",
    val type: EventType? = null,
    val address: String = "",
    val position: GeoPosition? = null,
    val startDate: LocalDate? = null,
    val startTime: LocalTime? = null,
    val endDate: LocalDate? = null,
    val endTime: LocalTime? = null,
    val today: LocalDate = LocalDate.now(),
    val errors: Set<EventFormError> = emptySet(),
    val rejectedSubmissions: Int = 0,
    val firstRejectedField: EventFormField? = null,
    val isSaving: Boolean = false,
    val saveFailure: ActionFailure<Unit>? = null,
    val notSignedIn: Boolean = false,
    val offline: Boolean = false,
    val saveUnconfirmed: Boolean = false,
    val mayBeWritten: Boolean = false,
    val createdEvent: CreatedEventSummary? = null,
    val cover: ChosenCover? = null,
    val isPreparingCover: Boolean = false,
    val coverUnreadable: Boolean = false,
    val coverUploadFailed: Boolean = false,
) {
  /** The error to show under [field], or null when it is valid. */
  fun errorFor(field: EventFormField): EventFormError? = errors.firstOrNull { it.field == field }
}

/** The saved event details needed by the confirmation page, small enough for saved state. */
data class CreatedEventSummary(
    val id: String,
    val title: String,
    val type: EventType,
    val joinCode: String,
    val hasCover: Boolean,
) : java.io.Serializable

/**
 * Holds the event creation form, validates it and creates the event through [repository].
 *
 * With a cover photo, the event is created in three steps (#921): its id is taken from
 * [EventRepository.newEventId], the photo is uploaded under that id through [covers], then the
 * event is created with that id and [Event.hasCover] set. A failed upload creates no event, so an
 * event never says it has a cover it does not have.
 *
 * @param covers where the cover photo is uploaded.
 * @param coverPhotos reads and compresses the photo the organizer picks, and keeps the right to
 *   read it again once the app was stopped.
 * @param currentUserId returns the signed-in user's id, who becomes the organizer of the event, or
 *   null when nobody is signed in.
 * @param clock source of the current time, used to reject events starting in the past and to stamp
 *   [Event.createdAt]; inject a fixed clock in tests.
 * @param savedState where the form is kept while Android stops the app to free memory, e.g. while
 *   the photo picker is open: the destination's own handle, so the fields and the event's id come
 *   back with the screen. Required, since a handle of its own would be restored from nothing.
 */
class CreateEventViewModel(
    private val repository: EventRepository,
    private val covers: EventCoverRepository,
    private val coverPhotos: CoverPhotoCompressor,
    private val currentUserId: () -> String?,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val savedState: SavedStateHandle,
) : ViewModel() {

  private val _uiState = MutableStateFlow(savedState.savedForm().copy(today = LocalDate.now(clock)))
  val uiState: StateFlow<CreateEventUiState> = _uiState.asStateFlow()

  /**
   * The fields checked so far, by a step's Next or by a submit, whose errors from then on follow
   * every edit. Only these are ever shown, so a step does not show the errors of one not reached.
   */
  private var checkedFields: Set<EventFormField> = emptySet()

  /**
   * Id of the event this form creates, kept across retries: a save that timed out may still reach
   * the backend later, so a retry must overwrite that event instead of creating a duplicate. Its
   * cover is uploaded under it before the event exists.
   *
   * Saved with the form, so a retry after Android stopped the app writes that same event too,
   * rather than a second one with a second join code.
   */
  private val eventId =
      savedState.get<String>(EVENT_ID_KEY)
          ?: repository.newEventId().also { savedState[EVENT_ID_KEY] = it }

  /** The photo being read and compressed, cancelled when another one is chosen or it is removed. */
  private var preparingCover: Job? = null

  /**
   * Where the teams of a submit that came while a photo was being prepared are read, e.g. the Retry
   * of a failed save: it is held until the photo is ready or removed, rather than dropped without a
   * word, and then reads the teams as they are. Null while no submit is held.
   */
  private var heldSubmit: (() -> List<Team>)? = null

  /**
   * The cover already uploaded, so a retry after a failed or unconfirmed save does not upload it
   * again. Compared by identity with [CreateEventUiState.cover].
   */
  private var uploaded: ChosenCover? = null

  init {
    val created = _uiState.value.createdEvent
    if (created != null) {
      if (created.hasCover) restoreCreatedCover(created.id)
    } else {
      restoreDraftCover()
    }
  }

  private fun restoreDraftCover() {
    // The photo chosen before Android stopped the app is read again, so the cover comes back with
    // the form. It no longer opening is not an error: the cover is then the default one.
    savedState.get<String>(COVER_PHOTO_KEY)?.let { prepareCover(it, reportFailure = false) }
  }

  /** Recovers an uploaded cover after process recreation, falling back to the event type. */
  private fun restoreCreatedCover(id: String) {
    viewModelScope.launch {
      val jpeg =
          try {
            covers.getCover(id)
          } catch (e: CancellationException) {
            throw e
          } catch (_: EventCoverRepositoryException) {
            null
          }
      if (jpeg != null) _uiState.update { it.copy(cover = ChosenCover(jpeg)) }
    }
  }

  fun onTitleChange(title: String) = edit { it.copy(title = title) }

  fun onDescriptionChange(description: String) = edit { it.copy(description = description) }

  fun onTypeChange(type: EventType) = edit { it.copy(type = type) }

  fun onAddressChange(address: String) = edit { it.copy(address = address) }

  /**
   * Makes [position], the point a drag of the map came to rest on, the event's. Ignored while the
   * event saves: a drag still settling as the save starts must not change the point it saves.
   */
  fun onLocationPicked(position: GeoPosition) {
    if (_uiState.value.isSaving) return
    edit { it.copy(position = position) }
  }

  /** Removes the point, keeping the address: the event is then saved with no point. */
  fun onClearLocation() {
    if (_uiState.value.isSaving) return
    edit { it.copy(position = null) }
  }

  fun onStartDateChange(date: LocalDate) = edit { it.copy(startDate = date) }

  fun onStartTimeChange(time: LocalTime) = edit { it.copy(startTime = time) }

  fun onEndDateChange(date: LocalDate) = edit { it.copy(endDate = date) }

  fun onEndTimeChange(time: LocalTime) = edit { it.copy(endTime = time) }

  /**
   * Reads and compresses the photo at [photoUri], picked by the organizer, and makes it the cover,
   * in place of the one chosen before, if any. A photo that cannot be read leaves the cover as it
   * was. Ignored while saving, so the event is not created with a cover it does not show.
   */
  fun onCoverPhotoPicked(photoUri: String) {
    if (_uiState.value.isSaving) return
    prepareCover(photoUri, reportFailure = true)
  }

  /**
   * The work behind choosing a photo, shared with reading back the one restored with the form.
   * [reportFailure] tells whether a photo that cannot be read is reported next to the cover, as one
   * just chosen is, or only forgotten, as a restored one is.
   */
  private fun prepareCover(photoUri: String, reportFailure: Boolean) {
    preparingCover?.cancel()
    edit { it.copy(isPreparingCover = true, coverUnreadable = false) }
    preparingCover = viewModelScope.launch {
      val jpeg =
          try {
            coverPhotos.compress(photoUri)
          } catch (e: CancellationException) {
            throw e
          } catch (_: Exception) {
            giveUpOnPhoto(photoUri, reportFailure)
            return@launch
          }
      keepOnly(photoUri)
      edit { it.copy(cover = ChosenCover(jpeg), isPreparingCover = false) }
      submitIfHeld()
    }
  }

  /** Runs the submit held while the photo was prepared, if any, on the form as it now is. */
  private fun submitIfHeld() {
    val teams = heldSubmit ?: return
    heldSubmit = null
    createEvent(teams)
  }

  /**
   * Makes [photoUri] the one photo the form keeps the right to read, letting go of the one it kept
   * before. Taken once the photo is read rather than as it is chosen, so what the form keeps is
   * always the photo it shows: the picker's own grant holds until the app is stopped, which is well
   * past the moment the photo is compressed.
   */
  private fun keepOnly(photoUri: String) {
    coverPhotos.keep(photoUri)
    savedState
        .get<String>(COVER_PHOTO_KEY)
        ?.takeIf { it != photoUri }
        ?.let { coverPhotos.release(it) }
    savedState[COVER_PHOTO_KEY] = photoUri
  }

  /**
   * Gives up on [photoUri], keeping the cover as it was. One just chosen is [reported] as
   * unreadable, so the organizer knows why nothing changed; one restored with the form is only
   * forgotten, since the organizer did nothing and the default cover answers for it. [reported] is
   * written rather than merged, since [prepareCover] clears it before every attempt.
   *
   * The photo is forgotten only while none is on the form: one that failed to be read *again* is
   * still the cover shown, which it can only stay by being kept, in case the app is stopped before
   * the organizer picks another one. By the same rule, a photo chosen while a restored one is still
   * being read leaves that restored one kept when it fails: the form shows the default cover, the
   * restored photo never having been decoded, but that photo is still the one the form comes back
   * to, rather than one a failed replacement threw away.
   */
  private fun giveUpOnPhoto(photoUri: String, reported: Boolean) {
    val showsNoPhoto = _uiState.value.cover == null
    if (showsNoPhoto && savedState.get<String>(COVER_PHOTO_KEY) == photoUri) forgetPhoto()
    // A held submit is dropped: the event would go without the photo, and the error next to the
    // cover says why nothing was saved.
    heldSubmit = null
    _uiState.update { it.copy(isPreparingCover = false, coverUnreadable = reported) }
  }

  /**
   * Lets go of the right to read the photo the form keeps, if any, and forgets it: it was removed,
   * stored with the event, or can no longer be read.
   */
  private fun forgetPhoto() {
    savedState.get<String>(COVER_PHOTO_KEY)?.let { coverPhotos.release(it) }
    savedState[COVER_PHOTO_KEY] = null
  }

  /**
   * Removes the cover photo: the event gets the default cover of its type. Ignored while saving.
   */
  fun onRemoveCoverPhoto() {
    if (_uiState.value.isSaving) return
    preparingCover?.cancel()
    forgetPhoto()
    edit { it.copy(cover = null, isPreparingCover = false, coverUnreadable = false) }
    submitIfHeld()
  }

  /**
   * Validates the form and, when it is valid, creates the event with its [teams], in one commit
   * (#415), after uploading its cover photo if it has one. Ignored while saving and once the event
   * has been created, so a second tap cannot create it twice. While a photo is being prepared, it
   * waits for it, so the event does not go without it: its submit button is disabled meanwhile, but
   * the Retry of a failed save is not.
   *
   * The creation of the event is bounded by [SAVE_TIMEOUT_MILLIS], the upload of its cover by the
   * repository: it gives up after about half a minute without the server's confirmation, even while
   * a slow connection is still sending it, and the form then says the organizer is offline.
   *
   * @param teams reads the teams set up in the creation as they are when the event is written,
   *   which a submit held for the photo does later: they are written under the event whatever their
   *   [Team.eventId], a failed save writes none of them, and its retry writes them in the same
   *   place.
   */
  fun createEvent(teams: () -> List<Team> = { emptyList() }) {
    val form = _uiState.value
    if (form.isSaving || form.createdEvent != null) return
    if (form.isPreparingCover) {
      heldSubmit = teams
      return
    }
    checkedFields = EventFormField.entries.toSet()
    val errors = validate(form)
    if (errors.isNotEmpty()) {
      _uiState.update {
        it.copy(
            errors = errors,
            rejectedSubmissions = it.rejectedSubmissions + 1,
            firstRejectedField = errors.minBy { error -> error.field.ordinal }.field,
            saveFailure = null,
            notSignedIn = false,
            offline = false,
        )
      }
      return
    }
    val organizerId = currentUserId()
    if (organizerId == null) {
      _uiState.update {
        it.copy(errors = emptySet(), saveFailure = null, notSignedIn = true, offline = false)
      }
      return
    }
    val teamsToWrite = teams()
    // Validation guarantees the type and both dates are present and parseable.
    val event =
        Event(
            id = eventId,
            organizerId = organizerId,
            title = form.title.trim(),
            description = form.description.trim(),
            type = checkNotNull(form.type),
            startAt = checkNotNull(instantOf(form.startDate, form.startTime)),
            endAt = checkNotNull(instantOf(form.endDate, form.endTime)),
            location = EventLocation(address = form.address.trim(), position = form.position),
            createdAt = clock.instant(),
        )
    _uiState.update {
      it.copy(
          errors = emptySet(),
          isSaving = true,
          saveFailure = null,
          notSignedIn = false,
          offline = false,
          saveUnconfirmed = false,
          coverUploadFailed = false,
      )
    }
    viewModelScope.launch {
      val cover = form.cover
      when (cover?.let { upload(it) }) {
        CoverUpload.OFFLINE ->
            return@launch _uiState.update { it.copy(isSaving = false, offline = true) }
        CoverUpload.FAILED ->
            return@launch _uiState.update { it.copy(isSaving = false, coverUploadFailed = true) }
        CoverUpload.STORED,
        null -> Unit
      }
      try {
        // On a slow connection, the backend may neither confirm nor reject the write, so stop
        // waiting at some point instead of leaving the screen saving forever. The write is not
        // refused, only unconfirmed: it may still have gone through.
        val created =
            withTimeoutOrNull(SAVE_TIMEOUT_MILLIS) {
              repository.createEvent(event.copy(hasCover = cover != null), teamsToWrite)
            }
        onSaveAnswered(created)
      } catch (e: CancellationException) {
        throw e
      } catch (_: EventRepositoryException.Unavailable) {
        _uiState.update { it.copy(isSaving = false, offline = true) }
      } catch (e: Exception) {
        // A refusal of the rules fails the same way again: said without a Retry.
        val failure =
            ActionFailure(Unit, retryable = e !is EventRepositoryException.PermissionDenied)
        _uiState.update { it.copy(isSaving = false, saveFailure = failure) }
      }
    }
  }

  /**
   * Ends a save with the [created] event, or with null when the server did not confirm it in time.
   * The created event is kept with the form, and the photo it was made from is no longer read. An
   * unconfirmed save keeps the photo, since submitting again may have to upload it once more, and
   * marks the event as [CreateEventUiState.mayBeWritten] for good.
   */
  private fun onSaveAnswered(created: Event?) {
    val summary = created?.let {
      CreatedEventSummary(it.id, it.title, it.type, it.joinCode, it.hasCover)
    }
    if (summary != null) {
      savedState[CREATED_EVENT_KEY] = summary
      forgetPhoto()
    } else {
      savedState[MAY_BE_WRITTEN_KEY] = true
    }
    _uiState.update {
      it.copy(
          isSaving = false,
          saveUnconfirmed = summary == null,
          mayBeWritten = it.mayBeWritten || summary == null,
          createdEvent = summary,
      )
    }
  }

  /**
   * Uploads [cover] under the event's id, unless it already was. An upload waits for the server for
   * about half a minute, then gives up as [CoverUpload.OFFLINE], even if it was still progressing:
   * the event could not be created offline either, so the caller shows the offline error, and
   * submitting again retries both.
   */
  private suspend fun upload(cover: ChosenCover): CoverUpload {
    if (uploaded === cover) return CoverUpload.STORED
    return try {
      covers.upload(eventId, cover.jpeg)
      uploaded = cover
      CoverUpload.STORED
    } catch (e: CancellationException) {
      throw e
    } catch (_: EventCoverRepositoryException.Unavailable) {
      CoverUpload.OFFLINE
    } catch (_: Exception) {
      CoverUpload.FAILED
    }
  }

  /** How the upload of the cover ended. */
  private enum class CoverUpload {
    STORED,
    OFFLINE,
    FAILED,
  }

  /** Forgets the failed save once the screen has said it, so that it is said only once. */
  fun onErrorShown() {
    _uiState.update { it.copy(saveFailure = null) }
  }

  /**
   * Checks [fields], the ones of a step of the creation, and shows their errors, along with those
   * of the fields checked before, which still follow every edit. Returns whether [fields] are all
   * valid, for the flow to go on to the next step; nothing is saved.
   */
  fun checkFields(fields: Set<EventFormField>): Boolean {
    checkedFields = checkedFields + fields
    val errors = shownErrors(_uiState.value)
    val firstInvalid = errors.filter { it.field in fields }.minByOrNull { it.field.ordinal }
    _uiState.update {
      if (firstInvalid == null) it.copy(errors = errors)
      else
          it.copy(
              errors = errors,
              rejectedSubmissions = it.rejectedSubmissions + 1,
              firstRejectedField = firstInvalid.field,
          )
    }
    return firstInvalid == null
  }

  private fun edit(change: (CreateEventUiState) -> CreateEventUiState) {
    savedState.putForm(
        _uiState.updateAndGet { state ->
          val edited =
              change(state)
                  .copy(
                      notSignedIn = false,
                      offline = false,
                      coverUploadFailed = false,
                  )
          edited.copy(errors = shownErrors(edited))
        }
    )
  }

  /**
   * The errors of [form] on the fields checked so far, and those between two chosen dates, which do
   * not wait for a check (#746).
   */
  private fun shownErrors(form: CreateEventUiState): Set<EventFormError> =
      validate(form).filterTo(mutableSetOf()) {
        it.field in checkedFields || it in ERRORS_SHOWN_AT_ONCE
      }

  private fun validate(form: CreateEventUiState): Set<EventFormError> = buildSet {
    when {
      form.title.isBlank() -> add(EventFormError.TITLE_EMPTY)
      form.title.trim().length > TITLE_MAX_LENGTH -> add(EventFormError.TITLE_TOO_LONG)
    }
    when {
      form.description.isBlank() -> add(EventFormError.DESCRIPTION_EMPTY)
      form.description.trim().length > DESCRIPTION_MAX_LENGTH ->
          add(EventFormError.DESCRIPTION_TOO_LONG)
    }
    if (form.type == null) add(EventFormError.TYPE_MISSING)
    if (form.address.isBlank()) add(EventFormError.ADDRESS_EMPTY)
    addAll(validateSchedule(form))
  }

  /**
   * The errors of the two ends: each needs its day and its time, the start ahead and the end after
   * it.
   */
  private fun validateSchedule(form: CreateEventUiState): Set<EventFormError> = buildSet {
    val start = instantOf(form.startDate, form.startTime)
    val end = instantOf(form.endDate, form.endTime)
    when {
      start == null -> add(EventFormError.START_MISSING)
      !start.isAfter(clock.instant()) -> add(EventFormError.START_IN_PAST)
    }
    when {
      end == null -> add(EventFormError.END_MISSING)
      start != null && !end.isAfter(start) -> add(EventFormError.END_NOT_AFTER_START)
    }
  }

  /**
   * The zone the dates are read in, the clock's: the slots of the event's shifts are read in it
   * too, so the days of the grid are those the dates name (#1157).
   */
  val zone: ZoneId
    get() = clock.zone

  /**
   * When the dates of [form] say the event runs, its end excluded, or null while either is not
   * chosen or the end is not after the start. Whether the start is still ahead is left to the
   * validation: the period only places the slots of the event's shifts.
   */
  fun periodOf(form: CreateEventUiState): ClosedRange<Instant>? {
    val start = instantOf(form.startDate, form.startTime) ?: return null
    val end = instantOf(form.endDate, form.endTime)?.takeIf { it.isAfter(start) } ?: return null
    return start..end
  }

  /** [date] at [time] in the clock's zone, or null while either is not chosen. */
  private fun instantOf(date: LocalDate?, time: LocalTime?): Instant? =
      if (date == null || time == null) null else date.atTime(time).atZone(clock.zone).toInstant()

  companion object {
    /**
     * The errors shown as soon as they appear, before their step is checked (#746): each needs its
     * dates chosen, so it says something about what the organizer just picked.
     */
    private val ERRORS_SHOWN_AT_ONCE =
        setOf(EventFormError.START_IN_PAST, EventFormError.END_NOT_AFTER_START)

    /** Longest title accepted, so it fits on event cards and in lists. */
    const val TITLE_MAX_LENGTH = 80

    /** Longest description accepted. */
    const val DESCRIPTION_MAX_LENGTH = 2000

    /**
     * How long a save may take before it is reported as unconfirmed, so the organizer can retry.
     */
    const val SAVE_TIMEOUT_MILLIS = 15_000L

    /**
     * Builds the factory for `viewModel(factory = ...)`, since this ViewModel needs constructor
     * arguments.
     */
    fun factory(
        repository: EventRepository,
        covers: EventCoverRepository,
        coverPhotos: CoverPhotoCompressor,
        currentUserId: () -> String?,
        clock: Clock = Clock.systemDefaultZone(),
        savedState: SavedStateHandle,
    ): ViewModelProvider.Factory = viewModelFactory {
      initializer {
        CreateEventViewModel(repository, covers, coverPhotos, currentUserId, clock, savedState)
      }
    }
  }
}

// What the form keeps in its SavedStateHandle. The handle is the destination's own, shared
// with the keys the navigation puts there, so each one says which form it belongs to.
private const val CREATED_EVENT_KEY = "createEvent.createdEvent"
private const val EVENT_ID_KEY = "createEvent.eventId"
private const val MAY_BE_WRITTEN_KEY = "createEvent.mayBeWritten"
private const val TITLE_KEY = "createEvent.title"
private const val DESCRIPTION_KEY = "createEvent.description"
private const val TYPE_KEY = "createEvent.type"
private const val ADDRESS_KEY = "createEvent.address"
private const val LATITUDE_KEY = "createEvent.latitude"
private const val LONGITUDE_KEY = "createEvent.longitude"
private const val START_DATE_KEY = "createEvent.startDate"
private const val START_TIME_KEY = "createEvent.startTime"
private const val END_DATE_KEY = "createEvent.endDate"
private const val END_TIME_KEY = "createEvent.endTime"

/**
 * The photo chosen as the cover, kept apart from the fields: it is written as it is chosen rather
 * than on every edit, and only as the URI it was read from, since its JPEG of up to several hundred
 * kilobytes is far too heavy for a saved state.
 */
private const val COVER_PHOTO_KEY = "createEvent.coverPhoto"

/**
 * Keeps the fields of [form] in this handle, so Android stopping the app does not lose them.
 *
 * Only the fields, the event's id and the cover photo being kept under their own keys: the errors
 * come back on the next submit, which is also what first shows them, and what this leaves out
 * belongs to an attempt that did not outlive the process it was made in — what was being saved,
 * what failed, the map left open. The confirmed result is stored separately when the save succeeds.
 *
 * The point goes in as its two degrees, since [GeoPosition] is plain Kotlin, neither `Parcelable`
 * nor `Serializable`.
 */
private fun SavedStateHandle.putForm(form: CreateEventUiState) {
  this[TITLE_KEY] = form.title
  this[DESCRIPTION_KEY] = form.description
  this[TYPE_KEY] = form.type?.name
  this[ADDRESS_KEY] = form.address
  this[LATITUDE_KEY] = form.position?.latitude
  this[LONGITUDE_KEY] = form.position?.longitude
  this[START_DATE_KEY] = form.startDate?.toString()
  this[START_TIME_KEY] = form.startTime?.toString()
  this[END_DATE_KEY] = form.endDate?.toString()
  this[END_TIME_KEY] = form.endTime?.toString()
}

/**
 * The form [putForm] kept in this handle, or an empty one when it holds none. A type the app no
 * longer has, which an update that renamed one would leave behind, is read as no type rather than
 * thrown on.
 */
private fun SavedStateHandle.savedForm() =
    CreateEventUiState(
        title = get<String>(TITLE_KEY) ?: "",
        description = get<String>(DESCRIPTION_KEY) ?: "",
        type =
            get<String>(TYPE_KEY)?.let { saved ->
              EventType.entries.firstOrNull { it.name == saved }
            },
        address = get<String>(ADDRESS_KEY) ?: "",
        position = savedPosition(),
        startDate = savedDate(START_DATE_KEY),
        startTime = savedTime(START_TIME_KEY),
        endDate = savedDate(END_DATE_KEY),
        endTime = savedTime(END_TIME_KEY),
        mayBeWritten = get<Boolean>(MAY_BE_WRITTEN_KEY) ?: false,
        createdEvent = get<CreatedEventSummary>(CREATED_EVENT_KEY),
    )

/**
 * The day [putForm] kept under [key], as its ISO text since a handle holds no [LocalDate], or null
 * when it kept none or one that does not read back.
 */
private fun SavedStateHandle.savedDate(key: String): LocalDate? =
    get<String>(key)?.let {
      try {
        LocalDate.parse(it)
      } catch (_: DateTimeParseException) {
        null
      }
    }

/** The time [putForm] kept under [key], like [savedDate]. */
private fun SavedStateHandle.savedTime(key: String): LocalTime? =
    get<String>(key)?.let {
      try {
        LocalTime.parse(it)
      } catch (_: DateTimeParseException) {
        null
      }
    }

/** The point [putForm] kept in this handle, or null when it kept none. */
private fun SavedStateHandle.savedPosition(): GeoPosition? {
  val latitude = get<Double>(LATITUDE_KEY) ?: return null
  val longitude = get<Double>(LONGITUDE_KEY) ?: return null
  return GeoPosition(latitude, longitude)
}
