// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.network

/**
 * Whether the phone is known to be offline, behind an interface so the repositories can be tested
 * without a device (#992).
 *
 * Only a sure "offline" counts: a phone on a network that does not reach the backend is not known
 * to be offline, and its writes wait for the backend as before.
 */
fun interface Connectivity {

  /** Whether the phone has no network that can reach the internet right now. */
  fun isKnownOffline(): Boolean

  companion object {
    /** Never known to be offline: every write waits for the backend, as before #992. */
    val UNKNOWN = Connectivity { false }
  }
}
