// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model

/**
 * What a repository wrote, and whether the backend has confirmed it yet (#181).
 *
 * Offline, a write is kept on the phone and sent once the connection is back: it is then saved, not
 * failed, and the caller treats it as done while saying it is waiting to synchronize. A write the
 * backend refuses on reconnection is rolled back from the phone's cache by the backend's SDK, and
 * reported to [RefusedWrites] so the user learns it was not saved (#1058).
 *
 * @property value what was written, as stored. For a mission, [pending] is the write's own answer,
 *   given once to the caller that made it, while `Mission.pending` is what a listener sees of the
 *   same document: true from that write until the backend confirms it, then false.
 * @property pending whether the backend has not confirmed the write yet, e.g. offline: it is kept
 *   on the phone and goes out once the connection is back.
 */
data class Saved<T>(val value: T, val pending: Boolean = false)
