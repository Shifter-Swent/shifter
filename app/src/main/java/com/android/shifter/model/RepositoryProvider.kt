// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model

import com.swent.shifter.model.authentication.AuthRepository
import com.swent.shifter.model.block.BlockRepository
import com.swent.shifter.model.chat.ChatRepository
import com.swent.shifter.model.chat.ReadMarkerRepository
import com.swent.shifter.model.checkin.CheckInRepository
import com.swent.shifter.model.event.EventCoverRepository
import com.swent.shifter.model.event.EventRepository
import com.swent.shifter.model.location.LiveLocationRepository
import com.swent.shifter.model.location.LocalSharingConsent
import com.swent.shifter.model.membership.MembershipRequestRepository
import com.swent.shifter.model.mission.AssigneeCandidates
import com.swent.shifter.model.mission.MissionRepository
import com.swent.shifter.model.network.Connectivity
import com.swent.shifter.model.notification.NotificationInbox
import com.swent.shifter.model.notification.NotificationPreferences
import com.swent.shifter.model.report.ReportRepository
import com.swent.shifter.model.shift.ShiftRepository
import com.swent.shifter.model.sync.PendingWrites
import com.swent.shifter.model.sync.SyncTimeRepository
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.theme.ThemeRepository
import com.swent.shifter.model.time.DeviceMinuteClock
import com.swent.shifter.model.time.MinuteClock
import com.swent.shifter.model.user.AccountDeletion
import com.swent.shifter.model.user.AccountLocalData
import com.swent.shifter.model.user.UserRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * The repositories the app is built from, held in one immutable container.
 *
 * It stores repository interfaces only and names no backend, so it needs no Firebase:
 * [RepositoryProviderFactory] fills it with the Firestore repositories in production, and a test
 * fills it with fakes.
 *
 * It is a source of dependencies, not a service locator. ViewModels depend on the individual
 * repositories they need, never on this container: whoever builds a ViewModel takes those
 * repositories out and passes them to its constructor, so a ViewModel cannot reach the repositories
 * that are none of its business and a unit test builds it from fakes alone.
 *
 * A data class, so a test swaps one repository with [copy] and keeps every other, even one added
 * later. [copy] keeps [notificationPreferences] as it was: one that swaps [userRepository] passes
 * it again.
 */
data class RepositoryProvider(
    val authRepository: AuthRepository,
    val eventRepository: EventRepository,
    val userRepository: UserRepository,
    val membershipRequestRepository: MembershipRequestRepository,
    val missionRepository: MissionRepository,
    val teamRepository: TeamRepository,
    val checkInRepository: CheckInRepository,
    val chatRepository: ChatRepository,
    val liveLocationRepository: LiveLocationRepository,
    /** Each user's notification inbox, read and emptied by the notification engine (#614). */
    val notificationInbox: NotificationInbox,
    val shiftRepository: ShiftRepository,
    /** The people each user blocked, whose messages the chat hides from them (#692, #693). */
    val blockRepository: BlockRepository,
    /** The reports of each event, made from the chat and handled by its organizer (#692). */
    val reportRepository: ReportRepository,
    /** How far each user has read each chat channel, kept on the phone rather than in Firestore. */
    val readMarkerRepository: ReadMarkerRepository,
    /** What this phone keeps for the signed-in account, and the deletion it may still owe. */
    val accountLocalData: AccountLocalData,
    /** The cover photos of the events, kept in Firestore (#1011) and chosen at creation (#921). */
    val eventCoverRepository: EventCoverRepository,
    /**
     * When each user's data was last synced, kept on the phone so an offline screen can say how old
     * it is (#1055).
     */
    val syncTimeRepository: SyncTimeRepository,
    /** The theme chosen on this phone, which the application root and Settings both follow. */
    val themeRepository: ThemeRepository,
    /**
     * Who may be assigned to a mission, for the Assign dialog, the mission form and the Overview
     * (#1164). Built from the repositories above by [RepositoryProviderFactory], once for the app.
     */
    val assigneeCandidates: AssigneeCandidates,
    /**
     * The volunteer's just-made location-sharing decision, shared between Settings and the
     * foreground publisher so turning sharing off stops GPS at once (#377). In memory, not a
     * backend, so it is held here with a default rather than built by [RepositoryProviderFactory].
     */
    val localSharingConsent: LocalSharingConsent = LocalSharingConsent(),
    /**
     * The writes kept on the phone that the backend refused later, until the user is told (#1058).
     * In memory, like [localSharingConsent]: [RepositoryProviderFactory] gives the same instance to
     * the repositories that fill it, and a test passes its own to check what was reported.
     */
    val refusedWrites: RefusedWrites = RefusedWrites(),
    /**
     * Whether the phone is known to be offline (#992): the repositories that wait for the backend
     * answer at once with it, and the People screen says at once that an action needs a connection
     * (#1107). [RepositoryProviderFactory] reads the device; by default nothing is known, so every
     * action is tried as before.
     */
    val connectivity: Connectivity = Connectivity.UNKNOWN,
    /**
     * Whether the changes made on this phone still wait to be sent (#1109). Read from Firestore's
     * own queue by [RepositoryProviderFactory]; by default nothing ever waits, so a test that does
     * not look at it needs no fake.
     */
    val pendingWrites: PendingWrites = PendingWrites.NONE,
    /**
     * The one clock the screens follow, so they share a single minute timer (#518). It reads the
     * device and starts ticking only while collected, so it is held here with a default, like
     * [localSharingConsent]; a test passes a fake to move time by hand.
     */
    val minuteClock: MinuteClock =
        DeviceMinuteClock(CoroutineScope(SupervisorJob() + Dispatchers.Default)),
    /**
     * The kinds of notifications each user turned off, read by the notification engine (#614). The
     * choices live on the profile, so they are read from [userRepository] rather than built by
     * [RepositoryProviderFactory].
     */
    val notificationPreferences: NotificationPreferences = NotificationPreferences { userId ->
      userRepository.observeDisabledNotifications(userId)
    },
) {
  /**
   * Deletes everything of an account the client can reach, in the order the rules need. Built from
   * the repositories above, so no caller can wire it with a different set.
   */
  val accountDeletion: AccountDeletion =
      AccountDeletion(
          userRepository,
          eventRepository,
          membershipRequestRepository,
          missionRepository,
          notificationInbox,
          blockRepository,
          eventCoverRepository,
      )
}
