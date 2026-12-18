// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.model

import android.content.Context
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.firestore
import com.swent.shifter.model.authentication.AuthRepositoryFirebase
import com.swent.shifter.model.authentication.FirestoreSessionWrites
import com.swent.shifter.model.block.FirestoreBlockRepository
import com.swent.shifter.model.chat.DataStoreReadMarkerRepository
import com.swent.shifter.model.chat.FirestoreChatRepository
import com.swent.shifter.model.chat.ReadMarkerRepository
import com.swent.shifter.model.checkin.FirestoreCheckInRepository
import com.swent.shifter.model.event.FirestoreEventCoverRepository
import com.swent.shifter.model.event.FirestoreEventRepository
import com.swent.shifter.model.location.FirestoreLiveLocationRepository
import com.swent.shifter.model.membership.MembershipRequestRepositoryFirestore
import com.swent.shifter.model.mission.FirestoreMissionRepository
import com.swent.shifter.model.mission.RepositoryAssigneeCandidates
import com.swent.shifter.model.network.AndroidConnectivity
import com.swent.shifter.model.network.Connectivity
import com.swent.shifter.model.notification.DeviceNotifications
import com.swent.shifter.model.notification.FirestoreNotificationInbox
import com.swent.shifter.model.report.FirestoreReportRepository
import com.swent.shifter.model.shift.FirestoreShiftRepository
import com.swent.shifter.model.sync.DataStoreSyncTimeRepository
import com.swent.shifter.model.sync.FirestorePendingWrites
import com.swent.shifter.model.sync.SyncTimeRepository
import com.swent.shifter.model.team.FirestoreTeamRepository
import com.swent.shifter.model.theme.SharedPreferencesThemeRepository
import com.swent.shifter.model.theme.ThemeRepository
import com.swent.shifter.model.user.AccountLocalData
import com.swent.shifter.model.user.AndroidAccountLocalData
import com.swent.shifter.model.user.FirestoreCacheCleanup
import com.swent.shifter.model.user.UserRepositoryFirestore
import kotlinx.coroutines.runBlocking

/**
 * Builds the [RepositoryProvider] the app runs on.
 *
 * Production repository construction is centralized here, which is what keeps [RepositoryProvider]
 * a plain holder of interfaces that a test can fill with fakes.
 */
object RepositoryProviderFactory {

  @Volatile private var process: RepositoryProvider? = null

  /**
   * The container the production app is built from: one instance for the whole process, created on
   * first call and backed by the default `Firebase.firestore` and `Firebase.auth`, and by the files
   * of [context]'s application for what is kept on the phone.
   *
   * Only `MainActivity`, `DeviceNotifications` and the notification worker read it:
   * `ShifterNavHost` takes its [RepositoryProvider] as a required parameter with no default, so
   * instrumented tests pass `create(FirestoreEmulator.firestore, AuthEmulator.auth,
   * TestReadMarkers.freshRepository(), TestAccountLocalData(), TestSyncTimes.freshRepository(),
   * TestThemes.freshRepository())` and cannot reach production by forgetting it, nor the read
   * markers, sync times or theme of the app. Tests that launch `MainActivity` itself must
   * initialize the emulator instances before the activity starts. Otherwise this one initializes
   * the shared Firestore instance against the production backend, and every later `useEmulator`
   * call in the same process throws. The notification worker reads it too, every 15 minutes once
   * `MainActivity` has scheduled it: on an AVD kept between two local runs, a run due at the start
   * of the process can read it before the tests point it at the emulators.
   *
   * Before any repository gets Firestore, the cache a deleted account left is cleared when that is
   * safe ([FirestoreCacheCleanup]), which may terminate the default instance and use a new one.
   */
  fun production(context: Context): RepositoryProvider =
      process
          ?: synchronized(this) {
            process
                ?: context.applicationContext
                    .let { app ->
                      val markers = DataStoreReadMarkerRepository.of(app)
                      val syncTimes = DataStoreSyncTimeRepository.of(app)
                      // Before the cleanup, so Firestore starts with the account restored here.
                      val auth = Firebase.auth
                      val localData =
                          AndroidAccountLocalData(app, markers, syncTimes) { uid, cleanup ->
                            DeviceNotifications.of(app).engine.forget(uid, cleanup)
                          }
                      create(
                          firestoreAfterCleanup(localData),
                          auth,
                          markers,
                          localData,
                          syncTimes,
                          SharedPreferencesThemeRepository.of(app),
                          AndroidConnectivity(app),
                      )
                    }
                    .also { process = it }
          }

