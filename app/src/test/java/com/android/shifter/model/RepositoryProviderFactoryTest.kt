// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model

import androidx.lifecycle.viewmodel.CreationExtras
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.SnapshotMetadata
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.WriteBatch
import com.swent.shifter.model.block.BlockSchema
import com.swent.shifter.model.checkin.CheckInMethod
import com.swent.shifter.model.checkin.CheckInSchema
import com.swent.shifter.model.event.EventSchema
import com.swent.shifter.model.location.LiveLocation
import com.swent.shifter.model.location.LiveLocationRepositoryException
import com.swent.shifter.model.location.LiveLocationSchema
import com.swent.shifter.model.membership.MembershipRequestSchema
import com.swent.shifter.model.mission.MissionSchema
import com.swent.shifter.model.network.Connectivity
import com.swent.shifter.model.notification.InboxNotification
import com.swent.shifter.model.notification.InboxSchema
import com.swent.shifter.model.shift.PublicShiftSchema
import com.swent.shifter.model.shift.ShiftSchema
import com.swent.shifter.model.sync.FakeSyncTimeRepository
import com.swent.shifter.model.team.PublicTeamSchema
import com.swent.shifter.model.team.TeamSchema
import com.swent.shifter.model.theme.FakeThemeRepository
import com.swent.shifter.model.user.FakeAccountLocalData
import com.swent.shifter.model.user.USERS_COLLECTION
import com.swent.shifter.ui.settings.AccountDeletionViewModel
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Covers what [RepositoryProviderFactory.create] is for: handing the two Firebase instances it is
 * given to the repositories it builds.
 *
 * Both mocks are strict, which is what makes this a real check rather than a constructor call: a
 * repository built on `Firebase.firestore` or `Firebase.auth` instead of the supplied instance
 * would reach an uninitialized Firebase and fail here. [RepositoryProviderFactory.production] is
 * never touched, so no test initializes the production backend.
 */
class RepositoryProviderFactoryTest {

  private val firestore = mockk<FirebaseFirestore>()
  private val auth = mockk<FirebaseAuth>()

  private val events = mockk<CollectionReference>()
  private val event = mockk<DocumentReference>()
  private val users = mockk<CollectionReference>()
  private val user = mockk<DocumentReference>()
  private val requests = mockk<CollectionReference>()
  private val missions = mockk<CollectionReference>()
  private val teams = mockk<CollectionReference>()
  private val shifts = mockk<CollectionReference>()
  private val shiftsByStart = mockk<Query>()

  private val absent = mockk<DocumentSnapshot>()
  private val empty = mockk<QuerySnapshot>()

  private val syncTimes = FakeSyncTimeRepository()
  private val localData = FakeAccountLocalData()

  private val provider =
      RepositoryProviderFactory.create(
          firestore,
          auth,
          mockk(),
          localData,
          syncTimes,
          FakeThemeRepository(),
      )

  /** The cheapest read of each repository, answered with an already-complete task. */
  @Before
  fun setUp() {
    every { firestore.collection(EventSchema.COLLECTION) } returns events
    every { events.document(EVENT_ID) } returns event
    every { event.get() } returns Tasks.forResult(absent)

    every { firestore.collection(USERS_COLLECTION) } returns users
    every { users.document(USER_ID) } returns user
    every { user.get() } returns Tasks.forResult(absent)

    every { event.collection(MembershipRequestSchema.COLLECTION) } returns requests
    every { event.collection(MissionSchema.COLLECTION) } returns missions
    every { event.collection(TeamSchema.COLLECTION) } returns teams
    listOf(requests, missions, teams).forEach { every { it.get() } returns Tasks.forResult(empty) }
    every { event.collection(ShiftSchema.COLLECTION) } returns shifts
    every { shifts.orderBy(ShiftSchema.START_AT) } returns shiftsByStart
    every { shiftsByStart.get() } returns Tasks.forResult(empty)

    every { absent.exists() } returns false
    every { absent.data } returns null
    every { empty.documents } returns emptyList()
    every { empty.metadata.isFromCache } returns false
  }

  /** The screens read the same connectivity as the repositories, so it is handed over as it is. */
  @Test
  fun create_keepsTheSuppliedConnectivity() {
    val offline = Connectivity { true }

    val built =
        RepositoryProviderFactory.create(
            firestore,
            auth,
            mockk(),
            localData,
            syncTimes,
            FakeThemeRepository(),
            offline,
        )

    assertSame(offline, built.connectivity)
  }

