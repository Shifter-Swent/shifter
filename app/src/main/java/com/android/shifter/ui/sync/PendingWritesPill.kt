// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.sync

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.shifter.R
import com.swent.shifter.ui.theme.shifterColors

/** The test tags of [PendingWritesPill]. */
object PendingWritesTestTags {
  const val PILL = "PendingWritesPill"
}

/**
 * What the pill says about the changes made on this phone, provided once at the root of the app
 * from [PendingWritesViewModel], so the bar of every event's tabs reads it without each screen
 * passing it on, as [com.swent.shifter.ui.location.LocalLocationSharing] does for the top bars.
 */
val LocalPendingWrites = compositionLocalOf { PendingWritesStatus.NONE }

// Critically damped, so it settles without bouncing: a status, not something thrown.
private fun <T> settle() = spring<T>(dampingRatio = 1f, stiffness = Spring.StiffnessMediumLow)

// The fraction of its own height it rises by, out of the navigation bar under it.
private const val RISE = 4

private const val SMALLER = 0.96f

/**
 * Says in words that what this phone keeps waits to sync, then that it synced (#1109), above the
 * navigation bar of an event's tabs. It names no change of the user's: Firestore's queue also holds
 * the shared live location, sent without the user doing anything. It is not a button: nothing is to
 * be done, the app sends them on its own.
 *
 * It rises out of the bar under it and sinks back into it the same way, on a spring without bounce,
 * and changes its words in place when [status] goes from waiting to sent. A screen reader announces
 * it politely each time it appears or changes. Nothing shows for [PendingWritesStatus.NONE].
 */
@Composable
fun PendingWritesPill(status: PendingWritesStatus, modifier: Modifier = Modifier) {
  // What it said last, kept while it leaves so it does not go blank on its way out. Saved once the
  // composition is applied rather than during it, and only read once [status] is NONE.
  val lastShown = remember { mutableStateOf(PendingWritesStatus.WAITING) }
  SideEffect { if (status != PendingWritesStatus.NONE) lastShown.value = status }
  AnimatedVisibility(
      visible = status != PendingWritesStatus.NONE,
      modifier = modifier,
      enter =
          fadeIn(settle()) +
              slideInVertically(settle()) { it / RISE } +
              scaleIn(settle(), initialScale = SMALLER),
      exit =
          fadeOut(settle()) +
              slideOutVertically(settle()) { it / RISE } +
              scaleOut(settle(), targetScale = SMALLER),
  ) {
    Pill(if (status != PendingWritesStatus.NONE) status else lastShown.value)
  }
}

@Composable
private fun Pill(status: PendingWritesStatus) {
  val colors = MaterialTheme.colorScheme
  Surface(
      modifier =
          // Read as one phrase, announced politely each time it appears or changes.
          Modifier.testTag(PendingWritesTestTags.PILL).semantics(mergeDescendants = true) {
            liveRegion = LiveRegionMode.Polite
          },
      shape = RoundedCornerShape(16.dp),
      // A lighter material than the bar under it: smaller, and less important.
      color = colors.surfaceContainer.copy(alpha = 0.9f),
      border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.6f)),
      shadowElevation = 2.dp,
  ) {
    Crossfade(targetState = status, animationSpec = settle(), label = "pending writes") { shown ->
      val sent = shown == PendingWritesStatus.SENT
      Row(
          modifier = Modifier.padding(start = 12.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalAlignment = Alignment.CenterVertically,
      ) {
        Icon(
            if (sent) Icons.Outlined.CloudDone else Icons.Outlined.CloudUpload,
            // The words say it: the icon only repeats them.
            contentDescription = null,
            tint = if (sent) MaterialTheme.shifterColors.success else colors.onSurface,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text =
                stringResource(if (sent) R.string.pending_writes_sent else R.string.pending_writes),
            style = MaterialTheme.typography.labelMedium,
            // Full contrast and a little heavier, to stay legible over what scrolls behind it.
            color = colors.onSurface,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.2.sp,
            textAlign = TextAlign.Center,
            maxLines = 2,
        )
      }
    }
  }
}
