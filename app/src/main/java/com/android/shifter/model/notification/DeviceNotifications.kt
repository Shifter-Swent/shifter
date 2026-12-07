// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.notification

import android.annotation.SuppressLint
import android.content.Context
import com.swent.shifter.model.RepositoryProvider
import com.swent.shifter.model.RepositoryProviderFactory
import java.time.Clock
import java.time.Duration

/**
 * The notifications of this phone: the [engine] built from [repositories] and the Android notifier,
 * stores and texts, with the checks the app has. Use [of], so the app and the background runs share
 * one engine, whose runs never overlap.
 */
class DeviceNotifications(context: Context, repositories: RepositoryProvider) {

  /** The application's, so a caller passing an Activity never keeps it in memory. */
  private val context: Context = context.applicationContext

  private val texts = AndroidNotificationTexts(this.context)

  /** What the [engine] shows with, cleared on sign-out. */
  val notifier: Notifier = AndroidNotifier(this.context)

  val engine =
      NotificationEngine(
          inbox = repositories.notificationInbox,
          preferences = repositories.notificationPreferences,
          users = repositories.userRepository,
          formats =
              listOf(
                  MissionAssignedFormat(),
                  MissionChangedFormat(),
                  TeamChangedFormat(),
                  AnnouncementFormat(),
                  ApplicationDecidedFormat(),
                  NewApplicationFormat(),
              ),
          checks =
              listOf(
                  OpenSpots(repositories.eventRepository, repositories.missionRepository, texts),
                  MissedCheckIn(
                      repositories.membershipRequestRepository,
                      repositories.eventRepository,
                      repositories.teamRepository,
                      repositories.missionRepository,
                      repositories.checkInRepository,
                      repositories.userRepository,
                      texts,
                      WorkManagerNotificationScheduler(this.context, Clock.systemUTC()),
                  ),
              ),
          notifier = notifier,
          shownItems = { userId -> SharedPreferencesShownItems(this.context, userId) },
          seenStore = { userId, kind -> SharedPreferencesSeenStore(this.context, userId, kind) },
          texts = texts,
      )

  /**
   * When the app open last ran the whole [engine]: every 5 minutes, since the checks read every
   * event of an organizer, for the whole process.
   */
  val wholeRuns = PeriodicRuns(Duration.ofMinutes(5))

  companion object {
    // Holds the application's context only, which lives as long as the process: no Activity leaks.
    @SuppressLint("StaticFieldLeak") @Volatile private var process: DeviceNotifications? = null

    /** The one of this process, built from the production repositories at the first call. */
    fun of(context: Context): DeviceNotifications =
        process
            ?: synchronized(this) {
              process
                  ?: DeviceNotifications(context, RepositoryProviderFactory.production(context))
                      .also { process = it }
            }
  }
}
