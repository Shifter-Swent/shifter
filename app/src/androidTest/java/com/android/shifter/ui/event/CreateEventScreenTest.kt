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
import com.swent.shifter.model.event.CoverPhotoCompressor
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventCoverRepository
import com.swent.shifter.model.event.EventCoverRepositoryException
import com.swent.shifter.model.event.EventRepository
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.ui.components.PhotoPicker
import com.swent.shifter.ui.map.CenterPinPickerTestTags
import com.swent.shifter.ui.navigation.NavigationTestTags
import com.swent.shifter.ui.theme.ShifterTheme
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CreateEventScreenTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val clock = Clock.fixed(Instant.parse("2027-06-01T10:00:00Z"), ZoneId.of("UTC"))

  /** Records created events; [gate] lets a test hold the save in progress. */
  private class RecordingRepository : EventRepository {
    val created = mutableListOf<Event>()
    var gate: CompletableDeferred<Unit>? = null
    var failure: Exception? = null

    override suspend fun createEvent(event: Event): Event {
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

  private fun newViewModel(
      repository: EventRepository,
      covers: EventCoverRepository = RecordingCovers(),
  ) =
      CreateEventViewModel(
          repository,
          covers,
          coverPhotos,
          { "organizer-1" },
          clock,
          SavedStateHandle(),
      )

  private fun setScreen(
      repository: EventRepository,
      onEventCreated: (Event) -> Unit = {},
      onBack: () -> Unit = {},
      locale: Locale? = null,
      covers: EventCoverRepository = RecordingCovers(),
  ): CreateEventViewModel {
    val viewModel = newViewModel(repository, covers)
    composeTestRule.setContent {
      InLocale(locale) {
        ShifterTheme {
          CreateEventScreen(
              viewModel,
              onEventCreated = onEventCreated,
              onBack = onBack,
              photoPicker = { onPicked ->
                PhotoPicker {
                  pickerOpenings++
                  nextPhoto?.let(onPicked)
                }
              },
          )
        }
      }
    }
    return viewModel
  }

  /** The day picked in place of the 21st, in the month the pickers open on. */
  private val JULY_22: LocalDate = LocalDate.of(2027, 7, 22)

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

  private fun fillValidForm() {
    node(CreateEventScreenTestTags.TITLE_FIELD).performScrollTo().performTextInput("Paléo Festival")
    node(CreateEventScreenTestTags.DESCRIPTION_FIELD)
        .performScrollTo()
        .performTextInput("Open-air festival")
    node(CreateEventScreenTestTags.typeChip(EventType.MUSIC)).performScrollTo().performClick()
    node(CreateEventScreenTestTags.ADDRESS_FIELD).performScrollTo().performTextInput("Nyon")
    composeTestRule.pickEventDateTime(
        CreateEventScreenTestTags.START_FIELD,
        LocalDateTime.of(2027, 7, 21, 14, 0),
    )
    composeTestRule.pickEventDateTime(
        CreateEventScreenTestTags.END_FIELD,
        LocalDateTime.of(2027, 7, 26, 23, 30),
    )
  }

  @Test
  fun opening_displaysEveryFormField() {
    setScreen(RecordingRepository())

    listOf(
            CreateEventScreenTestTags.TITLE_FIELD,
            CreateEventScreenTestTags.DESCRIPTION_FIELD,
            CreateEventScreenTestTags.ADDRESS_FIELD,
            CreateEventScreenTestTags.START_FIELD,
            CreateEventScreenTestTags.END_FIELD,
            CreateEventScreenTestTags.SUBMIT_BUTTON,
        )
        .forEach { node(it).performScrollTo().assertIsDisplayed() }
    EventType.entries.forEach {
      node(CreateEventScreenTestTags.typeChip(it)).performScrollTo().assertIsDisplayed()
    }
  }

  @Test
  fun submittingEmptyForm_showsErrorsAndCreatesNothing() {
    val repository = RecordingRepository()
    setScreen(repository)

    node(CreateEventScreenTestTags.SUBMIT_BUTTON).performScrollTo().performClick()

    listOf(
            EventFormField.TITLE,
            EventFormField.DESCRIPTION,
            EventFormField.ADDRESS,
            EventFormField.START,
            EventFormField.END,
        )
        .forEach { errorNode(it).performScrollTo().assertIsDisplayed() }
    errorNode(EventFormField.TYPE).performScrollTo().assertIsDisplayed()
    assertTrue(repository.created.isEmpty())
  }

  @Test
  fun nextOnTheTitle_focusesTheDescription() {
    setScreen(RecordingRepository())

    node(CreateEventScreenTestTags.TITLE_FIELD).performScrollTo().performClick().performImeAction()

    node(CreateEventScreenTestTags.DESCRIPTION_FIELD).assertIsFocused()
  }

  @Test
  fun nextOnTheDescription_focusesTheAddress() {
    setScreen(RecordingRepository())

    node(CreateEventScreenTestTags.DESCRIPTION_FIELD)
        .performScrollTo()
        .assert(hasImeAction(ImeAction.Next))
        .performClick()
        .performImeAction()

    node(CreateEventScreenTestTags.ADDRESS_FIELD).assertIsFocused()
  }

  @Test
  fun theAddress_showsDoneOnTheKeyboard() {
    setScreen(RecordingRepository())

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
    node(CreateEventScreenTestTags.SUBMIT_BUTTON).performScrollTo().assertIsNotEnabled()

    compressing?.complete(Unit)
    composeTestRule.waitForIdle()

    node(CreateEventScreenTestTags.COVER_PREPARING).assertDoesNotExist()
    node(CreateEventScreenTestTags.COVER_PHOTO).performScrollTo().assertIsDisplayed()
    node(CreateEventScreenTestTags.SUBMIT_BUTTON).performScrollTo().assertIsEnabled()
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

    node(CreateEventScreenTestTags.SUBMIT_BUTTON).performScrollTo().performClick()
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

    node(CreateEventScreenTestTags.SUBMIT_BUTTON).performScrollTo().performClick()

    node(CreateEventScreenTestTags.COVER_UPLOAD_ERROR)
        .performScrollTo()
        .assertIsDisplayed()
        .assertTextEquals(string(R.string.create_event_error_cover_upload))
    assertTrue(repository.created.isEmpty())

    node(CreateEventScreenTestTags.REMOVE_PHOTO_BUTTON).performScrollTo().performClick()
    node(CreateEventScreenTestTags.SUBMIT_BUTTON).performScrollTo().performClick()
    composeTestRule.waitForIdle()

    assertFalse(repository.created.single().hasCover)
  }

  @Test
  fun whileSaving_disablesChangeAndRemove() {
    val repository = RecordingRepository().apply { gate = CompletableDeferred() }
    setScreen(repository)
    node(CreateEventScreenTestTags.CHOOSE_PHOTO_BUTTON).performScrollTo().performClick()
    fillValidForm()

    node(CreateEventScreenTestTags.SUBMIT_BUTTON).performScrollTo().performClick()

    node(CreateEventScreenTestTags.CHANGE_PHOTO_BUTTON).assertIsNotEnabled()
    node(CreateEventScreenTestTags.REMOVE_PHOTO_BUTTON).assertIsNotEnabled()
    repository.gate?.complete(Unit)
  }

  @Test
  fun submittingValidForm_createsEventAndReportsIt() {
    val repository = RecordingRepository()
    var reported: Event? = null
    setScreen(repository, onEventCreated = { reported = it })

    fillValidForm()
    node(CreateEventScreenTestTags.SUBMIT_BUTTON).performScrollTo().performClick()

    composeTestRule.waitUntil { reported != null }
    assertEquals(repository.created.single(), reported)
    assertEquals("Paléo Festival", reported?.title)
  }

  @Test
  fun whileSaving_showsProgressAndDisablesSubmit() {
    val repository = RecordingRepository().apply { gate = CompletableDeferred() }
    setScreen(repository)

    fillValidForm()
    node(CreateEventScreenTestTags.SUBMIT_BUTTON).performScrollTo().performClick()

    composeTestRule
        .onNodeWithTag(CreateEventScreenTestTags.SAVING_INDICATOR, useUnmergedTree = true)
        .assertIsDisplayed()
    node(CreateEventScreenTestTags.SUBMIT_BUTTON).assertIsNotEnabled()
    repository.gate?.complete(Unit)
  }

  @Test
  fun whileSaving_disablesTheFields() {
    val repository = RecordingRepository().apply { gate = CompletableDeferred() }
    setScreen(repository)

    fillValidForm()
    node(CreateEventScreenTestTags.SUBMIT_BUTTON).performScrollTo().performClick()

    node(CreateEventScreenTestTags.TITLE_FIELD).assertIsNotEnabled()
    node(CreateEventScreenTestTags.START_FIELD).assertIsNotEnabled()
    node(CreateEventScreenTestTags.END_FIELD).assertIsNotEnabled()
    repository.gate?.complete(Unit)
  }

  @Test
  fun fixingAFieldAfterSubmit_removesOnlyItsError() {
    setScreen(RecordingRepository())
    node(CreateEventScreenTestTags.SUBMIT_BUTTON).performScrollTo().performClick()

    node(CreateEventScreenTestTags.TITLE_FIELD).performScrollTo().performTextInput("Paléo")

    errorNode(EventFormField.TITLE).assertDoesNotExist()
    errorNode(EventFormField.DESCRIPTION).assertExists()
  }

  @Test
  fun tooLongTitle_showsItsMessageAndCreatesNothing() {
    val repository = RecordingRepository()
    setScreen(repository)
    fillValidForm()
    node(CreateEventScreenTestTags.TITLE_FIELD)
        .performScrollTo()
        .performTextReplacement("a".repeat(CreateEventViewModel.TITLE_MAX_LENGTH + 1))

    node(CreateEventScreenTestTags.SUBMIT_BUTTON).performScrollTo().performClick()

    val message =
        InstrumentationRegistry.getInstrumentation()
            .targetContext
            .getString(R.string.create_event_error_title_too_long)
    errorNode(EventFormField.TITLE).assertTextEquals(message)
    assertTrue(repository.created.isEmpty())
  }

  @Test
  fun startInThePast_showsItsMessageUnderStart() {
    setScreen(RecordingRepository())
    fillValidForm()
    composeTestRule.pickEventDateTime(
        CreateEventScreenTestTags.START_FIELD,
        LocalDateTime.of(2027, 6, 1, 9, 0),
    )

    node(CreateEventScreenTestTags.SUBMIT_BUTTON).performScrollTo().performClick()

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
    var reported: Event? = null
    setScreen(repository, onEventCreated = { reported = it })

    fillValidForm()
    node(CreateEventScreenTestTags.SUBMIT_BUTTON).performScrollTo().performClick()

    composeTestRule.waitUntil {
      composeTestRule
          .onAllNodesWithTag(CreateEventScreenTestTags.SAVE_ERROR)
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    node(CreateEventScreenTestTags.SUBMIT_BUTTON).performScrollTo().assertIsEnabled()
    assertNull(reported)
  }

  @Test
  fun createdEvent_isReportedOnlyOnce() {
    var reports = 0
    setScreen(RecordingRepository(), onEventCreated = { reports++ })

    fillValidForm()
    node(CreateEventScreenTestTags.SUBMIT_BUTTON).performScrollTo().performClick()
    composeTestRule.waitUntil { reports > 0 }
    node(CreateEventScreenTestTags.TITLE_FIELD).performScrollTo().performTextInput(" 2027")
    composeTestRule.waitForIdle()

    assertEquals(1, reports)
  }

  @Test
  fun createdEvent_isNotReportedAgainAfterRecreation() {
    var reports = 0
    val viewModel = newViewModel(RecordingRepository())
    val restorationTester = StateRestorationTester(composeTestRule)
    restorationTester.setContent {
      ShifterTheme { CreateEventScreen(viewModel, onEventCreated = { reports++ }, onBack = {}) }
    }

    fillValidForm()
    node(CreateEventScreenTestTags.SUBMIT_BUTTON).performScrollTo().performClick()
    composeTestRule.waitUntil { reports > 0 }
    restorationTester.emulateSavedInstanceStateRestore()
    composeTestRule.waitForIdle()

    assertEquals(1, reports)
  }

  @Test
  fun dateFields_exposeTheirLabelValueAndErrorToAccessibility() {
    val viewModel = setScreen(RecordingRepository())
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val start = context.getString(R.string.create_event_field_start)
    val end = context.getString(R.string.create_event_field_end)

    val hint = context.getString(R.string.create_event_date_time_hint)

    node(CreateEventScreenTestTags.START_FIELD).assert(hasContentDescription("$start, $hint"))
    node(CreateEventScreenTestTags.END_FIELD).assert(hasContentDescription("$end, $hint"))

    node(CreateEventScreenTestTags.SUBMIT_BUTTON).performScrollTo().performClick()

    val dateError = context.getString(R.string.create_event_error_date_invalid)
    listOf(CreateEventScreenTestTags.START_FIELD, CreateEventScreenTestTags.END_FIELD).forEach {
      node(it).assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, dateError))
    }

    viewModel.onStartAtChange("22/07/2027 14:00")
    node(CreateEventScreenTestTags.START_FIELD)
        .assert(hasContentDescription("$start, 22/07/2027 14:00"))
  }

  @Test
  fun saveFailure_isShown() {
    composeTestRule.setContent {
      ShifterTheme {
        CreateEventContent(
            state = CreateEventUiState(saveFailed = true),
            actions = CreateEventActions(),
        )
      }
    }

    node(CreateEventScreenTestTags.SAVE_ERROR).performScrollTo().assertIsDisplayed()
  }

  @Test
  fun offline_showsTheOfflineError() {
    composeTestRule.setContent {
      ShifterTheme {
        CreateEventContent(
            state = CreateEventUiState(offline = true),
            actions = CreateEventActions(),
        )
      }
    }

    node(CreateEventScreenTestTags.OFFLINE_ERROR).performScrollTo().assertIsDisplayed()
    node(CreateEventScreenTestTags.SAVE_ERROR).assertDoesNotExist()
  }

  @Test
  fun notSignedIn_isShown() {
    composeTestRule.setContent {
      ShifterTheme {
        CreateEventContent(
            state = CreateEventUiState(notSignedIn = true),
            actions = CreateEventActions(),
        )
      }
    }

    node(CreateEventScreenTestTags.NOT_SIGNED_IN_ERROR).performScrollTo().assertIsDisplayed()
    node(CreateEventScreenTestTags.SAVE_ERROR).assertDoesNotExist()
  }

  @Test
  fun unconfirmedSave_isShownInsteadOfTheFailure() {
    composeTestRule.setContent {
      ShifterTheme {
        CreateEventContent(
            state = CreateEventUiState(saveUnconfirmed = true),
            actions = CreateEventActions(),
        )
      }
    }

    node(CreateEventScreenTestTags.SAVE_UNCONFIRMED).performScrollTo().assertIsDisplayed()
    // Shown as a warning rather than as a muted line, so it is not missed.
    node(CreateEventScreenTestTags.SAVE_UNCONFIRMED_ICON).assertIsDisplayed()
    node(CreateEventScreenTestTags.SAVE_ERROR).assertDoesNotExist()
  }

  @Test
  fun tappingADateCard_opensTheDatePicker() {
    setScreen(RecordingRepository())
    val cancel = cancelLabel()
    // The cards cannot be typed: a date only comes from the pickers.
    listOf(CreateEventScreenTestTags.START_FIELD, CreateEventScreenTestTags.END_FIELD).forEach {
      node(it).assert(SemanticsMatcher.keyNotDefined(SemanticsActions.SetText))
    }

    node(CreateEventScreenTestTags.START_FIELD).performScrollTo().performClick()
    node(CreateEventScreenTestTags.PICKER_CONFIRM).assertIsDisplayed()

    // Close the Start dialog before touching the End card: the dialog is modal, so the End card
    // cannot be scrolled to or clicked while it is open.
    composeTestRule.onNodeWithText(cancel).performClick()
    node(CreateEventScreenTestTags.PICKER_CONFIRM).assertDoesNotExist()

    node(CreateEventScreenTestTags.END_FIELD).performScrollTo().performClick()
    node(CreateEventScreenTestTags.PICKER_CONFIRM).assertIsDisplayed()
  }

  @Test
  fun pickingANewDate_writesTheSelectedValueInTheExpectedFormat() {
    val viewModel = setScreen(RecordingRepository())
    // Start from a known value so the DatePicker opens on July 2027 with the 21st preselected.
    viewModel.onStartAtChange("21/07/2027 14:00")

    node(CreateEventScreenTestTags.START_FIELD).performScrollTo().performClick()
    // Actually select a different day (the 22nd) by clicking its day cell, not by coordinates, so
    // the test fails if the picker does not write the newly selected date back to the field.
    composeTestRule.onNode(dayCell(JULY_22)).performClick()
    node(CreateEventScreenTestTags.PICKER_CONFIRM).performClick() // confirm the date
    node(CreateEventScreenTestTags.PICKER_CONFIRM).performClick() // confirm the time

    // The picked 22nd replaced the 21st, in the exact dd/MM/yyyy HH:mm format, time carried.
    node(CreateEventScreenTestTags.START_FIELD).assertTextEquals("22/07/2027 14:00")
  }

  @Test
  fun cancellingTheDatePicker_leavesTheValueUnchanged() {
    val viewModel = setScreen(RecordingRepository())
    viewModel.onStartAtChange("21/07/2027 14:00")

    node(CreateEventScreenTestTags.START_FIELD).performScrollTo().performClick()
    val cancel = cancelLabel()
    composeTestRule.onNodeWithText(cancel).performClick()

    node(CreateEventScreenTestTags.PICKER_CONFIRM).assertDoesNotExist()
    node(CreateEventScreenTestTags.START_FIELD).assertTextEquals("21/07/2027 14:00")
  }

  /**
   * Material3 labels each day in the language of the configuration ("jeudi 22 juillet 2027" in
   * French), so a test naming the day in English only passes on an English device: the cell is
   * found by the label the picker itself gives it in that language.
   */
  @Test
  fun pickingANewDate_inFrench_writesTheSelectedValueInTheExpectedFormat() {
    val defaultLocale = Locale.getDefault()
    Locale.setDefault(Locale.FRENCH)
    try {
      val viewModel = setScreen(RecordingRepository(), locale = Locale.FRENCH)
      viewModel.onStartAtChange("21/07/2027 14:00")

      node(CreateEventScreenTestTags.START_FIELD).performScrollTo().performClick()
      // The English label is not there to be found: the cell is reached by its French one.
      composeTestRule.onNode(hasText("Thursday, July 22, 2027")).assertDoesNotExist()
      composeTestRule.onNode(dayCell(JULY_22, Locale.FRENCH)).performClick()
      node(CreateEventScreenTestTags.PICKER_CONFIRM).performClick()
      node(CreateEventScreenTestTags.PICKER_CONFIRM).performClick()

      node(CreateEventScreenTestTags.START_FIELD).assertTextEquals("22/07/2027 14:00")
    } finally {
      Locale.setDefault(defaultLocale)
    }
  }

  /**
   * The picker reads the value as strictly as the ViewModel does. Read leniently, 31/02 would
   * preselect the 28th, and two OKs would write a day the organizer never chose.
   */
  @Test
  fun pickingFromAnImpossibleDate_doesNotWriteTheAdjustedDate() {
    val viewModel = setScreen(RecordingRepository())
    viewModel.onStartAtChange("31/02/2027 10:00")

    node(CreateEventScreenTestTags.START_FIELD).performScrollTo().performClick()
    node(CreateEventScreenTestTags.PICKER_CONFIRM).performClick()
    node(CreateEventScreenTestTags.PICKER_CONFIRM).performClick()

    // Nothing to preselect, so the picker started from today at noon, as it does for an empty
    // field.
    val today = LocalDate.now().format(DateTimeFormatter.ofPattern("dd/MM/uuuu"))
    node(CreateEventScreenTestTags.START_FIELD).assertTextEquals("$today 12:00")
  }

  /**
   * A year outside the picker's 1900–2100 range parses but cannot be preselected, so the date
   * dialog opens with no day: its OK must not lead to a time dialog with nothing to write.
   */
  @Test
  fun datePicker_withoutASelectedDay_disablesTheConfirmUntilADayIsPicked() {
    val viewModel = setScreen(RecordingRepository())
    viewModel.onStartAtChange("01/01/2200 10:00")

    node(CreateEventScreenTestTags.START_FIELD).performScrollTo().performClick()
    node(CreateEventScreenTestTags.DATE_PICKER).assertIsDisplayed()
    node(CreateEventScreenTestTags.PICKER_CONFIRM).assertIsNotEnabled().performClick()
    node(CreateEventScreenTestTags.DATE_PICKER).assertIsDisplayed()
    node(CreateEventScreenTestTags.TIME_PICKER).assertDoesNotExist()

    // Picking a day (the dialog shows the current month) enables the OK and leads to the time.
    // Material3 falls back to the current month when the selected date is out of range.
    composeTestRule.onNode(dayCell(LocalDate.now().withDayOfMonth(15))).performClick()
    node(CreateEventScreenTestTags.PICKER_CONFIRM).assertIsEnabled().performClick()
    node(CreateEventScreenTestTags.TIME_PICKER).assertIsDisplayed()

    composeTestRule.onNodeWithText(cancelLabel()).performClick()
    node(CreateEventScreenTestTags.START_FIELD).assertTextEquals("01/01/2200 10:00")
  }

  @Test
  fun cancellingTheTimePicker_leavesTheValueUnchangedAndStartsOverFromTheDate() {
    val viewModel = setScreen(RecordingRepository())
    viewModel.onStartAtChange("21/07/2027 14:00")
    node(CreateEventScreenTestTags.START_FIELD).performScrollTo().performClick()
    composeTestRule.onNode(dayCell(JULY_22)).performClick()
    node(CreateEventScreenTestTags.PICKER_CONFIRM).performClick()
    node(CreateEventScreenTestTags.TIME_PICKER).assertIsDisplayed()

    composeTestRule.onNodeWithText(cancelLabel()).performClick()

    node(CreateEventScreenTestTags.TIME_PICKER).assertDoesNotExist()
    node(CreateEventScreenTestTags.START_FIELD).assertTextEquals("21/07/2027 14:00")
    // The 22nd went with the cancelled dialog: picking again starts from the date, and confirming
    // the preselected 21st twice writes the 21st.
    node(CreateEventScreenTestTags.START_FIELD).performScrollTo().performClick()
    node(CreateEventScreenTestTags.DATE_PICKER).assertIsDisplayed()
    node(CreateEventScreenTestTags.TIME_PICKER).assertDoesNotExist()
    node(CreateEventScreenTestTags.PICKER_CONFIRM).performClick()
    node(CreateEventScreenTestTags.PICKER_CONFIRM).performClick()
    node(CreateEventScreenTestTags.START_FIELD).assertTextEquals("21/07/2027 14:00")
  }

  @Test
  fun confirmingBothDialogsWithoutChanging_keepsTheEndValue() {
    setScreen(RecordingRepository()).onEndAtChange("26/07/2027 23:30")

    node(CreateEventScreenTestTags.END_FIELD).performScrollTo().performClick()
    node(CreateEventScreenTestTags.PICKER_CONFIRM).performClick()
    node(CreateEventScreenTestTags.PICKER_CONFIRM).performClick()

    node(CreateEventScreenTestTags.END_FIELD).assertTextEquals("26/07/2027 23:30")
  }

  @Test
  fun restoringWhileTheTimePickerIsOpen_keepsThePickedDay() {
    val viewModel = newViewModel(RecordingRepository())
    val restorationTester = StateRestorationTester(composeTestRule)
    restorationTester.setContent {
      ShifterTheme { CreateEventScreen(viewModel, onEventCreated = {}, onBack = {}) }
    }
    viewModel.onStartAtChange("21/07/2027 14:00")
    node(CreateEventScreenTestTags.START_FIELD).performScrollTo().performClick()
    composeTestRule.onNode(dayCell(JULY_22)).performClick()
    node(CreateEventScreenTestTags.PICKER_CONFIRM).performClick()
    node(CreateEventScreenTestTags.TIME_PICKER).assertIsDisplayed()

    restorationTester.emulateSavedInstanceStateRestore()
    composeTestRule.waitForIdle()

    // The time dialog is back with the day picked before it: confirming writes the 22nd.
    node(CreateEventScreenTestTags.TIME_PICKER).assertIsDisplayed()
    node(CreateEventScreenTestTags.PICKER_CONFIRM).performClick()
    node(CreateEventScreenTestTags.START_FIELD).assertTextEquals("22/07/2027 14:00")
  }

  @Test
  fun backButton_callsOnBack() {
    var backCalled = false
    setScreen(RecordingRepository(), onBack = { backCalled = true })

    node(NavigationTestTags.GO_BACK_BUTTON).performClick()

    assertTrue(backCalled)
  }

  /** Renders the stateless form with the given [state] and [actions], as the picker tests need. */
  private fun setContent(
      state: CreateEventUiState,
      actions: CreateEventActions = CreateEventActions(),
  ) {
    composeTestRule.setContent { ShifterTheme { CreateEventContent(state, actions) } }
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
        CreateEventContent(
            CreateEventUiState(address = "Nyon", position = OUCHY.takeIf { hasPlace }),
            CreateEventActions(onClearLocation = { cleared = true }),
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
