// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The day and time fields shared by the mission and the event forms (#1080). */
@RunWith(AndroidJUnit4::class)
class PickerFieldsTest {

  @get:Rule val compose = createComposeRule()

  private val tags = PickerTestTags(confirm = CONFIRM, picker = PICKER)

  private fun setDateField(
      initialDay: LocalDate? = null,
      enabled: Boolean = true,
      firstDay: LocalDate? = null,
      lastDay: LocalDate? = null,
      today: LocalDate = LocalDate.of(2027, 7, 1),
      showLabel: Boolean = true,
      error: String? = null,
  ): () -> LocalDate? {
    var day by mutableStateOf(initialDay)
    compose.setContent {
      ShifterTheme {
        DateField(
            label = "Day",
            day = day,
            onDayChange = { day = it },
            enabled = enabled,
            testTag = FIELD,
            pickerTags = tags,
            firstDay = firstDay,
            lastDay = lastDay,
            today = today,
            showLabel = showLabel,
            error = error,
        )
      }
    }
    return { day }
  }

  private fun setTimeField(
      initialTime: LocalTime? = null,
      initial: LocalTime? = null,
  ): () -> LocalTime? {
    var time by mutableStateOf(initialTime)
    compose.setContent {
      ShifterTheme {
        TimeField(
            label = "Start time",
            time = time,
            initial = initial,
            enabled = true,
            onTimeChange = { time = it },
            testTag = FIELD,
            pickerTags = tags,
        )
      }
    }
    return { time }
  }

  @Test
  fun dateField_withoutADay_showsChoose() {
    setDateField()

    compose.onNodeWithText("Day").assertExists()
    compose.onNodeWithTag(FIELD).assertTextEquals("Choose")
  }

  @Test
  fun dateField_withADay_showsIt() {
    setDateField(initialDay = LocalDate.of(2027, 7, 21))

    compose.onNodeWithTag(FIELD).assertTextEquals("Wed 21 Jul 2027")
  }

  @Test
  fun dateField_confirm_writesTheDayItOpenedOn() {
    val day = setDateField(firstDay = LocalDate.of(2027, 7, 21))

    compose.onNodeWithTag(FIELD).performClick()
    compose.onNodeWithTag(PICKER).assertExists()
    compose.onNodeWithTag(CONFIRM).performClick()

    assertEquals(LocalDate.of(2027, 7, 21), day())
    compose.onNodeWithTag(PICKER).assertDoesNotExist()
  }

  @Test
  fun dateField_cancel_keepsTheDay() {
    val day = setDateField()

    compose.onNodeWithTag(FIELD).performClick()
    compose.onNodeWithText("Cancel").performClick()

    assertNull(day())
    compose.onNodeWithTag(PICKER).assertDoesNotExist()
  }

  @Test
  fun dateField_disabled_doesNotOpen() {
    setDateField(enabled = false)

    compose.onNodeWithTag(FIELD).assertIsNotEnabled().performClick()

    compose.onNodeWithTag(PICKER).assertDoesNotExist()
  }

  @Test
  fun dateField_exposesItsLabelValueAndErrorToAccessibility() {
    setDateField(error = "Choose the start day and time")

    compose
        .onNodeWithTag(FIELD)
        .assert(hasContentDescription("Day, Choose"))
        .assert(
            SemanticsMatcher.expectValue(SemanticsProperties.Error, "Choose the start day and time")
        )
  }

  @Test
  fun dateField_withoutItsLabelShown_isStillNamed() {
    setDateField(initialDay = LocalDate.of(2027, 7, 21), showLabel = false)

    compose.onNodeWithText("Day").assertDoesNotExist()
    compose.onNodeWithTag(FIELD).assert(hasContentDescription("Day, Wed 21 Jul 2027"))
  }

  /** The start moved past the end day picked before: the picker no longer offers it (#1215). */
  @Test
  fun dateField_withADayBeforeTheFirstDay_opensOnTheFirstDay() {
    val day =
        setDateField(initialDay = LocalDate.of(2027, 7, 26), firstDay = LocalDate.of(2027, 7, 28))

    compose.onNodeWithTag(FIELD).performClick()
    compose.onNodeWithTag(CONFIRM).assertIsEnabled().performClick()

    assertEquals(LocalDate.of(2027, 7, 28), day())
  }

  /** The mission's day, once the event it belongs to was shortened. */
  @Test
  fun dateField_withADayAfterTheLastDay_opensOnTheFirstDay() {
    val day =
        setDateField(
            initialDay = LocalDate.of(2027, 8, 5),
            firstDay = LocalDate.of(2027, 7, 20),
            lastDay = LocalDate.of(2027, 7, 31),
        )

    compose.onNodeWithTag(FIELD).performClick()
    compose.onNodeWithTag(CONFIRM).performClick()

    assertEquals(LocalDate.of(2027, 7, 20), day())
  }

