// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.block

import java.time.Instant

/**
 * Someone a user blocked, as [BlockRepository.blocked] lists them. The model stays free of Firebase
 * types so it can be used by ViewModels and tested without a backend. The user who blocked them is
 * not repeated here: it is the one whose list was read.
 *
 * @property userId the uid of the person blocked. The screen shows their name through the public
 *   profiles, so a renamed user never shows up under an old name.
 * @property blockedAt when the backend recorded the block. For a block not confirmed yet, typically
 *   made offline, it is an estimate.
 */
data class BlockedUser(val userId: String, val blockedAt: Instant) {

  internal companion object {
    /**
     * The order of [BlockRepository.blocked]: the most recent block first, then by uid, so two
     * blocks of the same instant always come in the same order.
     */
    val MOST_RECENT_FIRST: Comparator<BlockedUser> =
        compareByDescending<BlockedUser> { it.blockedAt }.thenBy { it.userId }
  }
}
