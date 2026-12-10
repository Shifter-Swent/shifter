// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.tutorial

import androidx.annotation.ArrayRes
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.swent.shifter.R
import com.swent.shifter.R.drawable
import com.swent.shifter.model.user.UserMode

/** The size of an illustration, in the Figma units that [TutorialStep] is placed in. */
internal const val PICTURE_WIDTH = 346f
internal const val PICTURE_HEIGHT = 473f

/**
 * One step of a page's illustration: a screen of the app, pictured once for the light theme and
 * once for the dark, and the point of it to look at. The finger is on that point when the user
 * [taps] it, and hidden when what it shows happens by itself.
 */
internal data class TutorialStep(
    val x: Int,
    val y: Int,
    val taps: Boolean,
    @DrawableRes val light: Int,
    @DrawableRes val dark: Int,
)

/**
 * One page of a tutorial: who it is for, what to do, and the steps of its illustration, shown one
 * after the other in a loop, each with its label in [labels].
 */
internal data class TutorialPage(
    @StringRes val role: Int,
    @StringRes val title: Int,
    @StringRes val text: Int,
    @ArrayRes val labels: Int,
    val steps: List<TutorialStep>,
)

private fun tap(x: Int, y: Int, @DrawableRes light: Int, @DrawableRes dark: Int) =
    TutorialStep(x, y, taps = true, light, dark)

private fun see(x: Int, y: Int, @DrawableRes light: Int, @DrawableRes dark: Int) =
    TutorialStep(x, y, taps = false, light, dark)

/**
 * The pages of [mode]'s tutorial, in the order the user meets them. The Volunteer one ends with
 * what a manager does, for the Manager role, as any volunteer can be made one.
 */
internal fun tutorialPages(mode: UserMode): List<TutorialPage> =
    when (mode) {
      UserMode.VOLUNTEER -> volunteerPages
      UserMode.ORGANIZER -> organizerPages
    }

private val volunteerJoinSteps =
    listOf(
        tap(191, 436, drawable.tutorial_volunteer_1_1_light, drawable.tutorial_volunteer_1_1_dark),
        tap(34, 230, drawable.tutorial_volunteer_1_2_light, drawable.tutorial_volunteer_1_2_dark),
        tap(116, 273, drawable.tutorial_volunteer_1_3_light, drawable.tutorial_volunteer_1_3_dark),
        tap(116, 273, drawable.tutorial_volunteer_1_4_light, drawable.tutorial_volunteer_1_4_dark),
    )

private val volunteerAnswerSteps =
    listOf(
        tap(122, 338, drawable.tutorial_volunteer_2_1_light, drawable.tutorial_volunteer_2_1_dark),
        tap(119, 224, drawable.tutorial_volunteer_2_2_light, drawable.tutorial_volunteer_2_2_dark),
        // A locked phone, dark in both themes.
        see(116, 161, drawable.tutorial_volunteer_2_3_dark, drawable.tutorial_volunteer_2_3_dark),
    )

private val volunteerDaySteps =
    listOf(
        tap(116, 136, drawable.tutorial_volunteer_3_1_light, drawable.tutorial_volunteer_3_1_dark),
        tap(94, 226, drawable.tutorial_volunteer_3_2_light, drawable.tutorial_volunteer_3_2_dark),
        see(116, 159, drawable.tutorial_volunteer_3_3_light, drawable.tutorial_volunteer_3_3_dark),
    )

private val volunteerChatSteps =
    listOf(
        tap(183, 447, drawable.tutorial_volunteer_4_1_light, drawable.tutorial_volunteer_4_1_dark),
        tap(116, 216, drawable.tutorial_volunteer_4_2_light, drawable.tutorial_volunteer_4_2_dark),
        see(116, 86, drawable.tutorial_volunteer_4_3_light, drawable.tutorial_volunteer_4_3_dark),
    )

private val volunteerManagerSteps =
    listOf(
        tap(116, 216, drawable.tutorial_volunteer_5_1_light, drawable.tutorial_volunteer_5_1_dark),
        tap(116, 318, drawable.tutorial_volunteer_5_2_light, drawable.tutorial_volunteer_5_2_dark),
        tap(180, 203, drawable.tutorial_volunteer_5_3_light, drawable.tutorial_volunteer_5_3_dark),
        tap(110, 447, drawable.tutorial_volunteer_5_4_light, drawable.tutorial_volunteer_5_4_dark),
    )

private val organizerCreateSteps =
    listOf(
        tap(154, 436, drawable.tutorial_organizer_1_1_light, drawable.tutorial_organizer_1_1_dark),
        tap(109, 124, drawable.tutorial_organizer_1_2_light, drawable.tutorial_organizer_1_2_dark),
        tap(116, 180, drawable.tutorial_organizer_1_3_light, drawable.tutorial_organizer_1_3_dark),
    )

