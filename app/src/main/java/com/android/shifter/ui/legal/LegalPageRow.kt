// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.legal

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.shifter.R
import com.swent.shifter.ui.components.showFailure
import com.swent.shifter.ui.theme.shifterColors
import kotlinx.coroutines.launch

/**
 * Figma "Grouped links" row: the icon of [page], its title and summary, and the "opens outside"
 * icon. A tap opens the page in the browser; without an app to open it, the Snackbar of
 * [snackbarHostState], the one of the screen's `Scaffold`, says so rather than crashing.
 *
 * The row says it itself rather than through a callback: the failure is the row's own, no ViewModel
 * keeps it, and each screen that shows the row only has to pass its host.
 */
@Composable
fun LegalPageRow(
    page: LegalPage,
    snackbarHostState: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
  val uriHandler = LocalUriHandler.current
  val scope = rememberCoroutineScope()
  val cannotOpen = stringResource(R.string.legal_cannot_open)
  Row(
      modifier =
          modifier
              .fillMaxWidth()
              // TalkBack says where the tap leads, after the title and the summary.
              .clickable(
                  role = Role.Button,
                  onClickLabel = stringResource(R.string.legal_opens_in_browser),
              ) {
                val sayItCannotOpen = { scope.launch { snackbarHostState.showFailure(cannotOpen) } }
                try {
                  uriHandler.openUri(page.url)
                } catch (_: IllegalArgumentException) {
                  // AndroidUriHandler reports a link no app can open this way.
                  sayItCannotOpen()
                } catch (_: SecurityException) {
                  // A work profile or a device policy can forbid opening the browser.
                  sayItCannotOpen()
                }
              }
              .padding(horizontal = 16.dp, vertical = 14.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
        modifier =
            Modifier.size(32.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.shifterColors.locationIconBackground),
        contentAlignment = Alignment.Center,
    ) {
      Icon(
          imageVector = page.icon,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(18.dp),
      )
    }
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
      Text(
          text = stringResource(page.title),
          color = MaterialTheme.colorScheme.onSurface,
          fontSize = 13.sp,
          lineHeight = 18.sp,
          fontWeight = FontWeight.SemiBold,
      )
      Text(
          text = stringResource(page.summary),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          fontSize = 11.sp,
          lineHeight = 15.sp,
      )
    }
    Icon(
        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
        // Said by the row's click label instead.
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(18.dp),
    )
  }
}
