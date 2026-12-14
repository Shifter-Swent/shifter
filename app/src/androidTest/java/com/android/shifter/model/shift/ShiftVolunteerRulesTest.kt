// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.shift

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.WriteBatch
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.firebase.ScratchEvents
import com.swent.shifter.firebase.emulatorTest
import com.swent.shifter.firebase.signInForFirestore
import com.swent.shifter.firebase.step
import com.swent.shifter.model.event.EventSchema
import com.swent.shifter.model.firestore.toFirestoreTimestamp
import com.swent.shifter.model.membership.MembershipRequestSchema
import com.swent.shifter.model.team.TeamSchema
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Security rules that keep the `volunteerIds` of the shifts in step with the requests (#594), run
 * against the Firestore emulator: a volunteer puts themself in the shifts their pending request
 * lists before they start, and out of those it no longer lists or once withdrawn, leaving the
 * others in their order; the organizer takes volunteers out, and only puts one back by reversing
 * their rejection (#200). An application carries no shifts yet. A write that changes nothing is
 * left to the shift's own volunteers, and to anyone else only where their request named the shift
 * or they are a participant of the event, and the commit leaves their request not naming it, so the
 * app can take a volunteer out of one they were already taken out of.
 *
 * The scratch event runs for a week from midnight UTC. Its shifts, and the requests a test starts
 * from, are written as an admin.
 */
@RunWith(AndroidJUnit4::class)
class ShiftVolunteerRulesTest {

  private val auth = FirestoreEmulator.auth
  private val db = FirestoreEmulator.firestore

  /** Paths deleted in [cleanUp] through the emulator's admin API, whatever the rules allow. */
  private val paths = mutableListOf<String>()

  /** Auth accounts deleted in [cleanUp], so the emulator does not keep them between tests. */
  private val accounts = mutableListOf<Account>()

  private lateinit var organizer: Account
  private lateinit var volunteer: Account
  private lateinit var other: Account
  private lateinit var event: DocumentReference

  @Before
  fun setUp() = emulatorTest {
    volunteer = account()
    other = account()
    // Signed in last, so the scratch event is theirs.
    organizer = account()
    event =
        ScratchEvents.create(
            mapOf(
                EventSchema.START_AT to EVENT_START.ts(),
                EventSchema.END_AT to EVENT_START.plus(Duration.ofDays(7)).ts(),
            )
        )
    createTeam(TEAM, mapOf(TeamSchema.NAME to "Bar"))
  }

  @After
  fun cleanUp() = emulatorTest {
    try {
      step("cleanup") { FirestoreEmulatorAdmin.deleteDocuments((paths + event.path).distinct()) }
    } finally {
      try {
        accounts.forEach { account ->
          signIn(account)
          checkNotNull(auth.currentUser).delete().await()
        }
      } finally {
        auth.signOut()
      }
    }
  }

  @Test
  fun apply_withShifts_putsTheVolunteerInThem() = emulatorTest {
    openShifts(10, 12)
    signIn(volunteer)

    commit { applyTo(it, 10, 12) }

    assertEquals(listOf(volunteer.uid), volunteersOf(10))
    assertEquals(listOf(volunteer.uid), volunteersOf(12))
  }

  /** As [changeShifts_toEveryShiftOfAWeek_isAllowed], but in the commit that applies. */
  @Test
  fun apply_withEveryShiftOfAWeek_isAllowed() = emulatorTest {
    val hours = (0 until 7 * 12).map { it * 2 }
    openShifts(*hours.toIntArray())
    signIn(volunteer)

    commit { applyTo(it, *hours.toIntArray()) }

    assertEquals(listOf(volunteer.uid), volunteersOf(hours.last()))
  }

  /** Leaving 490 shifts, with a manager's other writes, fits in one commit of 500; 491 may not. */
  @Test
  fun apply_withMoreThan490Shifts_isDenied() = emulatorTest {
    signIn(volunteer)
    paths.add(0, request(volunteer).path)
    val application = application(volunteer, 10) + (CREATED_AT to FieldValue.serverTimestamp())

    assertDenied { request(volunteer).set(application + (SHIFT_IDS to tooManyShiftIds())).await() }
    request(volunteer).set(application).await()
    assertDenied { request(volunteer).update(SHIFT_IDS, tooManyShiftIds()).await() }
  }

  @Test
  fun apply_withShiftIdsNotAList_isDenied() = emulatorTest {
    signIn(volunteer)
    paths.add(0, request(volunteer).path)

    assertDenied {
      request(volunteer)
          .set(
              application(volunteer, 10) +
                  mapOf(SHIFT_IDS to shiftId(10), CREATED_AT to FieldValue.serverTimestamp())
          )
          .await()
    }
  }

  /**
   * A volunteer chooses as many shifts as they like, here every 2 h slot of a week, although each
   * shift reads the request after the commit. As every shift reads the same request, this shows
   * that the emulator does not stop it, not that production counts that read once against its limit
   * on reads.
   */
  @Test
  fun changeShifts_toEveryShiftOfAWeek_isAllowed() = emulatorTest {
    val hours = (0 until 7 * 12).map { it * 2 }
    openShifts(*hours.toIntArray())
    storeRequest(volunteer)
    signIn(volunteer)

    commit { changeShifts(it, from = emptyList(), to = hours) }

    assertEquals(listOf(volunteer.uid), volunteersOf(hours.first()))
    assertEquals(listOf(volunteer.uid), volunteersOf(hours.last()))
  }

  /**
   * The known gap: a pending request listing a shift lets the volunteer put themself in it without
   * writing the request, e.g. back in once the organizer took them out of it.
   */
  @Test
  fun join_aShiftThePendingRequestLists_putsTheVolunteerIn() = emulatorTest {
    openShifts(10)
    storeRequest(volunteer, 10)
    signIn(volunteer)

    shift(10).update(VOLUNTEER_IDS, FieldValue.arrayUnion(volunteer.uid)).await()

    assertEquals(listOf(volunteer.uid), volunteersOf(10))
  }

  /**
   * The write that changes nothing, by one of the shift's own volunteers: an application puts the
   * volunteer in every shift it names, one an earlier request left them in included, and that write
   * leaves the shift as it is. They read it anyway, being in it.
   */
  @Test
  fun apply_toAShiftTheyAreAlreadyIn_isAllowed() = emulatorTest {
    openShifts(10, volunteers = listOf(volunteer.uid))
    signIn(volunteer)

    commit { applyTo(it, 10) }

    assertEquals(listOf(volunteer.uid), volunteersOf(10))
  }

  @Test
  fun join_aShiftTheRequestDoesNotList_isDenied() = emulatorTest {
    openShifts(10, 12)
    storeRequest(volunteer, 10)
    signIn(volunteer)

    assertDenied { shift(12).update(VOLUNTEER_IDS, FieldValue.arrayUnion(volunteer.uid)).await() }
  }

  @Test
  fun join_aShiftThatStarted_isDenied() = emulatorTest {
    openShifts(LONG_AGO)
    storeRequest(volunteer, LONG_AGO)
    signIn(volunteer)

    assertDenied {
      shift(LONG_AGO).update(VOLUNTEER_IDS, FieldValue.arrayUnion(volunteer.uid)).await()
    }
  }

  @Test
  fun join_withoutAPendingRequest_isDenied() = emulatorTest {
    openShifts(10, 12)
    storeRequest(volunteer, 12, status = "ACCEPTED")
    signIn(volunteer)

    // An accepted request, whether or not it lists the shift: the shifts no longer change.
    assertDenied { shift(10).update(VOLUNTEER_IDS, FieldValue.arrayUnion(volunteer.uid)).await() }
    assertDenied { shift(12).update(VOLUNTEER_IDS, FieldValue.arrayUnion(volunteer.uid)).await() }

    // No request at all.
    signIn(other)
    assertDenied { shift(10).update(VOLUNTEER_IDS, FieldValue.arrayUnion(other.uid)).await() }
  }

  @Test
  fun join_withSomeoneElse_isDenied() = emulatorTest {
    openShifts(10)
    openShifts(12, volunteers = listOf(other.uid))
    storeRequest(volunteer, 10, 12)
    signIn(volunteer)

    assertDenied { shift(10).update(VOLUNTEER_IDS, listOf(other.uid)).await() }
    assertDenied { shift(10).update(VOLUNTEER_IDS, listOf(volunteer.uid, other.uid)).await() }
    // In place of someone else.
    assertDenied { shift(12).update(VOLUNTEER_IDS, listOf(volunteer.uid)).await() }
  }

  @Test
  fun join_twice_isDenied() = emulatorTest {
    openShifts(10)
    storeRequest(volunteer, 10)
    signIn(volunteer)

    assertDenied { shift(10).update(VOLUNTEER_IDS, listOf(volunteer.uid, volunteer.uid)).await() }
  }

  @Test
  fun join_reorderingTheOthers_isDenied() = emulatorTest {
    openShifts(10, volunteers = OTHERS)
    storeRequest(volunteer, 10)
    signIn(volunteer)

    assertDenied { shift(10).update(VOLUNTEER_IDS, OTHERS.reversed() + volunteer.uid).await() }
  }

  @Test
  fun changeShifts_whilePending_movesTheVolunteer() = emulatorTest {
    openShifts(12)
    sendRequest(volunteer, 10)
    signIn(volunteer)

    commit { changeShifts(it, from = listOf(10), to = listOf(12)) }

    assertEquals(emptyList<String>(), volunteersOf(10))
    assertEquals(listOf(volunteer.uid), volunteersOf(12))
  }

  @Test
  fun changeShifts_onceDecided_isDenied() = emulatorTest {
    openShifts(12)
    sendRequest(volunteer, 10, status = "ACCEPTED")
    sendRequest(other, 14, status = "REJECTED")
    signIn(volunteer)
    assertDenied { commit { changeShifts(it, from = listOf(10), to = listOf(12)) } }

    signIn(other)
    assertDenied { request(other).update(SHIFT_IDS, listOf(shiftId(12))).await() }
  }

  @Test
  fun changeShifts_withAnythingElse_isDenied() = emulatorTest {
    sendRequest(volunteer, 10)
    signIn(volunteer)

    assertDenied {
      request(volunteer)
          .update(mapOf(SHIFT_IDS to emptyList<String>(), STATUS to "ACCEPTED"))
          .await()
    }
    assertDenied {
      request(volunteer).update(MembershipRequestSchema.AVAILABILITY, emptyList<Any>()).await()
    }
  }

  /** An absent shiftIds reads as empty, so only availability may not be deleted. */
  @Test
  fun changeShifts_withShiftsOrSlotsNotAList_isDenied() = emulatorTest {
    sendRequest(volunteer, 10)
    signIn(volunteer)

    assertDenied { request(volunteer).update(SHIFT_IDS, shiftId(10)).await() }
    for (slots in listOf(slots(10).first(), FieldValue.delete())) {
      assertDenied {
        request(volunteer).update(MembershipRequestSchema.AVAILABILITY, slots).await()
      }
    }
  }

  @Test
  fun changeShifts_bySomeoneElse_isDenied() = emulatorTest {
    sendRequest(volunteer, 10)

    // Neither another volunteer nor the organizer chooses the shifts of a volunteer.
    for (user in listOf(other, organizer)) {
      signIn(user)
      assertDenied { request(volunteer).update(SHIFT_IDS, emptyList<String>()).await() }
    }
  }

  @Test
  fun changeShifts_onceTheEventEnded_isDenied() = emulatorTest {
    paths.add(event.path)
    signIn(organizer)
    event =
        ScratchEvents.create(
            mapOf(
                EventSchema.START_AT to ENDED_EVENT_START.ts(),
                EventSchema.END_AT to ENDED_EVENT_START.plus(Duration.ofDays(1)).ts(),
            )
        )
    createTeam(TEAM, mapOf(TeamSchema.NAME to "Bar"))
    storeRequest(volunteer, 10)
    signIn(volunteer)

    assertDenied { request(volunteer).update(SHIFT_IDS, emptyList<String>()).await() }
  }

  @Test
  fun changeShifts_whileTheTeamIsBeingDeleted_isDenied() = emulatorTest {
    createTeam(CLOSING_TEAM, mapOf(TeamSchema.DELETING to true))
    sendRequest(volunteer, 10, team = CLOSING_TEAM)
    signIn(volunteer)

    assertDenied { request(volunteer).update(SHIFT_IDS, emptyList<String>()).await() }
  }

  @Test
  fun leave_aShiftTheRequestStillLists_isDenied() = emulatorTest {
    sendRequest(volunteer, 10)
    signIn(volunteer)

    assertDenied { shift(10).update(VOLUNTEER_IDS, FieldValue.arrayRemove(volunteer.uid)).await() }
  }

  /**
   * A shift the volunteer is in that their request never named: the shift itself entitles them to
   * leave it, where the request would not.
   */
  @Test
  fun leave_aShiftTheRequestNeverNamed_isAllowed() = emulatorTest {
    openShifts(10, volunteers = listOf(volunteer.uid))
    storeRequest(volunteer, 12)
    signIn(volunteer)

    shift(10).update(VOLUNTEER_IDS, FieldValue.arrayRemove(volunteer.uid)).await()

    assertEquals(emptyList<String>(), volunteersOf(10))
  }

  /**
   * The same shift, by a participant of the event: they read every shift of it, so taking them out
   * of one they are already out of tells them nothing, and the write a withdrawal makes passes
   * where a candidate's is refused.
   */
  @Test
  fun leave_asAParticipant_aShiftTheirRequestDoesNotName_isAllowed() = emulatorTest {
    openShifts(10)
    storeRequest(volunteer, 12, status = "ACCEPTED")
    participate(volunteer)
    signIn(volunteer)

    shift(10).update(VOLUNTEER_IDS, FieldValue.arrayRemove(volunteer.uid)).await()

    assertEquals(emptyList<String>(), volunteersOf(10))
  }

  @Test
  fun leave_withSomeoneElse_isDenied() = emulatorTest {
    openShifts(10, volunteers = listOf(volunteer.uid))
    storeRequest(volunteer, 12)
    signIn(volunteer)

    assertDenied { shift(10).update(VOLUNTEER_IDS, listOf(other.uid)).await() }
  }

  @Test
  fun leave_reorderingTheOthers_isDenied() = emulatorTest {
    openShifts(10, volunteers = OTHERS + volunteer.uid)
    storeRequest(volunteer, 12)
    signIn(volunteer)

    assertDenied { shift(10).update(VOLUNTEER_IDS, OTHERS.reversed()).await() }
  }

  @Test
  fun withdraw_fromAShiftTheOrganizerTookThemOutOf_isAllowed() = emulatorTest {
    sendRequest(volunteer, 10)
    signIn(organizer)
    shift(10).update(VOLUNTEER_IDS, emptyList<String>()).await()
    signIn(volunteer)

    // Their request still lists the shift: taking them out of it again changes nothing.
    commit { batch ->
      batch.delete(request(volunteer))
      batch.update(shift(10), VOLUNTEER_IDS, FieldValue.arrayRemove(volunteer.uid))
    }

    assertEquals(emptyList<String>(), volunteersOf(10))
  }

  /**
   * What the rule refuses a candidate: a shift their request no longer names, and that no longer
   * lists them, which they may not read either, so the write would tell them something. Their own
   * withdrawal never reaches it, the transaction being refused that shift's read first (see the gap
   * on leaving a shift), and a participant is allowed it, see
   * [leave_asAParticipant_aShiftTheirRequestDoesNotName_isAllowed].
   */
  @Test
  fun withdraw_fromAShiftTheirRequestDoesNotName_onceTakenOutOfIt_isDenied() = emulatorTest {
    openShifts(10)
    storeRequest(volunteer, 12)
    signIn(volunteer)

    assertDenied {
      commit { batch ->
        batch.delete(request(volunteer))
        batch.update(shift(10), VOLUNTEER_IDS, FieldValue.arrayRemove(volunteer.uid))
      }
    }
  }

  /**
   * As [withdraw_fromAShiftTheOrganizerTookThemOutOf_isAllowed], in the commit that changes the
   * shifts rather than one that ends.
   */
  @Test
  fun changeShifts_fromAShiftTheOrganizerTookThemOutOf_isAllowed() = emulatorTest {
    sendRequest(volunteer, 10)
    openShifts(12)
    signIn(organizer)
    shift(10).update(VOLUNTEER_IDS, emptyList<String>()).await()
    signIn(volunteer)

    commit { changeShifts(it, from = listOf(10), to = listOf(12)) }

    assertEquals(emptyList<String>(), volunteersOf(10))
    assertEquals(listOf(volunteer.uid), volunteersOf(12))
  }

  /**
   * An account deletion frees the shifts of a rejected request, which the rejection already took
   * the volunteer out of: each of those writes changes nothing, and the request that names them
   * goes in the same commit. Refusing them would leave the account undeletable.
   */
  @Test
  fun deleteAccount_fromAShiftARejectionEmptied_isAllowed() = emulatorTest {
    openShifts(10)
    storeRequest(volunteer, 10, status = "REJECTED")
    tombstone(volunteer)
    signIn(volunteer)

    commit { batch ->
      batch.delete(request(volunteer))
      batch.update(shift(10), VOLUNTEER_IDS, FieldValue.arrayRemove(volunteer.uid))
    }

    assertEquals(emptyList<String>(), volunteersOf(10))
    assertFalse(FirestoreEmulatorAdmin.documentExists(request(volunteer).path))
  }

  @Test
  fun withdraw_takesTheVolunteerOutOfTheirShifts() = emulatorTest {
    sendRequest(volunteer, 10, 12)
    signIn(volunteer)

    commit { batch ->
      batch.delete(request(volunteer))
      listOf(10, 12).forEach {
        batch.update(shift(it), VOLUNTEER_IDS, FieldValue.arrayRemove(volunteer.uid))
      }
    }

    assertEquals(emptyList<String>(), volunteersOf(10))
    assertEquals(emptyList<String>(), volunteersOf(12))
  }

  @Test
  fun organizer_takesVolunteersOutButNeverPutsOneIn() = emulatorTest {
    openShifts(10, volunteers = listOf(volunteer.uid, other.uid))
    openShifts(12)
    signIn(organizer)

    // Two at once, as deleting a team does, whatever their requests say.
    shift(10).update(VOLUNTEER_IDS, emptyList<String>()).await()

    assertEquals(emptyList<String>(), volunteersOf(10))
    assertDenied { shift(12).update(VOLUNTEER_IDS, listOf(volunteer.uid)).await() }
  }

  @Test
  fun organizer_putsBackOnlyAVolunteerWhoseRejectionIsReversed() = emulatorTest {
    openShifts(10, 12)
    storeRequest(volunteer, 10, status = "REJECTED")
    storeRequest(other, 10)
    signIn(organizer)
    val rejoin = FieldValue.arrayUnion(volunteer.uid)

    // A pending volunteer, or a rejected one left rejected, is never put in by the organizer.
    assertDenied { shift(10).update(VOLUNTEER_IDS, FieldValue.arrayUnion(other.uid)).await() }
    assertDenied { shift(10).update(VOLUNTEER_IDS, rejoin).await() }
    // Nor, with the rejection undone, into a shift the request does not list, or two at once.
    assertDenied {
      commit {
        it.update(request(volunteer), STATUS, "PENDING")
        it.update(shift(12), VOLUNTEER_IDS, rejoin)
      }
    }
    assertDenied {
      commit {
        it.update(request(volunteer), STATUS, "PENDING")
        it.update(shift(10), VOLUNTEER_IDS, listOf(volunteer.uid, other.uid))
      }
    }

    commit {
      it.update(request(volunteer), STATUS, "PENDING")
      it.update(shift(10), VOLUNTEER_IDS, rejoin)
    }

    assertEquals(listOf(volunteer.uid), volunteersOf(10))
  }

  /**
   * The organizer's removal of nobody, which a rejection repeated makes, and a team or event
   * deletion whose volunteer left between its query and its commit. Only their own rule grants it
   * here: holding no request and being no participant of this event, they are none of those
   * isOwnChoice leaves such a write to.
   */
  @Test
  fun organizer_takingOutAVolunteerAlreadyOut_isAllowed() = emulatorTest {
    openShifts(10, volunteers = OTHERS)
    signIn(organizer)

    shift(10).update(VOLUNTEER_IDS, FieldValue.arrayRemove(volunteer.uid)).await()

    assertEquals(OTHERS, volunteersOf(10))
  }

  @Test
  fun organizer_reorderingTheVolunteers_isAllowed() = emulatorTest {
    openShifts(10, volunteers = OTHERS)
    signIn(organizer)

    shift(10).update(VOLUNTEER_IDS, OTHERS.reversed()).await()

    assertEquals(OTHERS.reversed(), volunteersOf(10))
  }

  @Test
  fun organizer_listingAVolunteerTwice_isDenied() = emulatorTest {
    openShifts(10, volunteers = OTHERS)
    signIn(organizer)

    assertDenied { shift(10).update(VOLUNTEER_IDS, listOf(OTHERS[0], OTHERS[0])).await() }
  }

  /** Neither the volunteer leaving it nor the organizer makes volunteerIds anything but a list. */
  @Test
  fun volunteers_notAList_isDenied() = emulatorTest {
    openShifts(10, volunteers = listOf(volunteer.uid))
    storeRequest(volunteer, 12)

    for (user in listOf(volunteer, organizer)) {
      signIn(user)
      for (volunteers in listOf(null, volunteer.uid, FieldValue.delete())) {
        assertDenied { shift(10).update(VOLUNTEER_IDS, volunteers).await() }
      }
    }
  }

  @Test
  fun someoneElse_takingAVolunteerOut_isDenied() = emulatorTest {
    sendRequest(volunteer, 10)
    signIn(other)

    assertDenied { shift(10).update(VOLUNTEER_IDS, FieldValue.arrayRemove(volunteer.uid)).await() }
  }

  @Test
  fun someoneElse_reorderingTheVolunteers_isDenied() = emulatorTest {
    openShifts(10, volunteers = listOf(volunteer.uid, other.uid))
    signIn(other)

    // A volunteer of the shift may write what changes nothing, but never a new order.
    assertDenied { shift(10).update(VOLUNTEER_IDS, listOf(other.uid, volunteer.uid)).await() }
  }

  /**
   * A write that changes nothing would tell who chose a shift without reading it: an arrayUnion of
   * someone else's uid changes nothing exactly when that uid is already in the shift, and an
   * arrayRemove of it exactly when it is not. Neither is a write this user's own choice makes, so
   * both are refused whichever answer they would give.
   */
  @Test
  fun someoneElse_writingWhatChangesNothing_isDenied() = emulatorTest {
    openShifts(10, volunteers = listOf(volunteer.uid))
    openShifts(12)
    signIn(other)

    assertDenied { shift(10).update(VOLUNTEER_IDS, FieldValue.arrayUnion(volunteer.uid)).await() }
    assertDenied { shift(12).update(VOLUNTEER_IDS, FieldValue.arrayRemove(volunteer.uid)).await() }
  }

  /**
   * As [someoneElse_writingWhatChangesNothing_isDenied], by a candidate of the event, whether their
   * own request names the shift or not: naming it entitles them to the commit that stops naming it,
   * as a change of shifts does, and to nothing else. A request that goes on naming the shift is
   * refused while it is pending, and once it is rejected (see below).
   */
  @Test
  fun candidate_writingWhatChangesNothing_isDenied() = emulatorTest {
    openShifts(10, volunteers = listOf(volunteer.uid))
    openShifts(12)
    // The shift they chose, 10, and one they did not, 12.
    storeRequest(other, 10)
    signIn(other)

    assertDenied { shift(10).update(VOLUNTEER_IDS, FieldValue.arrayUnion(volunteer.uid)).await() }
    assertDenied { shift(12).update(VOLUNTEER_IDS, FieldValue.arrayRemove(volunteer.uid)).await() }
  }

  /** As above once the candidate is rejected, which the rule does not take for an answer either. */
  @Test
  fun candidate_writingWhatChangesNothing_onceRejected_isDenied() = emulatorTest {
    openShifts(10, volunteers = listOf(volunteer.uid))
    storeRequest(other, 10, status = "REJECTED")
    signIn(other)

    assertDenied { shift(10).update(VOLUNTEER_IDS, FieldValue.arrayUnion(volunteer.uid)).await() }
  }

  /**
   * The known gap: the write that changes nothing passes in the commit that drops the shift from
   * the candidate's own shiftIds, as a change of shifts does, so it still answers whether a uid is
   * in it. Both shifts here have started, so the candidate may neither read nor join them and the
   * answer tells them what nothing else would. The wrong guess is refused, which is what makes it
   * an answer.
   */
  @Test
  fun candidate_writingTheShiftTheyDrop_tellsWhoChoseIt() = emulatorTest {
    openShifts(LONG_AGO, volunteers = listOf(volunteer.uid))
    openShifts(LONG_AGO + 2)
    storeRequest(other, LONG_AGO, LONG_AGO + 2)
    signIn(other)

    // Dropping the empty shift to write it is refused: the volunteer is not in it, so it changes.
    assertDenied {
      commit {
        it.update(request(other), chosen(LONG_AGO))
        it.update(shift(LONG_AGO + 2), VOLUNTEER_IDS, FieldValue.arrayUnion(volunteer.uid))
      }
    }
    // Dropping the other one passes: the volunteer is in it, so the write changes nothing.
    commit {
      it.update(request(other), chosen(LONG_AGO + 2))
      it.update(shift(LONG_AGO), VOLUNTEER_IDS, FieldValue.arrayUnion(volunteer.uid))
    }

    assertEquals(listOf(volunteer.uid), volunteersOf(LONG_AGO))
  }

  /** The shiftIds and availability of a request choosing the shift at [hour], and it alone. */
  private fun chosen(hour: Int): Map<String, Any> =
      mapOf(SHIFT_IDS to listOf(shiftId(hour)), MembershipRequestSchema.AVAILABILITY to slots(hour))

  /** Opens the shifts starting at [hours], listing [volunteers], as an admin, in one commit. */
  private suspend fun openShifts(vararg hours: Int, volunteers: List<String> = emptyList()) {
    val shifts = hours.associate { hour ->
      shift(hour).path to
          mapOf(
              VOLUNTEER_IDS to volunteers,
              ShiftSchema.START_AT to at(hour),
              ShiftSchema.END_AT to at(hour + 2),
              ShiftSchema.CREATED_AT to EVENT_START,
          )
    }
    admin("open shifts") { createDocuments(shifts) }
    paths.addAll(0, shifts.keys)
  }

  /**
   * Stores the request of [user] choosing the shifts at [hours] with [status], and opens those
   * shifts listing them, as an admin: the state a test starts from.
   */
  private suspend fun sendRequest(
      user: Account,
      vararg hours: Int,
      status: String = "PENDING",
      team: String = TEAM,
  ) {
    openShifts(*hours, volunteers = listOf(user.uid))
    storeRequest(user, *hours, status = status, team = team)
  }

  /** Stores the request of [user] choosing the shifts at [hours], as an admin, leaving them be. */
  private suspend fun storeRequest(
      user: Account,
      vararg hours: Int,
      status: String = "PENDING",
      team: String = TEAM,
  ) {
    admin("request") {
      val path = request(user).path
      createDocument(
          path,
          application(user, *hours) +
              mapOf(
                  STATUS to status,
                  MembershipRequestSchema.TEAM_ID to team,
                  CREATED_AT to EVENT_START,
              ),
      )
      paths.add(0, path)
    }
  }

  /** Makes [user] a participant of the event, as the organizer's acceptance commit does. */
  private suspend fun participate(user: Account) {
    admin("participants") { paths.add(0, createParticipants(event.id, listOf(user.uid))) }
  }

  /**
   * The tombstone of [user], as the commit that starts a deletion leaves it, written as an admin:
   * the rules only accept that commit with its two other writes.
   */
  private suspend fun tombstone(user: Account) {
    val path = "publicProfiles/${user.uid}"
    admin("tombstone") {
      createDocument(path, mapOf("displayName" to "Deleted user", "deleted" to true))
      paths.add(0, path)
    }
  }

  /** Adds to [batch] the application of [volunteer] to the shifts at [hours], putting them in. */
  private fun applyTo(batch: WriteBatch, vararg hours: Int) {
    paths.add(0, request(volunteer).path)
    batch.set(
        request(volunteer),
        application(volunteer, *hours) + (CREATED_AT to FieldValue.serverTimestamp()),
    )
    hours.forEach { batch.update(shift(it), VOLUNTEER_IDS, FieldValue.arrayUnion(volunteer.uid)) }
  }

  /**
   * Adds to [batch] the move of [volunteer]'s pending request from the shifts at [from] to [to].
   */
  private fun changeShifts(batch: WriteBatch, from: List<Int>, to: List<Int>) {
    batch.update(
        request(volunteer),
        mapOf(
            SHIFT_IDS to to.map { shiftId(it) },
            MembershipRequestSchema.AVAILABILITY to slots(*to.toIntArray()),
        ),
    )
    from.forEach { batch.update(shift(it), VOLUNTEER_IDS, FieldValue.arrayRemove(volunteer.uid)) }
    to.forEach { batch.update(shift(it), VOLUNTEER_IDS, FieldValue.arrayUnion(volunteer.uid)) }
  }

  /** The fields of a pending request from [user] choosing the shifts at [hours], but its date. */
  private fun application(user: Account, vararg hours: Int): Map<String, Any> =
      mapOf(
          MembershipRequestSchema.USER_ID to user.uid,
          MembershipRequestSchema.TEAM_ID to TEAM,
          MembershipRequestSchema.AVAILABILITY to slots(*hours),
          SHIFT_IDS to hours.map { shiftId(it) },
          STATUS to "PENDING",
      )

  private fun slots(vararg hours: Int): List<Map<String, Timestamp>> = hours.map {
    mapOf(
        MembershipRequestSchema.SlotFields.START_AT to at(it).ts(),
        MembershipRequestSchema.SlotFields.END_AT to at(it + 2).ts(),
    )
  }

  /** 491 ids of shifts that need not exist: the rules only count them. */
  private fun tooManyShiftIds(): List<String> = (0 until 491).map { shiftId(it * 2) }

  private suspend fun commit(writes: (WriteBatch) -> Unit) {
    db.batch().also(writes).commit().await()
  }

  /**
   * Who chose the shift at [hour], read as an admin: a pending volunteer may not read a shift they
   * left (#474), and the tests check it whoever is signed in.
   */
  private suspend fun volunteersOf(hour: Int): List<String>? =
      FirestoreEmulatorAdmin.stringList(shift(hour).path, VOLUNTEER_IDS)

  private suspend fun admin(name: String, block: suspend FirestoreEmulatorAdmin.() -> Unit) {
    step(name) { FirestoreEmulatorAdmin.block() }
  }

  private fun request(user: Account): DocumentReference =
      event.collection(MembershipRequestSchema.COLLECTION).document(user.uid)

  private fun shift(hour: Int): DocumentReference =
      event.collection(ShiftSchema.COLLECTION).document(shiftId(hour))

  private suspend fun createTeam(teamId: String, fields: Map<String, Any>) {
    val path = "${event.path}/${TeamSchema.COLLECTION}/$teamId"
    admin("team") { createDocument(path, fields) }
    paths.add(path)
  }

  private suspend fun account(): Account {
    val email = "shift-volunteer-rules-${UUID.randomUUID()}@example.test"
    val password = "test-password-123"
    // Creating the account signs it in, so Firestore switches to it too.
    val user =
        checkNotNull(
            auth
                .signInForFirestore { auth.createUserWithEmailAndPassword(email, password).await() }
                .user
        )
    return Account(user.uid, EmailAuthProvider.getCredential(email, password)).also {
      accounts += it
    }
  }

  private suspend fun signIn(user: Account) {
    auth.signInForFirestore { auth.signInWithCredential(user.credential).await() }
  }

  private suspend fun assertDenied(block: suspend () -> Unit) {
    val failure = runCatching { block() }.exceptionOrNull()
    assertTrue(
        "expected a permission denial, but was: $failure",
        (failure as? FirebaseFirestoreException)?.code ==
            FirebaseFirestoreException.Code.PERMISSION_DENIED,
    )
  }

  private data class Account(val uid: String, val credential: AuthCredential)

  private fun Instant.ts(): Timestamp = toFirestoreTimestamp()

  private companion object {
    const val TEAM = "team-bar"
    const val CLOSING_TEAM = "team-closing"
    const val VOLUNTEER_IDS = ShiftSchema.VOLUNTEER_IDS
    const val SHIFT_IDS = MembershipRequestSchema.SHIFT_IDS
    const val STATUS = MembershipRequestSchema.STATUS
    const val CREATED_AT = MembershipRequestSchema.CREATED_AT

    /** An hour some twenty years before the event's start: a shift then has long started. */
    const val LONG_AGO = -24 * 365 * 20

    /** Two volunteers already in a shift, in this order. */
    val OTHERS = listOf("volunteer-a", "volunteer-b")

    val EVENT_START: Instant = Instant.parse("2036-07-18T00:00:00Z")
    val ENDED_EVENT_START: Instant = Instant.parse("2020-07-18T00:00:00Z")

    /** [hour] o'clock UTC from the event's start; 24 and beyond run into the next days. */
    fun at(hour: Int): Instant = EVENT_START.plus(Duration.ofHours(hour.toLong()))

    fun shiftId(hour: Int): String = shiftIdOf(at(hour))
  }
}
