// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.legal

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Article
import androidx.compose.material.icons.filled.Lock
import androidx.compose.ui.graphics.vector.ImageVector
import com.swent.shifter.R

/**
 * The texts a user accepts before using Shifter (#684), published as public web pages (#682) so
 * they can be read without the app, as Google Play requires for the privacy policy.
 *
 * The English pages are the ones that apply; the French ones say so at their top.
 */
enum class LegalPage(
    val url: String,
    @StringRes val title: Int,
    @StringRes val summary: Int,
    val icon: ImageVector,
) {
  PRIVACY_POLICY(
      url = "$SITE/privacy.html",
      title = R.string.legal_privacy_policy,
      summary = R.string.legal_privacy_policy_summary,
      icon = Icons.Filled.Lock,
  ),
  TERMS_OF_USE(
      url = "$SITE/terms.html",
      title = R.string.legal_terms_of_use,
      summary = R.string.legal_terms_of_use_summary,
      icon = Icons.AutoMirrored.Filled.Article,
  ),
}

/** Where `site/` is published by the Pages workflow. */
private const val SITE = "https://shifter-swent.github.io/shifter"