private val organizerMissionsSteps =
    listOf(
        tap(139, 144, drawable.tutorial_organizer_2_1_light, drawable.tutorial_organizer_2_1_dark),
        tap(116, 448, drawable.tutorial_organizer_2_2_light, drawable.tutorial_organizer_2_2_dark),
        tap(116, 99, drawable.tutorial_organizer_2_3_light, drawable.tutorial_organizer_2_3_dark),
        tap(104, 285, drawable.tutorial_organizer_2_4_light, drawable.tutorial_organizer_2_4_dark),
    )

private val organizerScheduleSteps =
    listOf(
        tap(167, 134, drawable.tutorial_organizer_3_1_light, drawable.tutorial_organizer_3_1_dark),
        tap(125, 290, drawable.tutorial_organizer_3_2_light, drawable.tutorial_organizer_3_2_dark),
        tap(116, 169, drawable.tutorial_organizer_3_3_light, drawable.tutorial_organizer_3_3_dark),
        tap(168, 456, drawable.tutorial_organizer_3_4_light, drawable.tutorial_organizer_3_4_dark),
    )

private val organizerDaySteps =
    listOf(
        tap(76, 447, drawable.tutorial_organizer_4_1_light, drawable.tutorial_organizer_4_1_dark),
        tap(90, 212, drawable.tutorial_organizer_4_2_light, drawable.tutorial_organizer_4_2_dark),
        tap(116, 411, drawable.tutorial_organizer_4_3_light, drawable.tutorial_organizer_4_3_dark),
    )

private val organizerChatSteps =
    listOf(
        tap(149, 443, drawable.tutorial_organizer_5_1_light, drawable.tutorial_organizer_5_1_dark),
        tap(54, 238, drawable.tutorial_organizer_5_2_light, drawable.tutorial_organizer_5_2_dark),
        tap(18, 442, drawable.tutorial_organizer_5_3_light, drawable.tutorial_organizer_5_3_dark),
        see(116, 94, drawable.tutorial_organizer_5_4_light, drawable.tutorial_organizer_5_4_dark),
    )

private val volunteerPages =
    listOf(
        TutorialPage(
            R.string.tutorial_role_volunteer,
            R.string.tutorial_volunteer_join_title,
            R.string.tutorial_volunteer_join,
            R.array.tutorial_volunteer_join_steps,
            volunteerJoinSteps,
        ),
        TutorialPage(
            R.string.tutorial_role_volunteer,
            R.string.tutorial_volunteer_answer_title,
            R.string.tutorial_volunteer_answer,
            R.array.tutorial_volunteer_answer_steps,
            volunteerAnswerSteps,
        ),
        TutorialPage(
            R.string.tutorial_role_volunteer,
            R.string.tutorial_volunteer_day_title,
            R.string.tutorial_volunteer_day,
            R.array.tutorial_volunteer_day_steps,
            volunteerDaySteps,
        ),
        TutorialPage(
            R.string.tutorial_role_volunteer,
            R.string.tutorial_volunteer_chat_title,
            R.string.tutorial_volunteer_chat,
            R.array.tutorial_volunteer_chat_steps,
            volunteerChatSteps,
        ),
        TutorialPage(
            R.string.tutorial_role_manager,
            R.string.tutorial_volunteer_manager_title,
            R.string.tutorial_volunteer_manager,
            R.array.tutorial_volunteer_manager_steps,
            volunteerManagerSteps,
        ),
    )

private val organizerPages =
    listOf(
        TutorialPage(
            R.string.tutorial_role_organizer,
            R.string.tutorial_organizer_create_title,
            R.string.tutorial_organizer_create,
            R.array.tutorial_organizer_create_steps,
            organizerCreateSteps,
        ),
        TutorialPage(
            R.string.tutorial_role_organizer,
            R.string.tutorial_organizer_missions_title,
            R.string.tutorial_organizer_missions,
            R.array.tutorial_organizer_missions_steps,
            organizerMissionsSteps,
        ),
        TutorialPage(
            R.string.tutorial_role_organizer,
            R.string.tutorial_organizer_schedule_title,
            R.string.tutorial_organizer_schedule,
            R.array.tutorial_organizer_schedule_steps,
            organizerScheduleSteps,
        ),
        TutorialPage(
            R.string.tutorial_role_organizer,
            R.string.tutorial_organizer_day_title,
            R.string.tutorial_organizer_day,
            R.array.tutorial_organizer_day_steps,
            organizerDaySteps,
        ),
        TutorialPage(
            R.string.tutorial_role_organizer,
            R.string.tutorial_organizer_chat_title,
            R.string.tutorial_organizer_chat,
            R.array.tutorial_organizer_chat_steps,
            organizerChatSteps,
        ),
    )
