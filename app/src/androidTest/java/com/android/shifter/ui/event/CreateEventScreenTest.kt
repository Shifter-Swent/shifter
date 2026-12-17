// Co-authored-by: OpenAI Codex (GPT-6) <codex@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Fable 5.1 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
package com.swent.shifter.ui.event

import android.content.res.Configuration
import android.graphics.Bitmap
import android.icu.text.DateFormat
import android.icu.text.DisplayContext
import android.icu.util.TimeZone
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasImeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.input.ImeAction
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.swent.shifter.R
import com.swent.shifter.model.Saved
import com.swent.shifter.model.event.CoverPhotoCompressor
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventCoverRepository
import com.swent.shifter.model.event.EventCoverRepositoryException
import com.swent.shifter.model.event.EventRepository
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.model.shift.Shift
import com.swent.shifter.model.shift.ShiftRepository
import com.swent.shifter.model.shift.ShiftSlot
import com.swent.shifter.model.shift.slotOf
import com.swent.shifter.model.team.Team
import com.swent.shifter.ui.components.FormErrorTestTags
import com.swent.shifter.ui.components.JoinCodeCardTestTags
import com.swent.shifter.ui.components.PhotoPicker
import com.swent.shifter.ui.components.StepFlowSheetTestTags
import com.swent.shifter.ui.map.CenterPinPickerTestTags
import com.swent.shifter.ui.team.TeamIcon
import com.swent.shifter.ui.theme.ShifterTheme
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The fields of the event creation in the steps that hold them (#1155), on a device: the cover, the
 * keyboard, the date pickers and the real map. The flow's own moves are tested under Robolectric,
 * in `CreateEventFlowScreenTest`.
 */
@RunWith(AndroidJUnit4::class)
class CreateEventScreenTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val clock = Clock.fixed(Instant.parse("2027-06-01T10:00:00Z"), ZoneId.of("UTC"))

  /** Records created events; [gate] lets a test hold the save in progress. */
  private class RecordingRepository : EventRepository {
    val created = mutableListOf<Event>()
    var gate: CompletableDeferred<Unit>? = null
    var failure: Exception? = null

    override suspend fun createEvent(event: Event, teams: List<Team>): Event {
      gate?.await()
      failure?.let { throw it }
      return event.copy(id = "event-1", joinCode = "ABC234").also { created += it }
    }

    override suspend fun getEvent(eventId: String): Event? = null

    override suspend fun getEventByJoinCode(joinCode: String): Event? = null

    override suspend fun getEventsByOrganizer(organizerId: String): List<Event> = emptyList()

    override suspend fun deleteEvent(eventId: String) = throw UnsupportedOperationException()

    override suspend fun getDeletedEvents(userId: String) = throw UnsupportedOperationException()

    override suspend fun removeDeletedEvent(userId: String, eventId: String) =
        throw UnsupportedOperationException()

    override suspend fun removeAllDeletedEvents(userId: String) =
        throw UnsupportedOperationException()
  }

  /** Stores the covers uploaded, or fails every upload with [failure]. */
  private class RecordingCovers : EventCoverRepository {
    val uploaded = mutableListOf<String>()
    var failure: Exception? = null

    override suspend fun upload(eventId: String, image: ByteArray) {
      failure?.let { throw it }
      uploaded += eventId
    }

    override suspend fun getCover(eventId: String): ByteArray? = null

    override suspend fun delete(eventId: String) = Unit

    override suspend fun deleteOrphans(organizerId: String) = Unit
  }

  /** A real JPEG, so the form can draw it: a small photo of [color]. */
  private fun jpegOf(color: Int): ByteArray {
    val bitmap = Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
    return ByteArrayOutputStream().use {
      bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)
      it.toByteArray()
    }
  }

  /** The photo the fake picker returns next; null leaves it without a photo. */
  private var nextPhoto: String? = "content://photo/blue"

  /** How many times the picker was opened. */
  private var pickerOpenings = 0

  /** When set, compressing a photo waits for it, to hold the photo while it is prepared. */
  private var compressing: CompletableDeferred<Unit>? = null

  /** Compresses the two photos the fake picker knows; any other cannot be read. */
  private val coverPhotos =
      object : CoverPhotoCompressor {
        override suspend fun compress(photoUri: String): ByteArray {
          compressing?.await()
          return when (photoUri) {
            "content://photo/blue" -> jpegOf(android.graphics.Color.BLUE)
            "content://photo/red" -> jpegOf(android.graphics.Color.RED)
            else -> throw IOException("unreadable $photoUri")
          }
        }

        // The screen's tests never stop the app, so what is kept does not matter to them.
        override fun keep(photoUri: String) = Unit

        override fun release(photoUri: String) = Unit
      }

  /** The form of the screen shown, which a test fills directly to reach a later step. */
  private lateinit var form: CreateEventViewModel

  /** The steps of the screen shown, over [form]. */
  private lateinit var flow: CreateEventFlowViewModel

  /** Builds [form] and [flow] over [repository] and [covers], as the destination does. */
  private fun newViewModels(
      repository: EventRepository,
      covers: EventCoverRepository = RecordingCovers(),
  ) {
    val savedState = SavedStateHandle()
    form =
        CreateEventViewModel(repository, covers, coverPhotos, { "organizer-1" }, clock, savedState)
    flow = CreateEventFlowViewModel(form, RecordingShifts(), savedState, clock = clock)
  }

  /** The screen over [form] and [flow], with a fake photo picker. */
  @Composable
  private fun Screen(onClose: () -> Unit = {}) {
    CreateEventFlowScreen(
        flow,
        form,
        onClose = onClose,
        photoPicker = { onPicked ->
          PhotoPicker {
            pickerOpenings++
            nextPhoto?.let(onPicked)
          }
        },
    )
  }

  private fun setScreen(
      repository: EventRepository,
      onClose: () -> Unit = {},
      locale: Locale? = null,
      covers: EventCoverRepository = RecordingCovers(),
  ): CreateEventViewModel {
    newViewModels(repository, covers)
    composeTestRule.setContent { InLocale(locale) { ShifterTheme { Screen(onClose) } } }
    return form
  }

  private fun next() {
    node(CreateEventFlowTestTags.NEXT_BUTTON).performClick()
    composeTestRule.waitForIdle()
  }

  /**
   * Opens [step] by filling the steps before it through [form] and going on with Next. The dates
   * are filled only to reach Review, so the date step opens with its fields empty.
   */
  private fun openStep(step: CreateEventStep) {
    form.onTitleChange("Paléo Festival")
    form.onDescriptionChange("Open-air festival")
    form.onTypeChange(EventType.MUSIC)
    form.onAddressChange("Nyon")
    if (step == CreateEventStep.REVIEW) {
      form.onStartDateChange(JULY_21)
      form.onStartTimeChange(LocalTime.of(14, 0))
      form.onEndDateChange(LocalDate.of(2027, 7, 26))
      form.onEndTimeChange(LocalTime.of(23, 30))
      fillTeam()
      flow.toggleSlot(slotOf(JULY_21, 16, clock.zone))
    }
    repeat(step.ordinal) { next() }
  }

  /** The day the date tests start from, so the picker opens on July 2027. */
  private val JULY_21: LocalDate = LocalDate.of(2027, 7, 21)

  /** Fills the team form of Teams, open until a team is kept, which its Next then keeps. */
  private fun fillTeam() {
    flow.onTeamNameChange("Logistics")
    flow.onTeamIconChange(TeamIcon.TRUCK.id)
    flow.onTeamDescriptionChange("Set up the site")
  }

  /** The day picked in place of the 21st, in the month the pickers open on. */
  private val JULY_22: LocalDate = LocalDate.of(2027, 7, 22)
  private val JULY_26: LocalDate = LocalDate.of(2027, 7, 26)
  private val JULY_28: LocalDate = LocalDate.of(2027, 7, 28)

  private fun node(tag: String) = composeTestRule.onNodeWithTag(tag)

  private fun string(id: Int): String =
      InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

  private fun cancelLabel(): String = string(R.string.dialog_cancel)

  /** The pill and the title of the cover, which sit in its unmerged tree. */
  private fun coverNode(tag: String) = composeTestRule.onNodeWithTag(tag, useUnmergedTree = true)

  /**
   * The clickable cell of [day] in the open date picker. Material3 exposes each cell as its date
   * written in the language of [locale], and nothing else (the number shown is cleared from the
   * semantics), so the label is built here as the picker builds it: through ICU, for its
   * [DatePickerDefaults.YearMonthWeekdayDaySkeleton], at UTC midnight. Today's cell prefixes it
   * with "Today", hence the substring match.
   */
  @OptIn(ExperimentalMaterial3Api::class)
  private fun dayCell(day: LocalDate, locale: Locale = Locale.getDefault()): SemanticsMatcher {
    val format =
        DateFormat.getInstanceForSkeleton(DatePickerDefaults.YearMonthWeekdayDaySkeleton, locale)
            .apply {
              setContext(DisplayContext.CAPITALIZATION_FOR_STANDALONE)
              timeZone = TimeZone.GMT_ZONE
            }
    val label = format.format(Date(day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()))
    return hasText(label, substring = true) and hasClickAction()
  }

  /** Error texts are merged into their text field, so they are only found in the unmerged tree. */
  private fun errorNode(field: EventFormField) =
      composeTestRule.onNodeWithTag(CreateEventScreenTestTags.error(field), useUnmergedTree = true)

  /** Fills every step as the organizer does, then opens Review, where Create is. */
  private fun fillValidForm() {
    node(CreateEventScreenTestTags.TITLE_FIELD).performScrollTo().performTextInput("Paléo Festival")
    node(CreateEventScreenTestTags.DESCRIPTION_FIELD)
        .performScrollTo()
        .performTextInput("Open-air festival")
    node(CreateEventScreenTestTags.typeChip(EventType.MUSIC)).performScrollTo().performClick()
    next()
    node(CreateEventScreenTestTags.ADDRESS_FIELD).performScrollTo().performTextInput("Nyon")
    next()
    composeTestRule.pickEventStart(LocalDateTime.of(2027, 7, 21, 14, 0))
    composeTestRule.pickEventEnd(LocalDateTime.of(2027, 7, 26, 23, 30))
    next()
    composeTestRule.runOnIdle { fillTeam() }
    next()
    composeTestRule.tapShiftSelectionSlot(JULY_21, 16)
    next()
  }

  @Test
  fun opening_displaysTheDetailsFields() {
    setScreen(RecordingRepository())

    node(CreateEventScreenTestTags.TITLE_FIELD).performScrollTo().assertIsDisplayed()
    node(CreateEventScreenTestTags.DESCRIPTION_FIELD).performScrollTo().assertIsDisplayed()
    node(CreateEventFlowTestTags.NEXT_BUTTON).assertIsDisplayed()
    EventType.entries.forEach {
      node(CreateEventScreenTestTags.typeChip(it)).performScrollTo().assertIsDisplayed()
    }
  }

  @Test
  fun nextOnEmptyDetails_showsTheirErrorsAndCreatesNothing() {
    val repository = RecordingRepository()
    setScreen(repository)

    next()

    val title = CreateEventScreenTestTags.TITLE_FIELD
    node(title)
        .assertIsDisplayed()
        .assertIsFocused()
        .assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.Error,
                string(R.string.create_event_error_title_empty),
            )
        )
    composeTestRule
        .onNodeWithTag(FormErrorTestTags.icon(title), useUnmergedTree = true)
        .assertIsDisplayed()

    listOf(EventFormField.TITLE, EventFormField.TYPE, EventFormField.DESCRIPTION).forEach {
      errorNode(it).performScrollTo().assertIsDisplayed()
    }
    node(CreateEventScreenTestTags.ADDRESS_FIELD).assertDoesNotExist()
    assertTrue(repository.created.isEmpty())
  }

  @Test
  fun next_withoutStartDay_focusesTheDatePicker() {
    setScreen(RecordingRepository())
    openStep(CreateEventStep.DATES)
    next()
    node(CreateEventScreenTestTags.START_DATE_FIELD).assertIsDisplayed().assertIsFocused()
  }

  @Test
  fun next_withoutType_focusesTheFirstOptionBeforeDescription() {
    setScreen(RecordingRepository())
    composeTestRule.runOnIdle { form.onTitleChange("Paléo Festival") }
    next()
    node(CreateEventScreenTestTags.typeChip(EventType.entries.first()))
        .assertIsDisplayed()
        .assertIsFocused()
  }

  @Test
  fun next_withMissingStartTime_focusesTheTimePicker() {
    setScreen(RecordingRepository())
    openStep(CreateEventStep.DATES)
    composeTestRule.runOnIdle { form.onStartDateChange(JULY_21) }

    next()

    node(CreateEventScreenTestTags.START_TIME_FIELD).assertIsDisplayed().assertIsFocused()
    errorNode(EventFormField.START).assertIsDisplayed()
  }

  @Test
  fun create_withInvalidDetails_returnsToTheStepAndFocusesTheTitle() {
    setScreen(RecordingRepository())
    openStep(CreateEventStep.REVIEW)
    composeTestRule.runOnIdle { form.onTitleChange("") }

    node(CreateEventScreenTestTags.SUBMIT_BUTTON).performClick()

    node(CreateEventScreenTestTags.TITLE_FIELD).assertIsDisplayed().assertIsFocused()
    errorNode(EventFormField.TITLE).assertIsDisplayed()
  }

  @Test
  fun eachStep_displaysItsFields() {
    setScreen(RecordingRepository())

    openStep(CreateEventStep.LOCATION)
    node(CreateEventScreenTestTags.ADDRESS_FIELD).assertIsDisplayed()
    node(CreateEventScreenTestTags.LOCATION_MAP).performScrollTo().assertIsDisplayed()
    next()
    DATE_FIELDS.forEach { node(it).performScrollTo().assertIsDisplayed() }
  }

  @Test
  fun nextOnTheTitle_focusesTheDescription() {
    setScreen(RecordingRepository())

    node(CreateEventScreenTestTags.TITLE_FIELD).performScrollTo().performClick().performImeAction()

    node(CreateEventScreenTestTags.DESCRIPTION_FIELD).assertIsFocused()
  }

  @Test
  fun nextOnTheDescription_opensTheLocation() {
    setScreen(RecordingRepository())
    form.onTitleChange("Paléo Festival")
    form.onTypeChange(EventType.MUSIC)

    node(CreateEventScreenTestTags.DESCRIPTION_FIELD)
        .performScrollTo()
        .assert(hasImeAction(ImeAction.Next))
        .performTextInput("Open-air festival")
    node(CreateEventScreenTestTags.DESCRIPTION_FIELD).performImeAction()
    composeTestRule.waitForIdle()

    node(CreateEventScreenTestTags.ADDRESS_FIELD).assertIsDisplayed()
  }

  @Test
  fun theAddress_showsDoneOnTheKeyboard() {
    setScreen(RecordingRepository())
    openStep(CreateEventStep.LOCATION)

    node(CreateEventScreenTestTags.ADDRESS_FIELD)
        .performScrollTo()
        .assert(hasImeAction(ImeAction.Done))
  }

  @Test
  fun selectingAType_marksItsChipSelected() {
    setScreen(RecordingRepository())

    node(CreateEventScreenTestTags.typeChip(EventType.SPORT)).performScrollTo().performClick()

    node(CreateEventScreenTestTags.typeChip(EventType.SPORT)).assertIsSelected()
  }

  @Test
  fun opening_showsTheCoverOfOtherWithAPlaceholderTitle() {
    setScreen(RecordingRepository())

    composeTestRule
        .onNodeWithText(string(R.string.create_event_cover_label).uppercase())
        .assertIsDisplayed()
    composeTestRule.onNodeWithText(string(R.string.create_event_cover_optional)).assertIsDisplayed()
    node(CreateEventScreenTestTags.COVER).assertIsDisplayed()
    coverNode(CreateEventScreenTestTags.COVER_TYPE)
        .assertTextEquals(string(R.string.event_type_other))
    coverNode(CreateEventScreenTestTags.COVER_TITLE)
        .assertTextEquals(string(R.string.create_event_cover_placeholder))
    node(CreateEventScreenTestTags.CHOOSE_PHOTO_BUTTON).assertIsDisplayed().assertIsEnabled()
    node(CreateEventScreenTestTags.COVER_PHOTO).assertDoesNotExist()
  }

  @Test
  fun typingTheTitleAndPickingAType_updatesTheCover() {
    setScreen(RecordingRepository())

    node(CreateEventScreenTestTags.TITLE_FIELD).performScrollTo().performTextInput("Paléo Festival")
    node(CreateEventScreenTestTags.typeChip(EventType.SPORT)).performScrollTo().performClick()

    coverNode(CreateEventScreenTestTags.COVER_TYPE)
        .assertTextEquals(string(R.string.event_type_sport))
    coverNode(CreateEventScreenTestTags.COVER_TITLE).assertTextEquals("Paléo Festival")

    node(CreateEventScreenTestTags.typeChip(EventType.FOOD)).performScrollTo().performClick()

    coverNode(CreateEventScreenTestTags.COVER_TYPE)
        .assertTextEquals(string(R.string.event_type_food))
  }

  @Test
  fun blankTitle_showsThePlaceholderOnTheCover() {
    setScreen(RecordingRepository())

    node(CreateEventScreenTestTags.TITLE_FIELD).performScrollTo().performTextInput("   ")

    coverNode(CreateEventScreenTestTags.COVER_TITLE)
        .assertTextEquals(string(R.string.create_event_cover_placeholder))
  }

  @Test
  fun choosingAPhoto_showsItWithChangeAndRemoveInsteadOfChoose() {
    setScreen(RecordingRepository())

    node(CreateEventScreenTestTags.CHOOSE_PHOTO_BUTTON).performScrollTo().performClick()

    assertEquals(1, pickerOpenings)
    node(CreateEventScreenTestTags.COVER_PHOTO).assertIsDisplayed()
    node(CreateEventScreenTestTags.CHANGE_PHOTO_BUTTON).assertIsDisplayed().assertIsEnabled()
    node(CreateEventScreenTestTags.REMOVE_PHOTO_BUTTON)
        .assert(hasContentDescription(string(R.string.create_event_cover_remove_photo)))
    node(CreateEventScreenTestTags.CHOOSE_PHOTO_BUTTON).assertDoesNotExist()
    coverNode(CreateEventScreenTestTags.COVER_TITLE).assertDoesNotExist()
  }

  @Test
  fun whileAPhotoIsPrepared_showsTheSpinnerAndHoldsTheSubmit() {
    compressing = CompletableDeferred()
    setScreen(RecordingRepository())

    node(CreateEventScreenTestTags.CHOOSE_PHOTO_BUTTON).performScrollTo().performClick()

    node(CreateEventScreenTestTags.COVER_PREPARING).assertIsDisplayed()
    node(CreateEventScreenTestTags.CHOOSE_PHOTO_BUTTON).assertIsNotEnabled()
    openStep(CreateEventStep.REVIEW)
    node(CreateEventScreenTestTags.SUBMIT_BUTTON).assertIsNotEnabled()

    compressing?.complete(Unit)
    composeTestRule.waitForIdle()

    node(CreateEventScreenTestTags.SUBMIT_BUTTON).assertIsEnabled()
    node(CreateEventFlowTestTags.reviewEdit(CreateEventStep.DETAILS)).performClick()
    node(CreateEventScreenTestTags.COVER_PREPARING).assertDoesNotExist()
    node(CreateEventScreenTestTags.COVER_PHOTO).performScrollTo().assertIsDisplayed()
  }

  @Test
  fun changingThePhoto_opensThePickerAgainAndShowsTheNewPhoto() {
    setScreen(RecordingRepository())
    node(CreateEventScreenTestTags.CHOOSE_PHOTO_BUTTON).performScrollTo().performClick()
    val first = photoCentre()
    assertTrue("The first photo is blue, not $first", first.blue > 0.8f && first.red < 0.2f)

    nextPhoto = "content://photo/red"
    node(CreateEventScreenTestTags.CHANGE_PHOTO_BUTTON).performClick()
    composeTestRule.waitForIdle()

    assertEquals(2, pickerOpenings)
    val second = photoCentre()
    assertTrue("The new photo is red, not $second", second.red > 0.8f && second.blue < 0.2f)
  }

  /**
   * The colour drawn at the centre of the cover photo. The capture forces a redraw and waits 2 s
   * for it, then 1 s for PixelCopy, which the CI's software-rendered emulator sometimes misses: it
   * is tried again then, and fails with the last timeout if no attempt gets a frame (#1184).
   */
  private fun photoCentre(): Color {
    var lastTimeout: Throwable? = null
    repeat(CAPTURE_ATTEMPTS) {
      try {
        val pixels = node(CreateEventScreenTestTags.COVER_PHOTO).captureToImage().toPixelMap()
        return pixels[pixels.width / 2, pixels.height / 2]
      } catch (e: ComposeTimeoutException) {
        lastTimeout = e
      } catch (e: AssertionError) {
        // Only the wait for PixelCopy is tried again: any other assertion fails at once.
        if (e.message != PIXEL_COPY_TIMEOUT) throw e
        lastTimeout = e
      }
      composeTestRule.waitForIdle()
    }
    // Set by every failed attempt, and there is at least one.
    throw checkNotNull(lastTimeout)
  }

  @Test
  fun leavingThePickerWithoutAPhoto_keepsTheDefaultCover() {
    nextPhoto = null
    setScreen(RecordingRepository())

    node(CreateEventScreenTestTags.CHOOSE_PHOTO_BUTTON).performScrollTo().performClick()

    node(CreateEventScreenTestTags.COVER_PHOTO).assertDoesNotExist()
    node(CreateEventScreenTestTags.CHOOSE_PHOTO_BUTTON).assertIsDisplayed()
  }

  @Test
  fun removingThePhoto_bringsBackTheDefaultCover() {
    setScreen(RecordingRepository())
    node(CreateEventScreenTestTags.CHOOSE_PHOTO_BUTTON).performScrollTo().performClick()

    node(CreateEventScreenTestTags.REMOVE_PHOTO_BUTTON).performClick()

    node(CreateEventScreenTestTags.COVER_PHOTO).assertDoesNotExist()
    coverNode(CreateEventScreenTestTags.COVER_TITLE)
        .assertTextEquals(string(R.string.create_event_cover_placeholder))
    node(CreateEventScreenTestTags.CHOOSE_PHOTO_BUTTON).assertIsDisplayed()
  }

  @Test
  fun choosingAnUnreadablePhoto_showsTheErrorAndKeepsTheDefaultCover() {
    nextPhoto = "content://photo/broken"
    setScreen(RecordingRepository())

    node(CreateEventScreenTestTags.CHOOSE_PHOTO_BUTTON).performScrollTo().performClick()

    node(CreateEventScreenTestTags.COVER_UNREADABLE_ERROR)
        .assertIsDisplayed()
        .assertTextEquals(string(R.string.create_event_error_cover_unreadable))
    node(CreateEventScreenTestTags.COVER_PHOTO).assertDoesNotExist()
  }

  @Test
  fun submittingWithAPhoto_uploadsItAndCreatesTheEventWithIt() {
    val repository = RecordingRepository()
    val covers = RecordingCovers()
    setScreen(repository, covers = covers)
    node(CreateEventScreenTestTags.CHOOSE_PHOTO_BUTTON).performScrollTo().performClick()
    fillValidForm()

    node(CreateEventScreenTestTags.SUBMIT_BUTTON).performClick()
    composeTestRule.waitForIdle()

    assertEquals(1, covers.uploaded.size)
    assertTrue(repository.created.single().hasCover)
  }

  @Test
  fun aFailedUpload_showsTheErrorThenRemovingThePhotoCreatesTheEvent() {
    val repository = RecordingRepository()
    val covers =
        RecordingCovers().apply { failure = EventCoverRepositoryException.PermissionDenied() }
    setScreen(repository, covers = covers)
    node(CreateEventScreenTestTags.CHOOSE_PHOTO_BUTTON).performScrollTo().performClick()
    fillValidForm()

    node(CreateEventScreenTestTags.SUBMIT_BUTTON).performClick()

    node(CreateEventScreenTestTags.COVER_UPLOAD_ERROR)
        .assertIsDisplayed()
        .assertTextEquals(string(R.string.create_event_error_cover_upload))
    assertTrue(repository.created.isEmpty())

    node(CreateEventFlowTestTags.reviewEdit(CreateEventStep.DETAILS))
        .performScrollTo()
        .performClick()
    node(CreateEventScreenTestTags.REMOVE_PHOTO_BUTTON).performScrollTo().performClick()
    repeat(CreateEventStep.REVIEW.ordinal) { next() }
    node(CreateEventScreenTestTags.SUBMIT_BUTTON).performClick()
    composeTestRule.waitForIdle()

    assertFalse(repository.created.single().hasCover)
  }

  @Test
  fun whileSaving_disablesBackAndEdit() {
    val repository = RecordingRepository().apply { gate = CompletableDeferred() }
    setScreen(repository)
    fillValidForm()

    node(CreateEventScreenTestTags.SUBMIT_BUTTON).performClick()

    node(CreateEventFlowTestTags.BACK_BUTTON).assertIsNotEnabled()
    CreateEventStep.entries.dropLast(1).forEach {
      node(CreateEventFlowTestTags.reviewEdit(it)).assertIsNotEnabled()
    }
    repository.gate?.complete(Unit)
  }

  @Test
  fun submittingValidForm_showsTheSavedJoinCode() {
    val repository = RecordingRepository()
    setScreen(repository)
    fillValidForm()
    node(CreateEventScreenTestTags.SUBMIT_BUTTON).performClick()

    composeTestRule.waitUntil {
      composeTestRule
          .onAllNodesWithTag(JoinCodeCardTestTags.CODE)
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    node(JoinCodeCardTestTags.CODE).assertTextEquals(repository.created.single().joinCode)
    node(CreateEventFlowTestTags.DONE_BUTTON).assertIsDisplayed()
  }

  @Test
  fun whileSaving_showsProgressAndDisablesSubmit() {
    val repository = RecordingRepository().apply { gate = CompletableDeferred() }
    setScreen(repository)

    fillValidForm()
    node(CreateEventScreenTestTags.SUBMIT_BUTTON).performClick()

    composeTestRule
        .onNodeWithTag(CreateEventScreenTestTags.SAVING_INDICATOR, useUnmergedTree = true)
        .assertIsDisplayed()
    node(CreateEventScreenTestTags.SUBMIT_BUTTON).assertIsNotEnabled()
    repository.gate?.complete(Unit)
  }

  @Test
  fun fixingAFieldAfterNext_removesOnlyItsError() {
    setScreen(RecordingRepository())
    next()

    node(CreateEventScreenTestTags.TITLE_FIELD).performScrollTo().performTextInput("Paléo")

    errorNode(EventFormField.TITLE).assertDoesNotExist()
    errorNode(EventFormField.DESCRIPTION).assertExists()
  }

  @Test
  fun tooLongTitle_showsItsMessageAndCreatesNothing() {
    val repository = RecordingRepository()
    setScreen(repository)
    form.onTypeChange(EventType.MUSIC)
    form.onDescriptionChange("Open-air festival")
    node(CreateEventScreenTestTags.TITLE_FIELD)
        .performScrollTo()
        .performTextReplacement("a".repeat(CreateEventViewModel.TITLE_MAX_LENGTH + 1))

    next()

    val message =
        InstrumentationRegistry.getInstrumentation()
            .targetContext
            .getString(R.string.create_event_error_title_too_long)
    errorNode(EventFormField.TITLE).assertTextEquals(message)
    assertTrue(repository.created.isEmpty())
  }

  @Test
  fun pickingAnEndBeforeTheStart_showsItsMessageBeforeNext() {
    setScreen(RecordingRepository())
    openStep(CreateEventStep.DATES)
    composeTestRule.pickEventStart(LocalDateTime.of(2027, 7, 21, 14, 0))

    composeTestRule.pickEventEnd(LocalDateTime.of(2027, 7, 21, 10, 0))

    val message =
        InstrumentationRegistry.getInstrumentation()
            .targetContext
            .getString(R.string.create_event_error_end_not_after_start)
    errorNode(EventFormField.END).assertTextEquals(message)

    composeTestRule.pickEventEnd(LocalDateTime.of(2027, 7, 21, 18, 0))

    errorNode(EventFormField.END).assertDoesNotExist()
  }

  @Test
  fun startInThePast_showsItsMessageUnderStart() {
    setScreen(RecordingRepository())
    openStep(CreateEventStep.DATES)
    composeTestRule.pickEventStart(LocalDateTime.of(2027, 6, 1, 9, 0))
    composeTestRule.pickEventEnd(LocalDateTime.of(2027, 7, 26, 23, 30))

    next()

    val message =
        InstrumentationRegistry.getInstrumentation()
            .targetContext
            .getString(R.string.create_event_error_start_in_past)
    errorNode(EventFormField.START).assertTextEquals(message)
    errorNode(EventFormField.END).assertDoesNotExist()
  }

  @Test
  fun repositoryFailure_showsErrorAndLetsTheOrganizerRetry() {
    val repository = RecordingRepository().apply { failure = IllegalStateException("offline") }
    setScreen(repository)

    fillValidForm()
    node(CreateEventScreenTestTags.SUBMIT_BUTTON).performClick()

    composeTestRule.waitUntil {
      composeTestRule.onAllNodesWithText(SAVE_FAILED).fetchSemanticsNodes().isNotEmpty()
    }
    node(CreateEventScreenTestTags.SUBMIT_BUTTON).assertIsEnabled()
    node(CreateEventFlowTestTags.DONE_BUTTON).assertDoesNotExist()
  }

  @Test
  fun createdEvent_afterRecomposition_keepsTheConfirmation() {
    val repository = RecordingRepository()
    newViewModels(repository)
    val restorationTester = StateRestorationTester(composeTestRule)
    restorationTester.setContent { ShifterTheme { Screen() } }

    fillValidForm()
    node(CreateEventScreenTestTags.SUBMIT_BUTTON).performClick()
    composeTestRule.waitUntil {
      composeTestRule
          .onAllNodesWithTag(JoinCodeCardTestTags.CODE)
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    restorationTester.emulateSavedInstanceStateRestore()

    node(JoinCodeCardTestTags.CODE).assertTextEquals(repository.created.single().joinCode)
  }

  @Test
  fun dateFields_showChooseUntilPickedAndCannotBeTyped() {
    setScreen(RecordingRepository())
    openStep(CreateEventStep.DATES)

    // Like a mission's: a day and a time come only from the pickers, never typed in a format.
    DATE_FIELDS.forEach {
      node(it)
          .performScrollTo()
          .assertTextEquals(string(R.string.pick_placeholder))
          .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.SetText))
    }
  }

  @Test
  fun nextWithoutDates_showsWhatIsMissingUnderEachEnd() {
    setScreen(RecordingRepository())
    openStep(CreateEventStep.DATES)

    next()

    errorNode(EventFormField.START)
        .performScrollTo()
        .assertTextEquals(string(R.string.create_event_error_start_missing))
    errorNode(EventFormField.END)
        .performScrollTo()
        .assertTextEquals(string(R.string.create_event_error_end_missing))
  }

  @Test
  fun pickingTheStartDay_keepsItWhileItsTimeIsNotChosen() {
    setScreen(RecordingRepository())
    openStep(CreateEventStep.DATES)

    composeTestRule.pickEventDay(CreateEventScreenTestTags.START_DATE_FIELD, JULY_21)

    node(CreateEventScreenTestTags.START_DATE_FIELD).assertTextEquals("Wed 21 Jul 2027")
    node(CreateEventScreenTestTags.START_TIME_FIELD)
        .assertTextEquals(string(R.string.pick_placeholder))
    assertEquals(JULY_21, form.uiState.value.startDate)
    assertNull(form.uiState.value.startTime)
  }

  @Test
  fun pickingANewDay_writesTheDayPicked() {
    setScreen(RecordingRepository())
    openStep(CreateEventStep.DATES)
    // Start from a known day so the picker opens on July 2027 with the 21st preselected.
    form.onStartDateChange(JULY_21)

    node(CreateEventScreenTestTags.START_DATE_FIELD).performScrollTo().performClick()
    // Select the 22nd by its cell, not by coordinates, so the test fails if the picker does not
    // write the newly selected day back to the field.
    composeTestRule.onNode(dayCell(JULY_22)).performClick()
    node(CreateEventScreenTestTags.PICKER_CONFIRM).performClick()

    node(CreateEventScreenTestTags.START_DATE_FIELD).assertTextEquals("Thu 22 Jul 2027")
    node(CreateEventScreenTestTags.TIME_PICKER).assertDoesNotExist()
  }

  /**
   * Material3 labels each day in the language of the configuration ("jeudi 22 juillet 2027" in
   * French), so a test naming the day in English only passes on an English device: the cell is
   * found by the label the picker itself gives it in that language.
   */
  @Test
  fun pickingANewDay_inFrench_writesTheDayPicked() {
    val defaultLocale = Locale.getDefault()
    Locale.setDefault(Locale.FRENCH)
    try {
      setScreen(RecordingRepository(), locale = Locale.FRENCH)
      openStep(CreateEventStep.DATES)
      form.onStartDateChange(JULY_21)

      node(CreateEventScreenTestTags.START_DATE_FIELD).performScrollTo().performClick()
      // The English label is not there to be found: the cell is reached by its French one.
      composeTestRule.onNode(hasText("Thursday, July 22, 2027")).assertDoesNotExist()
      composeTestRule.onNode(dayCell(JULY_22, Locale.FRENCH)).performClick()
      node(CreateEventScreenTestTags.PICKER_CONFIRM).performClick()

      assertEquals(JULY_22, form.uiState.value.startDate)
    } finally {
      Locale.setDefault(defaultLocale)
    }
  }

  @Test
  fun cancellingTheDatePicker_leavesTheDayUnchanged() {
    setScreen(RecordingRepository())
    openStep(CreateEventStep.DATES)
    form.onStartDateChange(JULY_21)

    node(CreateEventScreenTestTags.START_DATE_FIELD).performScrollTo().performClick()
    composeTestRule.onNode(dayCell(JULY_22)).performClick()
    composeTestRule.onNodeWithText(cancelLabel()).performClick()

    node(CreateEventScreenTestTags.PICKER_CONFIRM).assertDoesNotExist()
    node(CreateEventScreenTestTags.START_DATE_FIELD).assertTextEquals("Wed 21 Jul 2027")
  }

  @Test
  fun cancellingTheTimePicker_leavesTheTimeUnchanged() {
    setScreen(RecordingRepository())
    openStep(CreateEventStep.DATES)
    form.onEndTimeChange(LocalTime.of(23, 30))

    node(CreateEventScreenTestTags.END_TIME_FIELD).performScrollTo().performClick()
    node(CreateEventScreenTestTags.TIME_PICKER).assertIsDisplayed()
    composeTestRule.onNodeWithText(cancelLabel()).performClick()

    node(CreateEventScreenTestTags.TIME_PICKER).assertDoesNotExist()
    node(CreateEventScreenTestTags.END_TIME_FIELD).assertTextEquals("23:30")
  }

  @Test
  fun endTimePicker_opensOnTheStartTime() {
    setScreen(RecordingRepository())
    openStep(CreateEventStep.DATES)
    form.onStartTimeChange(LocalTime.of(14, 0))

    node(CreateEventScreenTestTags.END_TIME_FIELD).performScrollTo().performClick()
    node(CreateEventScreenTestTags.PICKER_CONFIRM).performClick()

    assertEquals(LocalTime.of(14, 0), form.uiState.value.endTime)
  }

  @Test
  fun endDayPicker_offersNoDayBeforeTheStartDay() {
    setScreen(RecordingRepository())
    openStep(CreateEventStep.DATES)
    form.onStartDateChange(JULY_21)

    node(CreateEventScreenTestTags.END_DATE_FIELD).performScrollTo().performClick()

    // It opens on the start day, and the day before it cannot be picked.
    composeTestRule.onNode(dayCell(JULY_21.minusDays(1))).assertIsNotEnabled()
    node(CreateEventScreenTestTags.PICKER_CONFIRM).performClick()
    assertEquals(JULY_21, form.uiState.value.endDate)
  }

  /**
   * The start moved past the end day picked before (#1215): the end picker no longer offers that
   * day, it opens on the new start day instead.
   */
  @Test
  fun endDayPicker_afterTheStartMovedPastIt_opensOnTheStartDay() {
    setScreen(RecordingRepository())
    openStep(CreateEventStep.DATES)
    form.onStartDateChange(JULY_21)
    form.onEndDateChange(JULY_26)
    form.onStartDateChange(JULY_28)

    node(CreateEventScreenTestTags.END_DATE_FIELD).performScrollTo().performClick()

    composeTestRule.onNode(dayCell(JULY_26)).assertIsNotEnabled()
    node(CreateEventScreenTestTags.PICKER_CONFIRM).assertIsEnabled().performClick()
    assertEquals(JULY_28, form.uiState.value.endDate)
  }

  /**
   * A day in a year the picker cannot show is not preselected: it opens on the first day the start
   * can take, today by the form's clock, so its OK never writes a day nobody can see.
   */
  @Test
  fun datePicker_withADayPastItsYears_opensOnToday() {
    setScreen(RecordingRepository())
    openStep(CreateEventStep.DATES)
    form.onStartDateChange(LocalDate.of(2200, 1, 1))

    node(CreateEventScreenTestTags.START_DATE_FIELD).performScrollTo().performClick()
    node(CreateEventScreenTestTags.DATE_PICKER).assertIsDisplayed()
    node(CreateEventScreenTestTags.PICKER_CONFIRM).assertIsEnabled().performClick()

    assertEquals(LocalDate.of(2027, 6, 1), form.uiState.value.startDate)
  }

  @Test
  fun dateFields_exposeTheirLabelValueAndErrorToAccessibility() {
    setScreen(RecordingRepository())
    openStep(CreateEventStep.DATES)
    val choose = string(R.string.pick_placeholder)
    val labels =
        mapOf(
            CreateEventScreenTestTags.START_DATE_FIELD to R.string.create_event_field_start_day,
            CreateEventScreenTestTags.START_TIME_FIELD to R.string.create_event_field_start_time,
            CreateEventScreenTestTags.END_DATE_FIELD to R.string.create_event_field_end_day,
            CreateEventScreenTestTags.END_TIME_FIELD to R.string.create_event_field_end_time,
        )
    labels.forEach { (tag, label) ->
      node(tag).performScrollTo().assert(hasContentDescription("${string(label)}, $choose"))
    }

    next()

    val startMissing = string(R.string.create_event_error_start_missing)
    val endMissing = string(R.string.create_event_error_end_missing)
    mapOf(
            CreateEventScreenTestTags.START_DATE_FIELD to startMissing,
            CreateEventScreenTestTags.START_TIME_FIELD to startMissing,
            CreateEventScreenTestTags.END_DATE_FIELD to endMissing,
            CreateEventScreenTestTags.END_TIME_FIELD to endMissing,
        )
        .forEach { (tag, error) ->
          node(tag).assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, error))
        }

    form.onStartDateChange(JULY_21)
    node(CreateEventScreenTestTags.START_DATE_FIELD)
        .assert(
            hasContentDescription(
                "${string(R.string.create_event_field_start_day)}, Wed 21 Jul 2027"
            )
        )
  }

  @Test
  fun restoringWhileTheDatePickerIsOpen_keepsItOpen() {
    newViewModels(RecordingRepository())
    val restorationTester = StateRestorationTester(composeTestRule)
    restorationTester.setContent { ShifterTheme { Screen() } }
    openStep(CreateEventStep.DATES)
    form.onStartDateChange(JULY_21)
    node(CreateEventScreenTestTags.START_DATE_FIELD).performScrollTo().performClick()
    node(CreateEventScreenTestTags.DATE_PICKER).assertIsDisplayed()

    restorationTester.emulateSavedInstanceStateRestore()
    composeTestRule.waitForIdle()

    node(CreateEventScreenTestTags.DATE_PICKER).assertIsDisplayed()
    node(CreateEventScreenTestTags.PICKER_CONFIRM).performClick()
    node(CreateEventScreenTestTags.START_DATE_FIELD).assertTextEquals("Wed 21 Jul 2027")
  }

  @Test
  fun closeButton_callsOnCloseAfterConfirmingAndSlidingDown() {
    var closes = 0
    setScreen(RecordingRepository(), onClose = { closes++ })

    node(StepFlowSheetTestTags.CLOSE).performClick()
    node(StepFlowSheetTestTags.CLOSE_CONFIRMATION).assertIsDisplayed()
    assertEquals(0, closes)
    node(StepFlowSheetTestTags.CONFIRM_CLOSE).performClick()
    composeTestRule.waitForIdle()

    assertEquals(1, closes)
  }

  /**
   * Renders the location step of the stateless sheet with [state] and [actions], on the real map.
   */
  private fun setContent(
      state: CreateEventUiState,
      actions: CreateEventActions = CreateEventActions(),
  ) {
    composeTestRule.setContent {
      ShifterTheme {
        CreateEventFlowContent(
            CreateEventStep.LOCATION,
            state,
            actions,
            CreateEventFlowActions(),
        )
      }
    }
  }

  @Test
  fun locationSection_showsTheMapInlineWithNoCoordinateField() {
    setContent(CreateEventUiState())

    node(CreateEventScreenTestTags.LOCATION_MAP).performScrollTo().assertIsDisplayed()
    // Until a point is picked, a line on the map says what to do; its words depend on whether the
    // real map loaded, which it may not do on the test device.
    node(CenterPinPickerTestTags.HINT).assertIsDisplayed()
    node(CreateEventScreenTestTags.LOCATION_RULE).performScrollTo().assertIsDisplayed()
    node(CreateEventScreenTestTags.CLEAR_LOCATION_BUTTON).assertDoesNotExist()
    // The place is picked on the map, never typed as numbers (#747).
    composeTestRule.onAllNodesWithText("Latitude").assertCountEquals(0)
    composeTestRule.onAllNodesWithText("Longitude").assertCountEquals(0)
  }

  @Test
  fun locationSection_saysThePinIsTheEvents() {
    setContent(CreateEventUiState(address = "Nyon", position = OUCHY))

    node(CreateEventScreenTestTags.LOCATION_MAP).performScrollTo()
    node(CenterPinPickerTestTags.PIN).assertTextEquals(text(R.string.map_pin_event_location))
  }

  @Test
  fun dragOnTheMap_doesNotScrollThePage() {
    setContent(CreateEventUiState())
    node(CreateEventScreenTestTags.LOCATION_MAP).performScrollTo()
    val before = node(CreateEventScreenTestTags.LOCATION_RULE).getUnclippedBoundsInRoot().top

    // Down first, so the form holds its scroll before the finger moves, as on a phone.
    node(CreateEventScreenTestTags.LOCATION_MAP).performTouchInput { down(center) }
    node(CreateEventScreenTestTags.LOCATION_MAP).performTouchInput {
      moveBy(Offset(0f, -height / 3f))
      up()
    }

    // The drag was the map's: the page around it stayed put.
    assertEquals(
        before,
        node(CreateEventScreenTestTags.LOCATION_RULE).getUnclippedBoundsInRoot().top,
    )
  }

  @Test
  fun removeThePlace_isOfferedOnlyWithAPlace() {
    var hasPlace by mutableStateOf(true)
    var cleared = false
    composeTestRule.setContent {
      ShifterTheme {
        CreateEventFlowContent(
            CreateEventStep.LOCATION,
            CreateEventUiState(address = "Nyon", position = OUCHY.takeIf { hasPlace }),
            CreateEventActions(onClearLocation = { cleared = true }),
            CreateEventFlowActions(),
        )
      }
    }

    node(CreateEventScreenTestTags.CLEAR_LOCATION_BUTTON).performScrollTo().performClick()
    assertTrue(cleared)

    hasPlace = false
    node(CreateEventScreenTestTags.CLEAR_LOCATION_BUTTON).assertDoesNotExist()
  }

  /** The string [id] as the app words it. */
  private fun text(id: Int): String =
      InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

  @Test
  fun locationEditing_isDisabledWhileSaving() {
    // With a place, so Remove is shown and its own disabled state is checked too.
    setContent(CreateEventUiState(address = "Nyon", position = OUCHY, isSaving = true))

    node(CreateEventScreenTestTags.CLEAR_LOCATION_BUTTON)
        .performScrollTo()
        .assertIsDisplayed()
        .assertIsNotEnabled()
  }

  private companion object {
    val OUCHY = GeoPosition(46.5069, 6.6266)

    /** How many times [photoCentre] tries to capture the photo. */
    const val CAPTURE_ATTEMPTS = 3

    /** What `captureToImage` throws when PixelCopy does not answer in time (ui-test 1.12). */
    const val PIXEL_COPY_TIMEOUT = "Failed waiting for PixelCopy!"

    /** The Snackbar of a failed save (#355). */
    const val SAVE_FAILED = "Could not create the event"

    /** The day and the time of the start, then of the end, in the Dates step. */
    val DATE_FIELDS =
        listOf(
            CreateEventScreenTestTags.START_DATE_FIELD,
            CreateEventScreenTestTags.START_TIME_FIELD,
            CreateEventScreenTestTags.END_DATE_FIELD,
            CreateEventScreenTestTags.END_TIME_FIELD,
        )
  }
}

/**
 * [content] under a configuration in [locale], the language the Material3 pickers label days in.
 */
@Composable
private fun InLocale(locale: Locale?, content: @Composable () -> Unit) {
  if (locale == null) {
    content()
  } else {
    val configuration = Configuration(LocalConfiguration.current).apply { setLocale(locale) }
    CompositionLocalProvider(LocalConfiguration provides configuration, content = content)
  }
}

/** Opens every slot asked, as the backend would, for the flow to go on once the event exists. */
private class RecordingShifts : ShiftRepository {
  val opened = mutableListOf<Shift>()

  override suspend fun getShifts(eventId: String) = opened.toList()

  override fun observeShifts(eventId: String) = flowOf(opened.toList())

  override suspend fun getShiftSlots(eventId: String) = opened.map { it.slot }

  override suspend fun openSlot(eventId: String, slot: ShiftSlot): Shift =
      Shift(eventId, startAt = slot.startAt, endAt = slot.endAt, createdAt = Instant.EPOCH).also {
        opened += it
      }

  override suspend fun closeSlot(eventId: String, shiftId: String) = Saved(Unit)
}
