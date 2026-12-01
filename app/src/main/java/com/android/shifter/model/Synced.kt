// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model

/**
 * What a repository following the backend last read, and where it came from.
 *
 * @property value what was read.
 * @property fromCache whether it comes from the phone's cache because the backend has not answered
 *   yet, e.g. offline or just after the app comes back from the background: it may then be out of
 *   date, or miss what was never read on this phone, until a value that is not from the cache
 *   comes.
 */
data class Synced<T>(val value: T, val fromCache: Boolean = false)
