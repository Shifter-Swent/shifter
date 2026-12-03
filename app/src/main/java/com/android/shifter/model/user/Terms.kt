// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.user

/**
 * The version of the terms of use and the privacy policy a user must have accepted
 * ([User.acceptedTermsVersion]): the newer of the versions written at the top of `site/terms.html`
 * and `site/privacy.html`. One version for both texts, so a change to either asks again.
 *
 * Change it in the same PR as the page whose version changes; `TermsTest` fails until then.
 */
const val CURRENT_TERMS_VERSION = "2026-12"

/**
 * Whether this profile accepted [CURRENT_TERMS_VERSION] or a newer one. Versions are year-month, so
 * comparing the strings compares the dates: a version accepted in a newer app, on another device,
 * is not asked again here. A profile without any, from before the terms were stored, has not.
 */
fun User.hasAcceptedCurrentTerms(): Boolean =
    acceptedTermsVersion?.let { it >= CURRENT_TERMS_VERSION } == true
