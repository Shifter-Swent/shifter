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