  /** Kept on the phone rather than in Firebase, the sync times are handed over as they are. */
  @Test
  fun create_keepsTheSuppliedSyncTimes() {
    assertSame(syncTimes, provider.syncTimeRepository)
  }

  @Test
  fun create_buildsTheAuthRepositoryOnTheSuppliedAuth() {
    every { auth.currentUser } returns null
    every { auth.signOut() } just runs

    val result = provider.authRepository.signOut()

    verify(exactly = 1) { auth.signOut() }
    assertEquals(Result.success(Unit), result)
  }

  @Test
  fun create_marksASignOutInTheSuppliedLocalDataAndFirestore() {
    val user = mockk<FirebaseUser>()
    every { user.uid } returns USER_ID
    every { auth.currentUser } returns user
    every { auth.signOut() } just runs
    // Writes still pending: the account stays marked.
    every { firestore.waitForPendingWrites() } returns TaskCompletionSource<Void>().task

    provider.authRepository.signOut()

    assertEquals(setOf(USER_ID), localData.unsyncedAccounts())
    verify(exactly = 1) { firestore.waitForPendingWrites() }
  }

  /**
   * Reads through all six Firestore repositories of one provider. Each read answers from the
   * supplied instance, so each repository was built on it; another instance anywhere would throw.
   */
  @Test
  fun create_buildsEveryFirestoreRepositoryOnTheSuppliedFirestore() = runTest {
    assertNull(provider.eventRepository.getEvent(EVENT_ID))
    assertNull(provider.userRepository.getUser(USER_ID))
    assertEquals(
        emptyList<Any>(),
        provider.membershipRequestRepository.getMembershipRequestsByEId(EVENT_ID),
    )
    assertEquals(emptyList<Any>(), provider.missionRepository.getMissionsByEvent(EVENT_ID))
    assertEquals(emptyList<Any>(), provider.teamRepository.getTeamsByEvent(EVENT_ID))
    assertEquals(emptyList<Any>(), provider.shiftRepository.getShifts(EVENT_ID))

    verify { firestore.collection(EventSchema.COLLECTION) }
    verify { firestore.collection(USERS_COLLECTION) }
  }

  /**
   * The assignee candidates are built on the provider's own repositories (#1164): a General
   * mission's candidates read the event's requests, a team's read its team, and both read the
   * event's shifts, all from the supplied instance.
   */
  @Test
  fun create_buildsTheAssigneeCandidatesOnTheSuppliedFirestore() = runTest {
    val team = mockk<DocumentReference>()
    every { teams.document(TEAM_ID) } returns team
    every { team.get() } returns Tasks.forResult(absent)

    assertEquals(emptyList<Any>(), provider.assigneeCandidates.load(EVENT_ID, teamId = null))
    assertEquals(emptyList<Any>(), provider.assigneeCandidates.load(EVENT_ID, TEAM_ID))

    verify { requests.get() }
    verify { team.get() }
    verify(exactly = 2) { shiftsByStart.get() }
  }

  /**
   * The live location repository needs both instances: it listens on the supplied Firestore and
   * reads who is signed in from the supplied auth.
   */
  @Test
  fun create_buildsTheLiveLocationRepositoryOnTheSuppliedFirebase() = runTest {
    val team = mockk<DocumentReference>()
    val liveLocations = mockk<CollectionReference>()
    every { teams.document(TEAM_ID) } returns team
    every { team.collection(LiveLocationSchema.COLLECTION) } returns liveLocations
    val metadata = mockk<SnapshotMetadata>()
    every { metadata.isFromCache } returns false
    every { empty.metadata } returns metadata
    every {
      liveLocations.addSnapshotListener(
          MetadataChanges.INCLUDE,
          any<EventListener<QuerySnapshot>>(),
      )
    } answers
        {
          secondArg<EventListener<QuerySnapshot>>().onEvent(empty, null)
          mockk<ListenerRegistration>(relaxed = true)
        }
    every { auth.currentUser } returns null

    val shared =
        provider.liveLocationRepository.followTeamLocations(EVENT_ID, TEAM_ID).first().value
    val removal = runCatching { provider.liveLocationRepository.removeLocation(EVENT_ID, TEAM_ID) }

    assertEquals(emptyList<LiveLocation>(), shared)
    // Nobody is signed in on the supplied auth, so there is no position of theirs to remove.
    assertTrue(removal.exceptionOrNull() is LiveLocationRepositoryException.PermissionDenied)
    verify { auth.currentUser }
  }