  @Test
  fun dateField_whenTodayIsPastTheLastDay_opensOnTheLastDay() {
    val day = setDateField(lastDay = LocalDate.of(2027, 6, 30), today = LocalDate.of(2027, 7, 1))

    compose.onNodeWithTag(FIELD).performClick()
    compose.onNodeWithTag(CONFIRM).performClick()

    assertEquals(LocalDate.of(2027, 6, 30), day())
  }

  @Test
  fun dateField_withoutADay_opensOnToday() {
    val day = setDateField(today = LocalDate.of(2027, 7, 1))

    compose.onNodeWithTag(FIELD).performClick()
    compose.onNodeWithTag(CONFIRM).performClick()

    assertEquals(LocalDate.of(2027, 7, 1), day())
  }

  /** Its range may be unknown then, e.g. the mission's before its event is loaded again. */
  @Test
  fun dateField_disabledWhileOpen_closesThePicker() {
    var enabled by mutableStateOf(true)
    compose.setContent {
      ShifterTheme {
        DateField(
            label = "Day",
            day = null,
            onDayChange = {},
            enabled = enabled,
            testTag = FIELD,
            pickerTags = tags,
        )
      }
    }
    compose.onNodeWithTag(FIELD).performClick()
    compose.onNodeWithTag(PICKER).assertExists()

    enabled = false

    compose.onNodeWithTag(PICKER).assertDoesNotExist()
  }

  @Test
  fun timeField_withoutItsLabelShown_isStillNamedWithItsError() {
    compose.setContent {
      ShifterTheme {
        TimeField(
            label = "Start time",
            time = LocalTime.of(9, 30),
            initial = null,
            enabled = true,
            onTimeChange = {},
            testTag = FIELD,
            pickerTags = tags,
            showLabel = false,
            error = "Choose the start day and time",
        )
      }
    }

    compose.onNodeWithText("Start time").assertDoesNotExist()
    compose
        .onNodeWithTag(FIELD)
        .assert(hasContentDescription("Start time, 09:30"))
        .assert(
            SemanticsMatcher.expectValue(SemanticsProperties.Error, "Choose the start day and time")
        )
  }

  @Test
  fun timeField_disabledWhileOpen_closesThePicker() {
    var enabled by mutableStateOf(true)
    compose.setContent {
      ShifterTheme {
        TimeField(
            label = "Start time",
            time = null,
            initial = null,
            enabled = enabled,
            onTimeChange = {},
            testTag = FIELD,
            pickerTags = tags,
        )
      }
    }
    compose.onNodeWithTag(FIELD).performClick()
    compose.onNodeWithTag(PICKER).assertExists()

    enabled = false

    compose.onNodeWithTag(PICKER).assertDoesNotExist()
  }

  @Test
  fun timeField_withoutATime_showsChoose() {
    setTimeField()

    compose.onNodeWithText("Start time").assertExists()
    compose.onNodeWithTag(FIELD).assertTextEquals("Choose")
  }

  @Test
  fun timeField_confirm_writesTheTimeItOpenedOn() {
    val time = setTimeField(initial = LocalTime.of(9, 30))

    compose.onNodeWithTag(FIELD).performClick()
    compose.onNodeWithTag(PICKER).assertExists()
    compose.onNodeWithTag(CONFIRM).performClick()

    assertEquals(LocalTime.of(9, 30), time())
    compose.onNodeWithTag(FIELD).assertTextEquals("09:30")
  }

  @Test
  fun timeField_withoutTimeNorInitial_opensAtNoon() {
    val time = setTimeField()

    compose.onNodeWithTag(FIELD).performClick()
    compose.onNodeWithTag(CONFIRM).performClick()

    assertEquals(LocalTime.NOON, time())
  }

  @Test
  fun timeField_cancel_keepsTheTime() {
    val time = setTimeField(initialTime = LocalTime.of(14, 0))

    compose.onNodeWithTag(FIELD).performClick()
    compose.onNodeWithText("Cancel").performClick()

    assertEquals(LocalTime.of(14, 0), time())
    compose.onNodeWithTag(PICKER).assertDoesNotExist()
  }

  private companion object {
    const val FIELD = "PickerFieldsTestField"
    const val CONFIRM = "PickerFieldsTestConfirm"
    const val PICKER = "PickerFieldsTestPicker"
  }
}
