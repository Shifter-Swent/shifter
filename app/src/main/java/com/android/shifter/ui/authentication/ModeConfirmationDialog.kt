// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.authentication

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.shifter.R
import com.swent.shifter.model.user.UserMode

/**
 * Asks a new user to confirm [mode] before their profile is created with it, saying what the mode
 * gives and that Settings changes it later. Stateless: [onConfirm] and [onDismiss] only report the
 * choice.
 */
@Composable
fun ModeConfirmationDialog(mode: UserMode, onConfirm: () -> Unit, onDismiss: () -> Unit) {
  AlertDialog(
      onDismissRequest = onDismiss,
      title = {
        Text(
            stringResource(
                when (mode) {
                  UserMode.VOLUNTEER -> R.string.choose_mode_confirm_volunteer_title
                  UserMode.ORGANIZER -> R.string.choose_mode_confirm_organizer_title
                }
            )
        )
      },
      text = {
        // Scrolls when it does not fit, in landscape on a small phone.
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
          WhatTheModeGives(mode)
          CanBeChangedNote()
        }
      },
      confirmButton = {
        TextButton(onClick = onConfirm, modifier = Modifier.testTag(ChooseModeTestTags.CONFIRM)) {
          Text(stringResource(R.string.choose_mode_confirm))
        }
      },
      dismissButton = {
        TextButton(onClick = onDismiss, modifier = Modifier.testTag(ChooseModeTestTags.CANCEL)) {
          Text(stringResource(R.string.choose_mode_cancel))
        }
      },
      modifier = Modifier.testTag(ChooseModeTestTags.CONFIRM_DIALOG),
  )
}

/** One thing a mode lets its user do: the [text] shown next to its [icon]. */
private data class Benefit(val icon: ImageVector, @StringRes val text: Int)

/** What a mode lets its user do, one line each, in the order of the Figma. */
private fun benefitsOf(mode: UserMode): List<Benefit> =
    when (mode) {
      UserMode.VOLUNTEER ->
          listOf(
              Benefit(Icons.Filled.Person, R.string.choose_mode_confirm_volunteer_join),
              Benefit(Icons.AutoMirrored.Filled.List, R.string.choose_mode_confirm_volunteer_apply),
              Benefit(Icons.Filled.LocationOn, R.string.choose_mode_confirm_volunteer_missions),
          )
      UserMode.ORGANIZER ->
          listOf(
              Benefit(Icons.Filled.Person, R.string.choose_mode_confirm_organizer_create),
              Benefit(
                  Icons.AutoMirrored.Filled.List,
                  R.string.choose_mode_confirm_organizer_review,
              ),
              Benefit(Icons.Filled.LocationOn, R.string.choose_mode_confirm_organizer_plan),
          )
    }

/** Lists what [mode] gives, under "As a volunteer, you:" or "As an organizer, you:". */
@Composable
private fun WhatTheModeGives(mode: UserMode) {
  val colors = MaterialTheme.colorScheme
  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Text(
        stringResource(
            when (mode) {
              UserMode.VOLUNTEER -> R.string.choose_mode_confirm_volunteer_intro
              UserMode.ORGANIZER -> R.string.choose_mode_confirm_organizer_intro
            }
        ),
        color = colors.onSurfaceVariant,
        fontSize = 14.sp,
    )
    benefitsOf(mode).forEach { (icon, text) ->
      Row(
          horizontalArrangement = Arrangement.spacedBy(10.dp),
          verticalAlignment = Alignment.CenterVertically,
      ) {
        Icon(
            icon,
            contentDescription = null,
            tint = colors.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
        Text(stringResource(text), color = colors.onSurface, fontSize = 14.sp)
      }
    }
  }
}

/** Says the mode is not final: Settings changes it any time. */
@Composable
private fun CanBeChangedNote() {
  val colors = MaterialTheme.colorScheme
  Row(
      modifier =
          Modifier.fillMaxWidth()
              .background(colors.surfaceVariant, RoundedCornerShape(8.dp))
              .padding(horizontal = 12.dp, vertical = 10.dp),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
        Icons.Filled.ChatBubble,
        contentDescription = null,
        tint = colors.onSurfaceVariant,
        modifier = Modifier.size(16.dp),
    )
    Text(
        stringResource(R.string.choose_mode_confirm_can_change),
        color = colors.onSurfaceVariant,
        fontSize = 12.sp,
    )
  }
}