  @Test
  fun factory_buildsTheDeletionViewModelOnTheSuppliedAuth() {
    every { auth.currentUser } returns null
    every { auth.signOut() } just runs
    val model =
        AccountDeletionViewModel.factory(provider)
            .create(AccountDeletionViewModel::class.java, CreationExtras.Empty)

    model.signOut()

    // On the provider's own auth: another instance would reach an uninitialized Firebase.
    verify { auth.signOut() }
  }

  @Test
  fun create_buildsTheNotificationInboxOnTheSuppliedFirestore() = runTest {
    val notifications = mockk<CollectionReference>()
    val oldestFirst = mockk<Query>()
    every { user.collection(InboxSchema.COLLECTION) } returns notifications
    every { notifications.orderBy(InboxSchema.CREATED_AT) } returns oldestFirst
    every { oldestFirst.get() } returns Tasks.forResult(empty)

    assertEquals(emptyList<InboxNotification>(), provider.notificationInbox.pending(USER_ID))
    verify { firestore.collection(USERS_COLLECTION) }
  }

  /**
   * The repositories whose writes may be kept on the phone report a later refusal to the provider's
   * own list, the one the screen that tells the user reads (#1058): a block too, shown at once
   * (#1106), and a manager's check-in, once the screen that made it stopped waiting for it (#391).
   */
  @Test
  fun create_reportsTheRefusedWritesToTheProvidersList() = runTest {
    val write = TaskCompletionSource<Void>()
    val mission = mockk<DocumentReference>()
    every { missions.document(MISSION_ID) } returns mission
    every { mission.update(MissionSchema.COMPLETED, true) } returns write.task
    every { teams.document(TEAM_ID) } returns mockk()
    every { shifts.document(SHIFT_ID) } returns mockk()
    listOf(PublicTeamSchema.COLLECTION, PublicShiftSchema.COLLECTION).forEach {
      every { event.collection(it).document(any()) } returns mockk()
    }
    val batch = mockk<WriteBatch>()
    every { firestore.batch() } returns batch
    every { batch.update(any(), any<Map<String, Any>>()) } returns batch
    every { batch.set(any(), any(), any<SetOptions>()) } returns batch
    every { batch.delete(any()) } returns batch
    every { batch.commit() } returns write.task
    val checkIn = mockk<DocumentReference>()
    every { mission.collection(CheckInSchema.COLLECTION).document(USER_ID) } returns checkIn
    every { checkIn.set(any()) } returns write.task
    every { checkIn.get(Source.SERVER) } returns Tasks.forResult(absent)
    every { auth.currentUser?.uid } returns "manager-1"
    every { user.collection(BlockSchema.COLLECTION).document(BLOCKED_ID).set(any()) } returns
        write.task

    provider.missionRepository.markCompleted(EVENT_ID, MISSION_ID)
    provider.teamRepository.updateTeam(EVENT_ID, TEAM_ID, name = "Bar")
    provider.shiftRepository.closeSlot(EVENT_ID, SHIFT_ID)
    provider.blockRepository.block(USER_ID, BLOCKED_ID)
    val checkingIn = launch {
      provider.checkInRepository.checkIn(
          EVENT_ID,
          MISSION_ID,
          USER_ID,
          CheckInMethod.MANAGER,
          Instant.EPOCH,
          volunteerName = "Ann",
      )
    }
    runCurrent()
    checkingIn.cancel()
    runCurrent()
    write.setException(FirebaseFirestoreException("refused", PERMISSION_DENIED))

    assertEquals(
        listOf(
            RefusedWrite(WriteKind.MISSION_COMPLETED),
            RefusedWrite(WriteKind.TEAM_UPDATED, "Bar"),
            RefusedWrite(WriteKind.SLOT_CLOSED),
            RefusedWrite(WriteKind.USER_BLOCKED),
            RefusedWrite(WriteKind.MANUAL_CHECK_IN, "Ann"),
        ),
        // In any order: each repository adds its own listener to the one failed write.
        provider.refusedWrites.refused.value.sortedBy { it.kind },
    )
  }

  private companion object {
    const val EVENT_ID = "event-1"
    const val USER_ID = "user-1"
    const val TEAM_ID = "team-1"
    const val MISSION_ID = "mission-1"
    const val SHIFT_ID = "shift-1"
    const val BLOCKED_ID = "user-2"
  }
}
