// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

/**
 * An action that failed, kept in a UI state until the screen has said it in a [FailureSnackbar],
 * with the [target] a Retry needs, e.g. the id of the event whose withdrawal failed, or `Unit` when
 * there is none.
 *
 * Not a data class on purpose: two failures are equal only when they are the same instance, so the
 * same action failing again, even right after a Retry and with the same target, is a new failure
 * that is said again.
 *
 * @property retryable whether trying again can help, as after a network or server failure: a
 *   refusal, such as one of the security rules, fails the same way again, so its Snackbar offers no
 *   Retry.
 */
class ActionFailure<out T : Any>(val target: T, val retryable: Boolean = true)
