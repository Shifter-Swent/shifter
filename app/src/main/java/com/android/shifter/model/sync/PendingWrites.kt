// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.sync

/**
 * Tells whether the changes made on this phone still wait to be sent to the backend (#1109), so the
 * app can show that they are kept and will be sent once back online. Every write counts, the ones
 * the app makes on its own too, such as the shared live location.
 */
fun interface PendingWrites {

  /**
   * Suspends until every write queued on this phone when it is called is acknowledged by the
   * backend, and returns at once when none is queued. A write the backend refuses counts as
   * acknowledged: its refusal is told through [com.swent.shifter.model.RefusedWrites] (#1058).
   *
   * @return true once those writes are acknowledged, false when the wait was given up before, as
   *   when the signed-in user changes: whether they were sent is then unknown.
   */
  suspend fun awaitSent(): Boolean

  companion object {
    /** Nothing ever waits: the default of a provider built without a backend, as in tests. */
    val NONE = PendingWrites { true }
  }
}
