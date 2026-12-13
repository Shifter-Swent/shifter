// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.notification

import java.time.Instant
import kotlinx.coroutines.CancellationException

/**
 * A notification nobody writes, computed on the phone from the current time: a missed check-in, or
 * open spots before a mission. It reads what it needs from the repositories it is built with.
 */
interface TimedCheck {

  /** The kind it shows, one without [NotificationKind.inInbox]. */
  val kind: NotificationKind

  /**
   * What to show to [userId] at [now]. It skips the keys [seen] already shown and marks the ones it
   * returns, so a check that runs every minute shows each notification once, and forgets a key
   * whose situation is over, so it can be shown again if it comes back. It may ask a
   * [NotificationScheduler] to run again when its next notification is due.
   *
   * A check that cannot read a part of what it covers, such as one event among several, may skip
   * that part and throw a [PartialCheckException] with what it built from the rest, marked: one
   * unreadable part then never stops the others.
   */
  suspend fun run(userId: String, now: Instant, seen: SeenStore): List<AppNotification>
}

/**
 * Thrown by a [TimedCheck] that skipped a part it could not read: the [NotificationEngine] shows
 * [notifications], built from the rest, keeps their marks, then throws [cause], so the failure is
 * still reported.
 */
class PartialCheckException(
    val notifications: List<AppNotification>,
    override val cause: Exception,
) : Exception(cause.message, cause)

/**
 * The parts a [TimedCheck] skipped because it could not read them, such as one event among several:
 * the check goes on with the others, marks what it built, then reports every failure at once.
 */
internal class SkippedParts {

  private val failures = mutableListOf<Exception>()

  /**
   * What [read] returns, or null when it fails, the failure being kept for [throwIfAny]: one part
   * that fails never stops the others. A cancellation is not a failure of the part, so it goes
   * through.
   */
  suspend fun <T> orSkip(read: suspend () -> T): T? =
      try {
        read()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        failures += e
        null
      }

  /**
   * Throws a [PartialCheckException] with [shown] when a part was skipped, its cause the first
   * failure, with the others suppressed in it, so the log shows them all. To call once [shown] is
   * marked, or the next run would show it again.
   */
  fun throwIfAny(shown: List<AppNotification>) {
    val first = failures.firstOrNull() ?: return
    failures.drop(1).forEach(first::addSuppressed)
    throw PartialCheckException(shown, first)
  }
}

/**
 * The [AppNotification.key]s a [TimedCheck] already showed, kept on the phone for one user and one
 * [TimedCheck.kind], since a key is only unique within its kind.
 */
interface SeenStore {

  /** Whether [key] was shown and not forgotten since. */
  fun wasShown(key: String): Boolean

  /** Remembers that [key] was shown. */
  fun markShown(key: String)

  /**
   * Forgets [key], once what it is about is over: a mission full again, or ended. A key whose
   * mission vanished before that stays, which only costs its room.
   */
  fun forget(key: String)
}

/** Runs the notification checks again at a given time, even if the app is closed by then. */
fun interface NotificationScheduler {

  /**
   * Checks the notifications again at [time], or as soon as possible if it has passed. Each
   * distinct time gets its own run, so asking for a later one never drops an earlier one; asking
   * again for a time still to come adds none, so a check may ask on each of its runs. One run
   * handles everything due by then, whoever asked for it.
   *
   * A check asks only for times to come: a run done no longer counts as planned, so asking again
   * for a time passed starts one more run each time.
   */
  fun checkAt(time: Instant)
}
