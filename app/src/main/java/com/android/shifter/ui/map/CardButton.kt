// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The full-width primary button of a card over the map, such as a mission's Directions or a
 * person's Contact: its [text] after a decorative [icon], read out as [description], which names
 * what it acts on. Not the app's `PrimaryButton`, which is taller and rounder for a screen's main
 * action than a button inside a card.
 */
@Composable
internal fun CardButton(
    text: String,
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
  Button(
      onClick = onClick,
      shape = RoundedCornerShape(14.dp),
      contentPadding = PaddingValues(horizontal = 16.dp),
      modifier =
          modifier.fillMaxWidth().height(48.dp).semantics { contentDescription = description },
  ) {
    Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(18.dp))
    Spacer(Modifier.width(8.dp))
    Text(text = text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
  }
}
