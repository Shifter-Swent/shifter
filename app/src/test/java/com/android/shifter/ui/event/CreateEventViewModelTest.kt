// Co-authored-by: OpenAI Codex (GPT-6) <codex@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Fable 5.1 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
package com.swent.shifter.ui.event

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewmodel.CreationExtras
import com.swent.shifter.model.event.CoverPhotoCompressor
import com.swent.shifter.model.event.EventCoverRepositoryException
import com.swent.shifter.model.event.EventLocation
import com.swent.shifter.model.event.EventRepositoryException
import com.swent.shifter.model.event.EventStatus
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.event.FakeEventCoverRepository
import com.swent.shifter.model.event.FakeEventRepository
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.model.team.Team
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CreateEventViewModelTest {

  private val dispatcher = StandardTestDispatcher()
  private val zone = ZoneId.of("Europe/Zurich")
  /** 1 June 2027, 12:00 in Zurich. */
  private val now = Instant.parse("2027-06-01T10:00:00Z")
  private val clock = Clock.fixed(now, zone)

  private lateinit var repository: FakeEventRepository
  private lateinit var covers: FakeEventCoverRepository
  private lateinit var viewModel: CreateEventViewModel

  /** The photos the picker can return, each with the JPEG it compresses to. */
  private val photos =
      mutableMapOf("content://photo/1" to byteArrayOf(1), "content://photo/2" to byteArrayOf(2))

  /** When set, compressing a photo waits for it, to hold the photo while it is prepared. */
  private var compressing: CompletableDeferred<Unit>? = null

  /** How many photos were compressed. */
  private var compressed = 0

  /**
   * The photos the form keeps the right to read, as the phone would honour them after the app was
   * stopped. At most the one the form shows.
   */
  private val kept = mutableListOf<String>()

  /** Compresses a photo of [photos]; any other cannot be read. */
  private val coverPhotos =
      object : CoverPhotoCompressor {
        override suspend fun compress(photoUri: String): ByteArray {
          compressing?.await()
          compressed++
          return photos[photoUri] ?: throw IOException("unreadable $photoUri")
        }

        override fun keep(photoUri: String) {
          if (photoUri !in kept) kept += photoUri
        }

        override fun release(photoUri: String) {
          kept -= photoUri
        }
      }

  private fun newViewModel(
      savedState: SavedStateHandle = SavedStateHandle(),
      currentUserId: () -> String?,
  ) = CreateEventViewModel(repository, covers, coverPhotos, currentUserId, clock, savedState)

  /**
   * The form as it comes back once Android stopped the app: a new ViewModel, as the restored screen
   * builds, over the handle the gone one wrote in.
   */
  private fun restoredFrom(savedState: SavedStateHandle) =
      newViewModel(savedState) { "organizer-1" }

  /** A point whose five-decimal form is "46.50690, 6.62660", as the map would give it. */
  private val ouchy = GeoPosition(46.5069, 6.6266)
  /** A second point, to move a draft to before cancelling. */
  private val lausanne = GeoPosition(46.5197, 6.6323)

  @Before
  fun setUp() {
    Dispatchers.setMain(dispatcher)
    repository = FakeEventRepository()
    covers = FakeEventCoverRepository()
    viewModel = newViewModel { "organizer-1" }
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun fillValidForm() {
    viewModel.onTitleChange("  Paléo Festival ")
    viewModel.onDescriptionChange("Open-air music festival")
    viewModel.onTypeChange(EventType.MUSIC)
    viewModel.onAddressChange("Route de Saint-Cergue 312, Nyon ")
    setStart(LocalDateTime.of(2027, 7, 21, 14, 0))
    setEnd(LocalDateTime.of(2027, 7, 26, 23, 30))
  }

  /** Picks the start's day and time, as the two fields of the Dates step do. */
  private fun setStart(start: LocalDateTime) {
    viewModel.onStartDateChange(start.toLocalDate())
    viewModel.onStartTimeChange(start.toLocalTime())
  }

  /** Picks the end's day and time, as the two fields of the Dates step do. */
  private fun setEnd(end: LocalDateTime) {
    viewModel.onEndDateChange(end.toLocalDate())
    viewModel.onEndTimeChange(end.toLocalTime())
  }

  /** Picks [position] on the map, as a drag of it coming to rest under the pin does. */
  private fun pick(position: GeoPosition) = viewModel.onLocationPicked(position)

  private val state
    get() = viewModel.uiState.value

  @Test
  fun initialState_isEmptyAndShowsNoError() {
    assertEquals(CreateEventUiState(today = LocalDate.now(clock)), state)
  }

  /** The pickers offer the days from the one the validation counts as today. */
  @Test
  fun initialState_takesTodayFromTheClock() {
    assertEquals(LocalDate.ofInstant(now, zone), state.today)
  }

  @Test
  fun editingFields_updatesStateWithoutValidating() {
    viewModel.onTitleChange("A")
    viewModel.onStartDateChange(LocalDate.of(2020, 1, 1))
    viewModel.onEndTimeChange(LocalTime.of(9, 0))

    assertEquals("A", state.title)
    assertEquals(LocalDate.of(2020, 1, 1), state.startDate)
    assertNull(state.startTime)
    assertNull(state.endDate)
    assertEquals(LocalTime.of(9, 0), state.endTime)
    assertTrue(state.errors.isEmpty())
  }

  @Test
  fun createEvent_withEmptyForm_reportsEveryMissingField() {
    viewModel.createEvent()

    assertEquals(
        setOf(
            EventFormError.TITLE_EMPTY,
            EventFormError.DESCRIPTION_EMPTY,
            EventFormError.TYPE_MISSING,
            EventFormError.ADDRESS_EMPTY,
            EventFormError.START_MISSING,
            EventFormError.END_MISSING,
        ),
        state.errors,
    )
    assertFalse(state.isSaving)
    assertTrue(repository.events.isEmpty())
  }

  @Test
  fun submit_withPersistentErrors_requestsFocusAgain() {
    assertEquals(0, state.rejectedSubmissions)
    viewModel.createEvent()
    assertEquals(1, state.rejectedSubmissions)

    viewModel.onTitleChange("Logistics")
    assertEquals(1, state.rejectedSubmissions)
    assertTrue(state.errors.isNotEmpty())

    viewModel.createEvent()
    assertEquals(2, state.rejectedSubmissions)
    viewModel.createEvent()
    assertEquals(3, state.rejectedSubmissions)
  }

  @Test
  fun createEvent_withBlankText_reportsItAsEmpty() {
    fillValidForm()
    viewModel.onTitleChange("   ")
    viewModel.onAddressChange("\n")

    viewModel.createEvent()

    assertEquals(setOf(EventFormError.TITLE_EMPTY, EventFormError.ADDRESS_EMPTY), state.errors)
  }

  @Test
  fun checkFields_withADayButNoTime_reportsTheStartMissing() {
    viewModel.onStartDateChange(LocalDate.of(2027, 7, 21))

    viewModel.checkFields(setOf(EventFormField.START, EventFormField.END))

    assertEquals(EventFormError.START_MISSING, state.errorFor(EventFormField.START))
  }

  @Test
  fun createEvent_withATimeButNoDay_reportsTheEndMissing() {
    viewModel =
        newViewModel { "organizer-1" }
            .apply {
              onTitleChange("Paléo Festival")
              onDescriptionChange("Open-air music festival")
              onTypeChange(EventType.MUSIC)
              onAddressChange("Nyon")
              onStartDateChange(LocalDate.of(2027, 7, 21))
              onStartTimeChange(LocalTime.of(14, 0))
              onEndTimeChange(LocalTime.of(23, 30))
            }

    viewModel.createEvent()

    assertEquals(setOf(EventFormError.END_MISSING), state.errors)
    assertTrue(repository.events.isEmpty())
  }

  @Test
  fun onEndTimeChange_beforeTheStart_showsTheErrorAtOnce() {
    setStart(LocalDateTime.of(2027, 7, 21, 14, 0))
    setEnd(LocalDateTime.of(2027, 7, 21, 10, 0))

    // Before any Next: the empty title, type and address still wait for their step to be checked.
    assertEquals(setOf(EventFormError.END_NOT_AFTER_START), state.errors)
    assertEquals(EventFormError.END_NOT_AFTER_START, state.errorFor(EventFormField.END))
  }

  @Test
  fun onEndTimeChange_fixingAnEndBeforeTheStart_clearsTheErrorAtOnce() {
    setStart(LocalDateTime.of(2027, 7, 21, 14, 0))
    setEnd(LocalDateTime.of(2027, 7, 21, 10, 0))

    viewModel.onEndTimeChange(LocalTime.of(18, 0))

    assertTrue(state.errors.isEmpty())
  }

  @Test
  fun onStartTimeChange_afterTheEnd_showsTheErrorOnTheEndAtOnce() {
    setStart(LocalDateTime.of(2027, 7, 21, 14, 0))
    setEnd(LocalDateTime.of(2027, 7, 21, 18, 0))

    viewModel.onStartTimeChange(LocalTime.of(20, 0))

    assertEquals(setOf(EventFormError.END_NOT_AFTER_START), state.errors)
  }

  @Test
  fun onStartTimeChange_inThePast_showsTheErrorAtOnce() {
    setStart(LocalDateTime.of(2027, 6, 1, 11, 0))

    assertEquals(setOf(EventFormError.START_IN_PAST), state.errors)
  }

  @Test
  fun onStartTimeChange_fixingAStartInThePast_clearsTheErrorAtOnce() {
    setStart(LocalDateTime.of(2027, 6, 1, 11, 0))

    viewModel.onStartTimeChange(LocalTime.of(14, 0))

    assertTrue(state.errors.isEmpty())
  }

  @Test
  fun onEndDateChange_withoutItsTime_showsNoErrorYet() {
    setStart(LocalDateTime.of(2027, 7, 21, 14, 0))

    viewModel.onEndDateChange(LocalDate.of(2027, 7, 20))

    // A missing time waits for the Dates step to be checked, like any field left empty.
    assertTrue(state.errors.isEmpty())
  }

  @Test
  fun createEvent_rejectsStartInThePastOrNow() {
    fillValidForm()
    setStart(LocalDateTime.of(2027, 6, 1, 12, 0))

    viewModel.createEvent()

    assertEquals(setOf(EventFormError.START_IN_PAST), state.errors)
  }

  @Test
  fun createEvent_rejectsEndNotAfterStart() {
    fillValidForm()
    setEnd(LocalDateTime.of(2027, 7, 21, 14, 0))

    viewModel.createEvent()

    assertEquals(setOf(EventFormError.END_NOT_AFTER_START), state.errors)
    assertEquals(EventFormError.END_NOT_AFTER_START, state.errorFor(EventFormField.END))
    assertNull(state.errorFor(EventFormField.START))
  }

  @Test
  fun createEvent_acceptsStartOneMinuteFromNow() = runTest {
    fillValidForm()
    setStart(LocalDateTime.of(2027, 6, 1, 12, 1))

    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    assertEquals(Instant.parse("2027-06-01T10:01:00Z"), repository.events.single().startAt)
  }

  @Test
  fun createEvent_convertsDatesWithTheOffsetInEffectOnThatDay() = runTest {
    fillValidForm()
    // Zurich is UTC+1 in winter, while the clock's current offset (June) is UTC+2.
    setStart(LocalDateTime.of(2027, 12, 21, 14, 0))
    setEnd(LocalDateTime.of(2027, 12, 21, 18, 0))

    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    assertEquals(Instant.parse("2027-12-21T13:00:00Z"), repository.events.single().startAt)
  }

  @Test
  fun fixingEveryErrorAfterASubmit_clearsErrorsButSavesOnlyOnResubmit() = runTest {
    viewModel.createEvent()

    fillValidForm()
    dispatcher.scheduler.advanceUntilIdle()

    assertTrue(state.errors.isEmpty())
    assertFalse(state.isSaving)
    assertTrue(repository.events.isEmpty())
  }

  @Test
  fun afterAFailedSubmit_errorsFollowEdits() {
    viewModel.createEvent()

    viewModel.onTitleChange("Paléo Festival")

    assertNull(state.errorFor(EventFormField.TITLE))
    assertEquals(EventFormError.DESCRIPTION_EMPTY, state.errorFor(EventFormField.DESCRIPTION))
  }

  @Test
  fun checkFields_showsOnlyTheErrorsOfTheFieldsCheckedAndSavesNothing() {
    val valid = viewModel.checkFields(setOf(EventFormField.ADDRESS))

    assertFalse(valid)
    assertEquals(1, state.rejectedSubmissions)
    assertEquals(EventFormField.ADDRESS, state.firstRejectedField)
    assertEquals(setOf(EventFormError.ADDRESS_EMPTY), state.errors)
    viewModel.onTitleChange(" ")
    assertEquals(setOf(EventFormError.ADDRESS_EMPTY), state.errors)
    assertTrue(repository.events.isEmpty())
  }

  @Test
  fun checkFields_keepsShowingTheFieldsCheckedBefore() {
    viewModel.checkFields(setOf(EventFormField.TITLE))
    viewModel.onAddressChange("Nyon")

    val valid = viewModel.checkFields(setOf(EventFormField.ADDRESS))

    assertTrue(valid)
    assertEquals(1, state.rejectedSubmissions)
    assertEquals(setOf(EventFormError.TITLE_EMPTY), state.errors)
  }

  @Test
  fun createEvent_withValidForm_persistsTrimmedEvent() = runTest {
    fillValidForm()

    viewModel.createEvent()
    assertTrue(state.isSaving)
    dispatcher.scheduler.advanceUntilIdle()

    val saved = repository.events.single()
    assertEquals("organizer-1", saved.organizerId)
    assertEquals("Paléo Festival", saved.title)
    assertEquals("Open-air music festival", saved.description)
    assertEquals(EventType.MUSIC, saved.type)
    assertEquals(EventLocation("Route de Saint-Cergue 312, Nyon"), saved.location)
    assertEquals(Instant.parse("2027-07-21T12:00:00Z"), saved.startAt)
    assertEquals(Instant.parse("2027-07-26T21:30:00Z"), saved.endAt)
    assertEquals(now, saved.createdAt)
    assertEquals(EventStatus.PREPARATION, saved.status)
    assertFalse(state.isSaving)
    assertTrue(state.errors.isEmpty())
    assertEquals(saved.joinCode, state.createdEvent?.joinCode)
  }

  @Test
  fun createEvent_withTeams_writesThemUnderTheEvent() = runTest {
    fillValidForm()

    viewModel.createEvent { listOf(BAR) }
    dispatcher.scheduler.advanceUntilIdle()

    val saved = repository.events.single()
    assertEquals(listOf(BAR.copy(eventId = saved.id)), repository.teams[saved.id])
  }

  @Test
  fun createEvent_whileSaving_isIgnored() = runTest {
    fillValidForm()

    viewModel.createEvent()
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    assertEquals(1, repository.events.size)
  }

  @Test
  fun restoredAfterSuccess_keepsTheJoinCodeAndUploadedCoverAndPreventsAnotherWrite() = runTest {
    val savedState = SavedStateHandle()
    viewModel = restoredFrom(savedState)
    fillValidForm()
    viewModel.onCoverPhotoPicked("content://photo/1")
    dispatcher.scheduler.advanceUntilIdle()
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()
    val saved = repository.events.single()

    val restored = restoredFrom(savedState)
    restored.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    assertEquals(saved.joinCode, restored.uiState.value.createdEvent?.joinCode)
    assertEquals(saved.title, restored.uiState.value.createdEvent?.title)
    assertEquals(listOf<Byte>(1), restored.uiState.value.cover?.jpeg?.toList())
    assertEquals(listOf(saved), repository.events)
  }

  @Test
  fun restoredAfterSuccess_withTheCoverUnreadable_showsTheDefaultCoverAndKeepsTheCode() = runTest {
    val savedState = SavedStateHandle()
    viewModel = restoredFrom(savedState)
    fillValidForm()
    viewModel.onCoverPhotoPicked("content://photo/1")
    dispatcher.scheduler.advanceUntilIdle()
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()
    val saved = repository.events.single()
    covers.failure = EventCoverRepositoryException.Unavailable()

    val restored = restoredFrom(savedState)
    dispatcher.scheduler.advanceUntilIdle()
    restored.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    val state = restored.uiState.value
    assertNull(state.cover)
    assertNull(state.saveFailure)
    assertEquals(saved.joinCode, state.createdEvent?.joinCode)
    assertEquals(listOf(saved), repository.events)
  }

  @Test
  fun secondSubmitAfterSuccess_createsNothing() = runTest {
    fillValidForm()
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()
    val created = state.createdEvent

    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    assertEquals(1, repository.events.size)
    assertEquals(created, state.createdEvent)
    assertFalse(state.isSaving)
  }

  @Test
  fun createEvent_acceptsTitleAndDescriptionAtMaxLength() = runTest {
    fillValidForm()
    viewModel.onTitleChange("a".repeat(CreateEventViewModel.TITLE_MAX_LENGTH))
    viewModel.onDescriptionChange("b".repeat(CreateEventViewModel.DESCRIPTION_MAX_LENGTH))

    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    assertTrue(state.errors.isEmpty())
    assertEquals(1, repository.events.size)
  }

  @Test
  fun createEvent_rejectsTitleAndDescriptionOverMaxLength() {
    fillValidForm()
    viewModel.onTitleChange("a".repeat(CreateEventViewModel.TITLE_MAX_LENGTH + 1))
    viewModel.onDescriptionChange("b".repeat(CreateEventViewModel.DESCRIPTION_MAX_LENGTH + 1))

    viewModel.createEvent()

    assertEquals(
        setOf(EventFormError.TITLE_TOO_LONG, EventFormError.DESCRIPTION_TOO_LONG),
        state.errors,
    )
    assertTrue(repository.events.isEmpty())
  }

  @Test
  fun maxLength_ignoresSurroundingWhitespace() {
    fillValidForm()
    viewModel.onTitleChange("  " + "a".repeat(CreateEventViewModel.TITLE_MAX_LENGTH) + "  ")

    viewModel.createEvent()

    assertNull(state.errorFor(EventFormField.TITLE))
  }

  @Test
  fun factory_createsViewModelWithGivenDependencies() = runTest {
    val savedState = SavedStateHandle()
    val factory =
        CreateEventViewModel.factory(
            repository,
            covers,
            coverPhotos,
            currentUserId = { "organizer-2" },
            clock,
            savedState,
        )
    viewModel = factory.create(CreateEventViewModel::class.java, CreationExtras.Empty)

    fillValidForm()
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    assertEquals("organizer-2", repository.events.single().organizerId)
  }

  @Test
  fun factory_keepsTheFormInTheHandleItIsGiven() {
    val savedState = SavedStateHandle()
    val factory =
        CreateEventViewModel.factory(
            repository,
            covers,
            coverPhotos,
            { "organizer-1" },
            clock,
            savedState,
        )
    viewModel = factory.create(CreateEventViewModel::class.java, CreationExtras.Empty)

    fillValidForm()

    assertEquals("  Paléo Festival ", restoredFrom(savedState).uiState.value.title)
  }

  @Test
  fun createEvent_whenRefused_reportsAFailureWithoutRetry() = runTest {
    fillValidForm()
    repository.failure = EventRepositoryException.PermissionDenied()

    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    assertFalse(checkNotNull(state.saveFailure).retryable)
    assertNull(state.createdEvent)
  }

  @Test
  fun createEvent_whenRepositoryFails_reportsFailureAndAllowsRetry() = runTest {
    fillValidForm()
    repository.failure = IllegalStateException("offline")

    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    assertTrue(checkNotNull(state.saveFailure).retryable)
    assertFalse(state.saveUnconfirmed)
    assertFalse(state.isSaving)
    assertNull(state.createdEvent)

    repository.failure = null
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    assertNull(state.saveFailure)
    assertEquals(repository.events.single().joinCode, state.createdEvent?.joinCode)
  }

  @Test
  fun createEvent_offline_reportsItAndClearsItOnEdit() = runTest {
    fillValidForm()
    repository.failure = EventRepositoryException.Unavailable()

    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    // Nothing is queued: creating an event needs the server, which reserves its join code.
    assertTrue(state.offline)
    assertNull(state.saveFailure)
    assertFalse(state.saveUnconfirmed)
    assertFalse(state.isSaving)
    assertNull(state.createdEvent)

    viewModel.onTitleChange("Paléo")
    assertFalse(state.offline)
  }

  @Test
  fun createEvent_whenSaveIsNeverConfirmed_reportsItUnconfirmedAfterTimeout() = runTest {
    fillValidForm()
    repository.unconfirmedWrites = true

    viewModel.createEvent()
    dispatcher.scheduler.advanceTimeBy(CreateEventViewModel.SAVE_TIMEOUT_MILLIS - 1)
    assertTrue(state.isSaving)
    dispatcher.scheduler.advanceUntilIdle()

    assertFalse(state.isSaving)
    assertTrue(state.saveUnconfirmed)
    assertNull(state.saveFailure)
    assertNull(state.createdEvent)
  }

  @Test
  fun unconfirmedSave_staysReportedWhileEditingUntilTheNextSubmit() = runTest {
    fillValidForm()
    repository.unconfirmedWrites = true
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    // The queued write may still create the event, whatever the organizer edits meanwhile.
    viewModel.onTitleChange("Paléo")
    assertTrue(state.saveUnconfirmed)

    viewModel.createEvent()
    assertFalse(state.saveUnconfirmed)
  }

  @Test
  fun retryAfterTimeout_overwritesTheSameEventInsteadOfDuplicatingIt() = runTest {
    fillValidForm()
    repository.unconfirmedWrites = true
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()
    val firstAttempt = repository.events.single()

    repository.unconfirmedWrites = false
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    val saved = repository.events.single()
    assertEquals(firstAttempt.id, saved.id)
    assertEquals(saved.joinCode, state.createdEvent?.joinCode)
    assertFalse(state.saveUnconfirmed)
  }

  @Test
  fun createEvent_withoutSession_reportsItAndSavesNothing() = runTest {
    var userId: String? = null
    viewModel = newViewModel { userId }
    fillValidForm()

    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    assertTrue(state.notSignedIn)
    assertNull(state.saveFailure)
    assertFalse(state.isSaving)
    assertTrue(repository.events.isEmpty())

    // The id is read on each submit, so signing in afterwards is enough to retry.
    userId = "organizer-1"
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    assertFalse(state.notSignedIn)
    assertEquals("organizer-1", repository.events.single().organizerId)
  }

  @Test
  fun createEvent_withInvalidFormAndNoSession_reportsOnlyTheForm() {
    viewModel = newViewModel { null }

    viewModel.createEvent()

    assertFalse(state.notSignedIn)
    assertTrue(state.errors.isNotEmpty())
  }

  @Test
  fun editingAfterNoSession_clearsTheError() = runTest {
    viewModel = newViewModel { null }
    fillValidForm()
    viewModel.createEvent()

    viewModel.onTitleChange("Paléo")

    assertFalse(state.notSignedIn)
  }

  @Test
  fun editingAfterAFailedSave_keepsTheFailureUntilShown() = runTest {
    fillValidForm()
    repository.failure = IllegalStateException("offline")
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()
    val failure = state.saveFailure

    viewModel.onTitleChange("Paléo")

    // Its Snackbar stays while the organizer types.
    assertSame(failure, state.saveFailure)
    assertEquals("Paléo", state.title)
  }

  @Test
  fun onErrorShown_forgetsTheFailureAndKeepsWhatWasTyped() = runTest {
    fillValidForm()
    val typed = state
    repository.failure = IllegalStateException("offline")
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    viewModel.onErrorShown()

    assertNull(state.saveFailure)
    assertEquals(typed.title, state.title)
    assertEquals(typed.description, state.description)
    assertEquals(typed.type, state.type)
    assertEquals(typed.address, state.address)
    assertEquals(typed.startDate, state.startDate)
    assertEquals(typed.startTime, state.startTime)
    assertEquals(typed.endDate, state.endDate)
    assertEquals(typed.endTime, state.endTime)
    assertFalse(state.isSaving)
  }

  @Test
  fun createEvent_failingAgainAfterRetry_reportsANewFailure() = runTest {
    fillValidForm()
    repository.failure = IllegalStateException("offline")
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()
    val first = state.saveFailure

    // Retry, as the Snackbar does once it is gone.
    viewModel.onErrorShown()
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    assertNotNull(state.saveFailure)
    assertNotSame(first, state.saveFailure)
    assertTrue(repository.events.isEmpty())
  }

  @Test
  fun createEvent_withoutAPlace_savesTheAddressAlone() = runTest {
    fillValidForm()

    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    assertTrue(state.errors.isEmpty())
    assertNull(repository.events.single().location.position)
  }

  @Test
  fun locationPicked_setsThePoint() {
    pick(ouchy)

    assertEquals(ouchy, state.position)
  }

  @Test
  fun locationPicked_onAnotherPoint_changesThePlace() {
    pick(ouchy)

    pick(lausanne)

    assertEquals(lausanne, state.position)
  }

  @Test
  fun clearLocation_removesThePointButKeepsTheAddress() = runTest {
    fillValidForm()
    pick(ouchy)

    viewModel.onClearLocation()

    assertEquals("Route de Saint-Cergue 312, Nyon ", state.address)
    assertNull(state.position)
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()
    assertNull(repository.events.single().location.position)
  }

  @Test
  fun locationPicked_afterASubmit_keepsTheErrorsUpToDate() {
    viewModel.createEvent()
    assertTrue(state.errors.isNotEmpty())

    pick(ouchy)

    // The form is revalidated as for any other change: the empty fields are still in red.
    assertEquals(ouchy, state.position)
    assertTrue(state.errors.isNotEmpty())
  }

  @Test
  fun createEvent_afterPicking_savesThePickedPosition() = runTest {
    fillValidForm()
    pick(ouchy)

    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    assertEquals(ouchy, repository.events.single().location.position)
  }

  @Test
  fun locationPicked_whileSaving_isIgnored() = runTest {
    fillValidForm()
    pick(ouchy)
    viewModel.createEvent()
    assertTrue(state.isSaving)

    // A drag still settling as the save starts, then Remove tapped before the map is disabled.
    pick(lausanne)
    viewModel.onClearLocation()
    dispatcher.scheduler.advanceUntilIdle()

    assertEquals(ouchy, state.position)
    assertEquals(ouchy, repository.events.single().location.position)
  }

  /** Picks [uri] and lets the photo be prepared. */
  private fun pickPhoto(uri: String = "content://photo/1") {
    viewModel.onCoverPhotoPicked(uri)
    dispatcher.scheduler.advanceUntilIdle()
  }

  @Test
  fun coverPhotoPicked_showsTheCompressedPhoto() {
    pickPhoto()

    assertEquals(listOf<Byte>(1), state.cover?.jpeg?.toList())
    assertFalse(state.isPreparingCover)
    assertFalse(state.coverUnreadable)
  }

  @Test
  fun coverPhotoPicked_isPreparedBeforeItShowsAndHoldsTheSubmit() {
    fillValidForm()
    compressing = CompletableDeferred()
    viewModel.onCoverPhotoPicked("content://photo/1")
    dispatcher.scheduler.advanceUntilIdle()

    assertTrue(state.isPreparingCover)
    assertNull(state.cover)
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()
    assertTrue(repository.events.isEmpty())

    compressing?.complete(Unit)
    dispatcher.scheduler.advanceUntilIdle()
    assertFalse(state.isPreparingCover)
    assertNotNull(state.cover)
  }

  /** Fails a save, then picks [uri] and leaves it being prepared until [compressing] completes. */
  private fun failASaveThenPickAPhoto(uri: String) {
    fillValidForm()
    repository.failure = IllegalStateException("offline")
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()
    repository.failure = null
    compressing = CompletableDeferred()
    viewModel.onCoverPhotoPicked(uri)
    dispatcher.scheduler.advanceUntilIdle()
  }

  /** Taps Retry on the Snackbar of the failed save, which forgets the failure first. */
  private fun retry() {
    viewModel.onErrorShown()
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()
  }

  @Test
  fun retry_whileACoverIsPrepared_savesWithItOnceReady() = runTest {
    failASaveThenPickAPhoto("content://photo/1")

    retry()
    assertTrue(repository.events.isEmpty())

    compressing?.complete(Unit)
    dispatcher.scheduler.advanceUntilIdle()
    val saved = repository.events.single()
    assertEquals(listOf<Byte>(1), covers.covers[saved.id]?.toList())
  }

  @Test
  fun retry_whileACoverIsPrepared_writesTheTeamsAsTheyAreOnceReady() = runTest {
    var teams = listOf(BAR)
    failASaveThenPickAPhoto("content://photo/1")
    viewModel.onErrorShown()
    viewModel.createEvent { teams }
    dispatcher.scheduler.advanceUntilIdle()
    // Renamed while the photo is prepared: the held submit writes the team as it now is.
    teams = listOf(BAR.copy(name = "Pub"))

    compressing?.complete(Unit)
    dispatcher.scheduler.advanceUntilIdle()

    val saved = repository.events.single()
    assertEquals(listOf("Pub"), repository.teams[saved.id]?.map { it.name })
  }

  @Test
  fun retry_whileACoverIsPrepared_thenRemoved_savesWithoutIt() = runTest {
    failASaveThenPickAPhoto("content://photo/1")
    retry()

    viewModel.onRemoveCoverPhoto()
    dispatcher.scheduler.advanceUntilIdle()

    val saved = repository.events.single()
    assertNull(covers.covers[saved.id])
  }

  @Test
  fun retry_whileAnUnreadableCoverIsPrepared_savesNothingAndSaysWhy() = runTest {
    failASaveThenPickAPhoto("content://photo/broken")
    retry()

    compressing?.complete(Unit)
    dispatcher.scheduler.advanceUntilIdle()

    assertTrue(state.coverUnreadable)
    assertTrue(repository.events.isEmpty())
  }

  @Test
  fun coverPhotoPicked_unreadable_reportsItAndKeepsTheCover() {
    pickPhoto("content://photo/1")

    pickPhoto("content://photo/broken")

    assertTrue(state.coverUnreadable)
    assertFalse(state.isPreparingCover)
    assertEquals(listOf<Byte>(1), state.cover?.jpeg?.toList())

    pickPhoto("content://photo/2")
    assertFalse(state.coverUnreadable)
  }

  @Test
  fun coverPhotoPicked_again_replacesThePhoto() {
    pickPhoto("content://photo/1")

    pickPhoto("content://photo/2")

    assertEquals(listOf<Byte>(2), state.cover?.jpeg?.toList())
  }

  @Test
  fun coverPhotoPicked_beforeTheLastIsPrepared_keepsOnlyTheLast() {
    compressing = CompletableDeferred()
    viewModel.onCoverPhotoPicked("content://photo/1")
    viewModel.onCoverPhotoPicked("content://photo/2")

    compressing?.complete(Unit)
    dispatcher.scheduler.advanceUntilIdle()

    assertEquals(1, compressed)
    assertEquals(listOf<Byte>(2), state.cover?.jpeg?.toList())
  }

  @Test
  fun removeCoverPhoto_bringsBackTheDefaultCover() {
    pickPhoto()

    viewModel.onRemoveCoverPhoto()

    assertNull(state.cover)
  }

  @Test
  fun removeCoverPhoto_whilePreparing_dropsThePhoto() {
    compressing = CompletableDeferred()
    viewModel.onCoverPhotoPicked("content://photo/1")
    // The compression has started and waits, so removing the photo cancels it midway.
    dispatcher.scheduler.runCurrent()

    viewModel.onRemoveCoverPhoto()
    compressing?.complete(Unit)
    dispatcher.scheduler.advanceUntilIdle()

    assertNull(state.cover)
    assertFalse(state.isPreparingCover)
    // A cancelled compression is not a photo that could not be read.
    assertFalse(state.coverUnreadable)
  }

  @Test
  fun createEvent_withACoverPhoto_uploadsItUnderTheEventIdAndMarksTheEvent() = runTest {
    fillValidForm()
    pickPhoto()

    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    val saved = repository.events.single()
    assertEquals(listOf<Byte>(1), covers.covers[saved.id]?.toList())
    assertTrue(saved.hasCover)
    assertEquals(saved.joinCode, state.createdEvent?.joinCode)
  }

  @Test
  fun createEvent_withoutACoverPhoto_uploadsNothing() = runTest {
    fillValidForm()

    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    assertFalse(repository.events.single().hasCover)
    assertTrue(covers.covers.isEmpty())
  }

  @Test
  fun createEvent_whenTheUploadFails_reportsItAndCreatesNoEvent() = runTest {
    fillValidForm()
    pickPhoto()
    covers.failure = EventCoverRepositoryException.PermissionDenied()

    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    assertTrue(state.coverUploadFailed)
    assertFalse(state.isSaving)
    assertTrue(repository.events.isEmpty())

    // Removing the photo is the way out: the event is then created without it.
    viewModel.onRemoveCoverPhoto()
    assertFalse(state.coverUploadFailed)
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    assertFalse(repository.events.single().hasCover)
    assertTrue(covers.covers.isEmpty())
  }

  @Test
  fun createEvent_whenTheUploadIsOffline_showsTheOfflineErrorAndRetriesTheUpload() = runTest {
    fillValidForm()
    pickPhoto()
    covers.failure = EventCoverRepositoryException.Unavailable()

    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    assertTrue(state.offline)
    assertFalse(state.coverUploadFailed)
    assertFalse(state.isSaving)
    assertTrue(repository.events.isEmpty())

    // Back online, submitting again uploads the cover, then creates the event with it.
    covers.failure = null
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    val saved = repository.events.single()
    assertTrue(saved.hasCover)
    assertEquals(listOf<Byte>(1), covers.covers[saved.id]?.toList())
  }

  @Test
  fun retryAfterAFailedSave_doesNotUploadTheSamePhotoAgain() = runTest {
    fillValidForm()
    pickPhoto()
    repository.failure = IllegalStateException("refused")
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()
    covers.covers.clear()

    repository.failure = null
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    assertTrue(covers.covers.isEmpty())
    assertTrue(repository.events.single().hasCover)
  }

  @Test
  fun retryWithAnotherPhoto_uploadsTheNewOne() = runTest {
    fillValidForm()
    pickPhoto("content://photo/1")
    repository.failure = IllegalStateException("refused")
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    pickPhoto("content://photo/2")
    repository.failure = null
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    val saved = repository.events.single()
    assertEquals(listOf<Byte>(2), covers.covers[saved.id]?.toList())
  }

  @Test
  fun coverPhotoPicked_whileSaving_isIgnored() = runTest {
    fillValidForm()
    pickPhoto("content://photo/1")
    repository.unconfirmedWrites = true
    viewModel.createEvent()
    val cover = state.cover

    viewModel.onCoverPhotoPicked("content://photo/2")
    viewModel.onRemoveCoverPhoto()

    assertSame(cover, state.cover)
    assertFalse(state.isPreparingCover)
  }

  @Test
  fun editingAfterAFailedUpload_clearsTheError() = runTest {
    fillValidForm()
    pickPhoto()
    covers.failure = EventCoverRepositoryException.PermissionDenied()
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    viewModel.onTitleChange("Paléo")

    assertFalse(state.coverUploadFailed)
  }

  @Test
  fun restore_showsTheFieldsTheOrganizerFilledIn() {
    val savedState = SavedStateHandle()
    viewModel = newViewModel(savedState) { "organizer-1" }
    fillValidForm()
    pick(ouchy)

    viewModel = restoredFrom(savedState)

    // As they were typed, down to the spaces only the save trims.
    assertEquals("  Paléo Festival ", state.title)
    assertEquals("Open-air music festival", state.description)
    assertEquals(EventType.MUSIC, state.type)
    assertEquals("Route de Saint-Cergue 312, Nyon ", state.address)
    assertEquals(ouchy, state.position)
    assertEquals(LocalDate.of(2027, 7, 21), state.startDate)
    assertEquals(LocalTime.of(14, 0), state.startTime)
    assertEquals(LocalDate.of(2027, 7, 26), state.endDate)
    assertEquals(LocalTime.of(23, 30), state.endTime)
  }

  @Test
  fun restore_keepsADayChosenWithoutItsTime() {
    val savedState = SavedStateHandle()
    viewModel = newViewModel(savedState) { "organizer-1" }
    viewModel.onStartDateChange(LocalDate.of(2027, 7, 21))
    viewModel.onEndTimeChange(LocalTime.of(23, 30))

    viewModel = restoredFrom(savedState)

    assertEquals(LocalDate.of(2027, 7, 21), state.startDate)
    assertNull(state.startTime)
    assertNull(state.endDate)
    assertEquals(LocalTime.of(23, 30), state.endTime)
  }

  @Test
  fun restore_withDatesThatDoNotReadBack_leavesThemToChooseAgain() {
    val savedState =
        SavedStateHandle(
            mapOf(
                "createEvent.startDate" to "21/07/2027",
                "createEvent.startTime" to "noon",
                "createEvent.endDate" to "2027-07-26",
                "createEvent.endTime" to "25:00",
            )
        )

    viewModel = restoredFrom(savedState)

    assertNull(state.startDate)
    assertNull(state.startTime)
    assertEquals(LocalDate.of(2027, 7, 26), state.endDate)
    assertNull(state.endTime)
  }

  @Test
  fun restore_leavesBehindWhatDidNotOutliveTheProcess() = runTest {
    val savedState = SavedStateHandle()
    viewModel = newViewModel(savedState) { "organizer-1" }
    viewModel.createEvent()
    fillValidForm()
    repository.failure = IllegalStateException("refused")
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()
    assertNotNull(state.saveFailure)

    viewModel = restoredFrom(savedState)

    // Every field at once: only the seven the organizer typed come back, the rest at its default.
    assertEquals(
        CreateEventUiState(
            title = "  Paléo Festival ",
            description = "Open-air music festival",
            type = EventType.MUSIC,
            address = "Route de Saint-Cergue 312, Nyon ",
            startDate = LocalDate.of(2027, 7, 21),
            startTime = LocalTime.of(14, 0),
            endDate = LocalDate.of(2027, 7, 26),
            endTime = LocalTime.of(23, 30),
            today = LocalDate.now(clock),
        ),
        state,
    )
  }

  @Test
  fun restore_withoutAPositionLeavesTheEventWithNone() {
    val savedState = SavedStateHandle()
    viewModel = newViewModel(savedState) { "organizer-1" }
    fillValidForm()
    pick(ouchy)
    viewModel.onClearLocation()

    assertNull(restoredFrom(savedState).uiState.value.position)
  }

  @Test
  fun restore_withATypeTheAppNoLongerHas_showsAnEmptyForm() {
    // The key the form writes its type under, holding one an update that renamed it left behind.
    val savedState = SavedStateHandle(mapOf("createEvent.type" to "BANQUET_OF_1998"))

    viewModel = restoredFrom(savedState)

    assertEquals(CreateEventUiState(today = LocalDate.now(clock)), state)
  }

  @Test
  fun retryAfterTheAppWasStopped_writesTheSameEventInsteadOfASecond() = runTest {
    val savedState = SavedStateHandle()
    viewModel = newViewModel(savedState) { "organizer-1" }
    fillValidForm()
    repository.unconfirmedWrites = true
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()
    val firstAttempt = repository.events.single()

    // Android stops the app; the organizer comes back to the form it restored and submits again.
    viewModel = restoredFrom(savedState)
    repository.unconfirmedWrites = false
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    val saved = repository.events.single()
    assertEquals(firstAttempt.id, saved.id)
    assertEquals(saved.joinCode, state.createdEvent?.joinCode)
    assertFalse(state.saveUnconfirmed)
  }

  @Test
  fun coverPhotoPicked_keepsTheRightToReadItOnceItIsPrepared() {
    compressing = CompletableDeferred()
    viewModel.onCoverPhotoPicked("content://photo/1")
    dispatcher.scheduler.advanceUntilIdle()

    // Nothing is kept for a photo that is not the cover yet.
    assertTrue(kept.isEmpty())

    compressing?.complete(Unit)
    dispatcher.scheduler.advanceUntilIdle()

    assertEquals(listOf("content://photo/1"), kept)
  }

  @Test
  fun coverPhotoPicked_again_letsGoOfThePhotoItReplaces() {
    pickPhoto("content://photo/1")

    pickPhoto("content://photo/2")

    assertEquals(listOf("content://photo/2"), kept)
  }

  @Test
  fun coverPhotoPicked_unreadable_keepsThePhotoItShows() {
    pickPhoto("content://photo/1")

    pickPhoto("content://photo/broken")

    assertTrue(state.coverUnreadable)
    assertEquals(listOf("content://photo/1"), kept)
  }

  @Test
  fun coverPhotoPicked_theSamePhotoUnreadable_stillKeepsItAsTheCoverShown() {
    pickPhoto("content://photo/1")
    // The same photo, momentarily unreadable: a cloud photo not downloaded yet, say.
    photos.remove("content://photo/1")

    pickPhoto("content://photo/1")

    assertTrue(state.coverUnreadable)
    assertEquals(listOf<Byte>(1), state.cover?.jpeg?.toList())
    // Still kept, so the cover on the form comes back if Android stops the app now.
    assertEquals(listOf("content://photo/1"), kept)
  }

  @Test
  fun removeCoverPhoto_letsGoOfThePhoto() {
    pickPhoto()

    viewModel.onRemoveCoverPhoto()

    assertTrue(kept.isEmpty())
  }

  @Test
  fun createEvent_withACover_letsGoOfThePhotoOnceItIsStored() = runTest {
    fillValidForm()
    pickPhoto()

    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    assertTrue(repository.events.single().hasCover)
    assertTrue(kept.isEmpty())
  }

  @Test
  fun createEvent_whenTheSaveIsUnconfirmed_keepsThePhotoForTheRetry() = runTest {
    fillValidForm()
    pickPhoto()
    repository.unconfirmedWrites = true

    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    assertTrue(state.saveUnconfirmed)
    assertEquals(listOf("content://photo/1"), kept)
  }

  @Test
  fun restore_showsThePhotoChosenAgain() {
    val savedState = SavedStateHandle()
    viewModel = newViewModel(savedState) { "organizer-1" }
    pickPhoto("content://photo/1")

    viewModel = restoredFrom(savedState)
    dispatcher.scheduler.advanceUntilIdle()

    assertEquals(listOf<Byte>(1), state.cover?.jpeg?.toList())
    assertFalse(state.isPreparingCover)
    assertFalse(state.coverUnreadable)
    assertEquals(listOf("content://photo/1"), kept)
  }

  @Test
  fun restore_whenThePhotoCanNoLongerBeRead_fallsBackToTheDefaultCoverWithoutAnError() = runTest {
    val savedState = SavedStateHandle()
    viewModel = newViewModel(savedState) { "organizer-1" }
    fillValidForm()
    pickPhoto("content://photo/1")

    // The phone no longer lets the app read the photo it kept.
    photos.remove("content://photo/1")
    viewModel = restoredFrom(savedState)
    dispatcher.scheduler.advanceUntilIdle()

    assertNull(state.cover)
    assertFalse(state.coverUnreadable)
    assertFalse(state.isPreparingCover)
    assertTrue(kept.isEmpty())
    // The fields are still there, and the event is created with the default cover of its type.
    assertEquals("  Paléo Festival ", state.title)
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()
    assertFalse(repository.events.single().hasCover)
    assertTrue(covers.covers.isEmpty())
  }

  @Test
  fun restore_afterAnUnconfirmedSave_storesOneCoverUnderTheSameEvent() = runTest {
    val savedState = SavedStateHandle()
    viewModel = newViewModel(savedState) { "organizer-1" }
    fillValidForm()
    pickPhoto()
    repository.unconfirmedWrites = true
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()
    val firstAttempt = repository.events.single().id

    viewModel = restoredFrom(savedState)
    dispatcher.scheduler.advanceUntilIdle()
    repository.unconfirmedWrites = false
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    // One event and one cover, under the id the form reserved before the app was stopped: no
    // second event, and no photo left behind under an id nothing points to.
    assertEquals(firstAttempt, repository.events.single().id)
    assertEquals(setOf(firstAttempt), covers.covers.keys)
    assertTrue(repository.events.single().hasCover)
  }

  /**
   * Restores the form and holds the photo it reads back, as Android does when it stops the app
   * while the picker is open: the picker's answer only reaches the form once it is rebuilt.
   */
  private fun restoreHoldingThePhoto(savedState: SavedStateHandle) {
    compressing = CompletableDeferred()
    viewModel = restoredFrom(savedState)
    dispatcher.scheduler.advanceUntilIdle()
  }

  @Test
  fun restore_whileThePhotoIsBeingRead_holdsTheSubmit() = runTest {
    val savedState = SavedStateHandle()
    viewModel = newViewModel(savedState) { "organizer-1" }
    fillValidForm()
    pickPhoto("content://photo/1")
    restoreHoldingThePhoto(savedState)

    assertTrue(state.isPreparingCover)
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()

    // The event is not created without the cover the organizer chose before the app was stopped.
    assertTrue(repository.events.isEmpty())

    compressing?.complete(Unit)
    dispatcher.scheduler.advanceUntilIdle()
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()
    assertTrue(repository.events.single().hasCover)
  }

  @Test
  fun coverPhotoPicked_whileTheRestoredPhotoIsBeingRead_replacesIt() = runTest {
    val savedState = SavedStateHandle()
    viewModel = newViewModel(savedState) { "organizer-1" }
    fillValidForm()
    pickPhoto("content://photo/1")
    restoreHoldingThePhoto(savedState)

    // The photo picked while the app was stopped, which reaches the form once it is rebuilt.
    viewModel.onCoverPhotoPicked("content://photo/2")
    compressing?.complete(Unit)
    dispatcher.scheduler.advanceUntilIdle()

    assertEquals(listOf<Byte>(2), state.cover?.jpeg?.toList())
    assertEquals(listOf("content://photo/2"), kept)
    viewModel.createEvent()
    dispatcher.scheduler.advanceUntilIdle()
    assertEquals(listOf<Byte>(2), covers.covers[repository.events.single().id]?.toList())
  }

  @Test
  fun coverPhotoPicked_whileTheRestoredPhotoIsBeingRead_unreadable_keepsTheRestoredOne() = runTest {
    val savedState = SavedStateHandle()
    viewModel = newViewModel(savedState) { "organizer-1" }
    fillValidForm()
    pickPhoto("content://photo/1")
    restoreHoldingThePhoto(savedState)

    viewModel.onCoverPhotoPicked("content://photo/broken")
    compressing?.complete(Unit)
    dispatcher.scheduler.advanceUntilIdle()

    // A failed replacement leaves the cover as it was, here the one the app was stopped with: it
    // is still kept, so stopping the app again brings it back rather than losing it.
    assertTrue(state.coverUnreadable)
    assertNull(state.cover)
    assertEquals(listOf("content://photo/1"), kept)
    restoreHoldingThePhoto(savedState)
    compressing?.complete(Unit)
    dispatcher.scheduler.advanceUntilIdle()
    assertEquals(listOf<Byte>(1), state.cover?.jpeg?.toList())
  }

  @Test
  fun removeCoverPhoto_whileTheRestoredPhotoIsBeingRead_letsGoOfIt() = runTest {
    val savedState = SavedStateHandle()
    viewModel = newViewModel(savedState) { "organizer-1" }
    pickPhoto("content://photo/1")
    restoreHoldingThePhoto(savedState)

    viewModel.onRemoveCoverPhoto()
    compressing?.complete(Unit)
    dispatcher.scheduler.advanceUntilIdle()

    assertNull(state.cover)
    assertFalse(state.isPreparingCover)
    assertTrue(kept.isEmpty())
  }
}

/** A team set up in the creation, written with the event. */
private val BAR =
    Team(
        id = "team-bar",
        eventId = "",
        name = "Bar",
        description = "Serves the drinks",
        icon = "bar",
        createdAt = Instant.parse("2027-06-01T09:00:00Z"),
    )
