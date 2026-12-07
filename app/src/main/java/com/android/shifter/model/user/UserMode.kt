// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.user

import androidx.annotation.Keep

/**
 * How a user uses Shifter: saved at their first sign-in, from the sign-in screen used, and changed
 * in Settings. Stored by name in [User.mode].
 *
 * Kept from minification, as an argument of the `AcceptingTerms` route: its serializer must not be
 * obfuscated in release builds.
 */
@Keep
enum class UserMode {
  /** Joins events and works their missions. */
  VOLUNTEER,

  /** Creates and runs events. */
  ORGANIZER,
}
