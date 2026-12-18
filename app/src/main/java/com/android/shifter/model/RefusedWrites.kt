// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * A write that may be refused after the user was shown it done: one that answered [Saved.pending]
 * (#1058), or one that never waits for the server, shown at once and rolled back by a refusal
 * (#1106).
 */
enum class WriteKind {
  MISSION_CREATED,
  MISSION_COMPLETED,
  TEAM_CREATED,
  TEAM_UPDATED,
  SLOT_CLOSED,
  USER_BLOCKED,
  USER_UNBLOCKED,
  MESSAGE_REPORTED,
  REPORTS_HANDLED,
  MESSAGE_REMOVED,

  /**
   * A volunteer's own automatic check-in, which the app tries again while they are still in the
   * slot and the zone (#1106).
   */
  SELF_CHECK_IN,

  /** A volunteer checked in by hand, as their manager or the organizer (#391). */
  MANUAL_CHECK_IN,
}

/**
 * A write the backend refused after it was reported [Saved.pending], kept on the phone (#1058).
 *
 * @property kind which change it was.
 * @property label what the user calls what it changed, such as a mission's title or a team's name,
 *   so the message says which one; null when the repository does not have it. It is personal data:
 *   shown to the user who wrote it, never logged.
 */
data class RefusedWrite(val kind: WriteKind, val label: String? = null)

/**
 * A refused [write] the user is being told about. [number] counts the ones told before it, so the
 * same write refused twice in a row is still told twice, as two different refusals. The state the
 * screens read: kept here, next to [RefusedWrite], so the ViewModel that exposes it and the
 * component that shows it both depend on the model rather than on each other.
 */
data class ShownRefusal(val write: RefusedWrite, val number: Int)

/**
 * The writes the backend refused after they were reported [Saved.pending], until the user has been
 * told (#1058). One instance for the process, filled by the repositories and read by the screen
 * that tells the user. Plain Kotlin, with no backend, so a ViewModel may depend on it, and safe to
 * call from any thread.
 *
 * A list rather than a one-off event: a refusal can come while no screen is shown, the app in the
 * background say, and is told once the user comes back. It is kept in memory only: a write still
 * queued when the process dies goes out at the next launch, and its refusal then is not observed.
 */
class RefusedWrites {

  private val writes = MutableStateFlow<List<RefusedWrite>>(emptyList())

  /** The writes refused and not told yet, oldest first. */
  val refused: StateFlow<List<RefusedWrite>> = writes.asStateFlow()

  /** Adds [write], refused by the backend. */
  fun report(write: RefusedWrite) {
    writes.update { it + write }
  }

  /**
   * Removes [write] once the user has been told, the oldest one when the same was refused twice.
   */
  fun dismiss(write: RefusedWrite) {
    writes.update { it - write }
  }

  /**
   * Forgets every write not told yet, once the user is signed out, so the next account to sign in
   * on the phone is never told about the previous one's.
   */
  fun clear() {
    writes.value = emptyList()
  }
}
