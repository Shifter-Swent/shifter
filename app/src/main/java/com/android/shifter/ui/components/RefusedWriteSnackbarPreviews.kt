// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.swent.shifter.R
import com.swent.shifter.ui.theme.ShifterTheme

/**
 * The message of a refused mission, as [RefusedWriteSnackbar] shows it. The snackbar itself is only
 * shown once launched, which a preview does not do, so this draws the same Snackbar.
 */
@Preview
@Composable
private fun RefusedWriteSnackbarPreview() {
  ShifterTheme {
    Snackbar(
        action = {
          TextButton(onClick = {}) { Text(stringResource(R.string.refused_write_dismiss)) }
        }
    ) {
      Text(stringResource(R.string.refused_write_mission_created, "Set up the stands"))
    }
  }
}
