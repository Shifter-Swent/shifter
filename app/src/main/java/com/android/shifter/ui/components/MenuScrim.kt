// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

// The dimming of Material's scrims, under a menu that opens from the top bar.
private const val ScrimAlpha = 0.32f

/**
 * The veil dimming the screen under a menu of the [ShifterTopBar] while it is [visible], calling
 * [onClose] when tapped, read out as [closeLabel].
 */
@Composable
fun MenuScrim(
    visible: Boolean,
    onClose: () -> Unit,
    closeLabel: String,
    modifier: Modifier = Modifier,
) {
  AnimatedVisibility(visible = visible, enter = fadeIn(), exit = fadeOut()) {
    Box(
        modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = ScrimAlpha))
            .semantics { contentDescription = closeLabel }
            // No ripple: the whole screen would flash.
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClose,
            )
    )
  }
}
