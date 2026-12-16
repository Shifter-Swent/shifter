// Co-authored-by: Codex <codex@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.event

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewmodel.CreationExtras
import com.swent.shifter.model.event.CoverPhotoCompressor
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.event.FakeEventCoverRepository
import com.swent.shifter.model.event.FakeEventRepository
import com.swent.shifter.utils.MainDispatcherRule
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CreateEventFlowViewModelTest {

  @get:Rule val mainDispatcherRule = MainDispatcherRule(StandardTestDispatcher())

  /** 1 June 2027, 12:00 in Zurich. */
  private val clock = Clock.fixed(Instant.parse("2027-06-01T10:00:00Z"), ZoneId.of("Europe/Zurich"))

  private val repository = FakeEventRepository()
  private val savedState = SavedStateHandle()
  private val coverPhotos =
      object : CoverPhotoCompressor {
        override suspend fun compress(photoUri: String) = byteArrayOf(1)

        override fun keep(photoUri: String) = Unit

        override fun release(photoUri: String) = Unit
      }
  private val form =
      CreateEventViewModel(
          repository,
          FakeEventCoverRepository(),
          coverPhotos,
          { "organizer-1" },
          clock,
          savedState,
      )
  private val flow = CreateEventFlowViewModel(form, savedState)

  private val step
    get() = flow.step.value

  private val errors
    get() = form.uiState.value.errors

  private fun fillDetails() {
    form.onTitleChange("Paléo Festival")
    form.onTypeChange(EventType.MUSIC)
    form.onDescriptionChange("Open-air music festival")
  }

  private fun fillDates() {
    form.onStartDateChange(LocalDate.of(2027, 7, 21))
    form.onStartTimeChange(LocalTime.of(14, 0))
    form.onEndDateChange(LocalDate.of(2027, 7, 26))
    form.onEndTimeChange(LocalTime.of(23, 30))
  }

  /** Fills every step and goes to Review. */
  private fun reachReview() {
    fillDetails()
    flow.next()
    form.onAddressChange("Nyon")
    flow.next()
    fillDates()
    flow.next()
  }

  @Test
  fun start_isOnTheDetailsWithNoError() {
    assertEquals(CreateEventStep.DETAILS, step)
    assertTrue(errors.isEmpty())
  }

  @Test
  fun next_withEmptyDetails_staysAndShowsOnlyTheirErrors() {
    flow.next()

    assertEquals(CreateEventStep.DETAILS, step)
    assertEquals(
        setOf(
            EventFormError.TITLE_EMPTY,
            EventFormError.TYPE_MISSING,
            EventFormError.DESCRIPTION_EMPTY,
        ),
        errors,
    )
  }

  @Test
  fun next_withValidDetails_goesToTheLocation() {
    fillDetails()

    flow.next()

    assertEquals(CreateEventStep.LOCATION, step)
    assertTrue(errors.isEmpty())
  }

  @Test
  fun next_withoutAddress_staysOnTheLocationWithItsError() {
    fillDetails()
    flow.next()

    flow.next()

    assertEquals(CreateEventStep.LOCATION, step)
    assertEquals(setOf(EventFormError.ADDRESS_EMPTY), errors)
  }

  @Test
  fun next_withInvalidDates_staysOnTheDatesWithTheirErrors() {
    fillDetails()
    flow.next()
    form.onAddressChange("Nyon")
    flow.next()
    form.onStartDateChange(LocalDate.of(2027, 6, 1))
    form.onStartTimeChange(LocalTime.of(12, 0))
    form.onEndDateChange(LocalDate.of(2027, 6, 1))
    form.onEndTimeChange(LocalTime.of(11, 0))

    flow.next()

    assertEquals(CreateEventStep.DATES, step)
    assertEquals(
        setOf(EventFormError.START_IN_PAST, EventFormError.END_NOT_AFTER_START),
        errors,
    )
  }

  @Test
  fun next_withValidDates_goesToTheReviewWithoutWriting() {
    reachReview()

    assertEquals(CreateEventStep.REVIEW, step)
    assertTrue(repository.events.isEmpty())
  }

  @Test
  fun checkedField_errorFollowsEveryEdit() {
    flow.next()

    form.onTitleChange("Paléo Festival")

    assertFalse(EventFormError.TITLE_EMPTY in errors)
    assertTrue(EventFormError.TYPE_MISSING in errors)
  }

  @Test
  fun back_returnsToThePreviousStepKeepingTheFields() {
    fillDetails()
    flow.next()
    form.onAddressChange("Nyon")

    flow.back()

    assertEquals(CreateEventStep.DETAILS, step)
    assertEquals("Paléo Festival", form.uiState.value.title)
    assertEquals("Nyon", form.uiState.value.address)
  }

  @Test
  fun back_onTheFirstStep_staysThere() {
    flow.back()

    assertEquals(CreateEventStep.DETAILS, step)
  }

  @Test
  fun edit_fromTheReview_opensTheStepItNames() {
    reachReview()

    flow.edit(CreateEventStep.LOCATION)

    assertEquals(CreateEventStep.LOCATION, step)
  }

  @Test
  fun edit_fromAnotherStep_isIgnored() {
    fillDetails()
    flow.next()

    flow.edit(CreateEventStep.DATES)

    assertEquals(CreateEventStep.LOCATION, step)
  }

  @Test
  fun create_onTheReview_writesTheEventOnce() = runTest {
    reachReview()

    flow.next()
    advanceUntilIdle()

    val created = repository.events.single()
    assertEquals(created.joinCode, form.uiState.value.createdEvent?.joinCode)
    assertEquals("Paléo Festival", created.title)
    assertEquals("Nyon", created.location.address)
  }

  @Test
  fun create_whileSaving_ignoresTheSteps() = runTest {
    reachReview()
    flow.next()

    flow.back()
    flow.edit(CreateEventStep.DETAILS)
    flow.next()

    assertEquals(CreateEventStep.REVIEW, step)
    advanceUntilIdle()
    assertEquals(1, repository.events.size)
  }

  @Test
  fun retry_afterAFailedSave_createsTheEventFromAnotherStep() = runTest {
    repository.failure = IllegalStateException("server down")
    reachReview()
    flow.next()
    advanceUntilIdle()
    assertNotNull(form.uiState.value.saveFailure)
    flow.edit(CreateEventStep.DETAILS)
    form.onTitleChange("Paléo")

    repository.failure = null
    flow.retry()
    advanceUntilIdle()

    assertEquals(CreateEventStep.DETAILS, step)
    assertEquals(listOf("Paléo"), repository.events.map { it.title })
  }

  @Test
  fun retry_whileSaving_isIgnored() = runTest {
    reachReview()
    flow.next()

    flow.retry()
    advanceUntilIdle()

    assertEquals(1, repository.events.size)
  }

  @Test
  fun create_withAFieldInvalidSinceItsStep_opensThatStepWithItsError() {
    reachReview()
    // A field emptied behind the flow's back, as a stale value restored would be.
    form.onTitleChange(" ")

    flow.next()

    assertEquals(CreateEventStep.DETAILS, step)
    assertEquals(setOf(EventFormError.TITLE_EMPTY), errors)
    assertTrue(repository.events.isEmpty())
  }

  @Test
  fun create_withAnEndBeforeTheStart_opensTheDates() {
    reachReview()
    form.onEndDateChange(LocalDate.of(2027, 7, 20))

    flow.next()

    assertEquals(CreateEventStep.DATES, step)
    assertEquals(setOf(EventFormError.END_NOT_AFTER_START), errors)
  }

  @Test
  fun step_isRestoredFromTheSavedState() {
    reachReview()

    val restored = CreateEventFlowViewModel(form, savedState)

    assertEquals(CreateEventStep.REVIEW, restored.step.value)
  }

  @Test
  fun step_unknownInTheSavedState_isTheFirst() {
    val restored =
        CreateEventFlowViewModel(form, SavedStateHandle(mapOf("createEvent.step" to "X")))

    assertEquals(CreateEventStep.DETAILS, restored.step.value)
  }

  @Test
  fun factory_buildsTheFlowOverTheForm() {
    val built =
        CreateEventFlowViewModel.factory(form, savedState)
            .create(CreateEventFlowViewModel::class.java, CreationExtras.Empty)

    assertEquals(CreateEventStep.DETAILS, built.step.value)
  }
}
