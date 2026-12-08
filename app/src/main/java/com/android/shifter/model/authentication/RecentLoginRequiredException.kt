// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.model.authentication

/**
 * [AuthRepository.deleteAccount] was refused because the account's last authentication is too old.
 * The caller authenticates the same account again and calls it once more; every other failure is
 * tried again as it is, without asking the user for a credential.
 */
class RecentLoginRequiredException(cause: Throwable? = null) :
    Exception("Deleting the account needs a recent authentication", cause)