  /**
   * The default Firestore instance, once the cache a deleted account left was cleared if it can be
   * (#999): that must run before any repository gets the instance, so the launch waits for it, a
   * few seconds at most. Only a launch that owes a cleanup starts it, and none waits otherwise.
   */
  private fun firestoreAfterCleanup(localData: AccountLocalData): FirebaseFirestore =
      if (localData.cachesToClear().isEmpty()) Firebase.firestore
      // Blocking, even on the main thread: Firestore completes its tasks on its own thread.
      else runBlocking { FirestoreCacheCleanup(localData).run { Firebase.firestore } }

  /**
   * Builds a provider in which every Firestore repository shares [firestore], which is what lets a
   * batch or a transaction span two of them, and the authentication repository uses [auth].
   *
   * Both are parameters rather than read from `Firebase`, so a test can point the whole container
   * at the emulators. [readMarkerRepository], [accountLocalData], [syncTimeRepository] and
   * [themeRepository] are kept on the phone rather than in Firebase, so they are given as they are:
   * the app builds them over its own files.
   *
   * The repositories whose writes may be kept on the phone report their late refusals to the
   * provider's [RepositoryProvider.refusedWrites], one instance for all (#1058), and answer at once
   * that such a write is kept on the phone when [connectivity] knows it is offline (#992). The
   * provider holds the same [connectivity], so the screens can say at once that an action needs a
   * connection (#1107). It is [Connectivity.UNKNOWN] by default, so the instrumented tests keep
   * waiting for the emulators.
   */
  fun create(
      firestore: FirebaseFirestore,
      auth: FirebaseAuth,
      readMarkerRepository: ReadMarkerRepository,
      accountLocalData: AccountLocalData,
      syncTimeRepository: SyncTimeRepository,
      themeRepository: ThemeRepository,
      connectivity: Connectivity = Connectivity.UNKNOWN,
  ): RepositoryProvider {
    val refusedWrites = RefusedWrites()
    // The event's deletion deletes its teams through this one.
    val teamRepository =
        FirestoreTeamRepository(
            firestore,
            auth,
            refusedWrites = refusedWrites,
            connectivity = connectivity,
        )
    // Shared with the assignee candidates, which read them.
    val userRepository = UserRepositoryFirestore(firestore)
    val membershipRequestRepository = MembershipRequestRepositoryFirestore(firestore, auth)
    val shiftRepository =
        FirestoreShiftRepository(
            firestore,
            refusedWrites = refusedWrites,
            connectivity = connectivity,
        )
    return RepositoryProvider(
        // A sign-out marks there what Firestore may still hold of the account.
        authRepository =
            AuthRepositoryFirebase(auth, FirestoreSessionWrites(firestore, accountLocalData)),
        eventRepository = FirestoreEventRepository(firestore, teamRepository),
        userRepository = userRepository,
        membershipRequestRepository = membershipRequestRepository,
        missionRepository =
            FirestoreMissionRepository(
                firestore,
                auth,
                refusedWrites = refusedWrites,
                connectivity = connectivity,
            ),
        teamRepository = teamRepository,
        checkInRepository =
            FirestoreCheckInRepository(firestore, auth, refusedWrites = refusedWrites),
        chatRepository =
            FirestoreChatRepository(
                firestore,
                auth,
                connectivity = connectivity,
                refusedWrites = refusedWrites,
            ),
        liveLocationRepository = FirestoreLiveLocationRepository(firestore, auth, connectivity),
        notificationInbox = FirestoreNotificationInbox(firestore),
        shiftRepository = shiftRepository,
        blockRepository = FirestoreBlockRepository(firestore, auth, refusedWrites = refusedWrites),
        reportRepository =
            FirestoreReportRepository(firestore, auth, refusedWrites = refusedWrites),
        readMarkerRepository = readMarkerRepository,
        accountLocalData = accountLocalData,
        eventCoverRepository =
            FirestoreEventCoverRepository(firestore, auth, connectivity = connectivity),
        syncTimeRepository = syncTimeRepository,
        themeRepository = themeRepository,
        assigneeCandidates =
            RepositoryAssigneeCandidates(
                teamRepository,
                membershipRequestRepository,
                shiftRepository,
                userRepository,
            ),
        refusedWrites = refusedWrites,
        connectivity = connectivity,
        pendingWrites = FirestorePendingWrites(firestore),
    )
  }
}
