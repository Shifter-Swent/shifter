// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.event

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.Source
import com.swent.shifter.firebase.Account
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.firebase.createTestAccount
import com.swent.shifter.firebase.emulatorTest
import com.swent.shifter.firebase.signIn
import com.swent.shifter.firebase.signInForFirestore
import com.swent.shifter.firebase.step
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.model.team.FirestoreTeamRepository
import com.swent.shifter.model.team.PublicTeamSchema
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamSchema
import java.time.Instant
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Integration tests for [FirestoreEventRepository], running the real Firestore SDK against the
 * Firestore emulator through [FirestoreEmulator].
 *
 * Isolation: every test builds its events under a fresh random organizer id, so no test can observe
 * another test's data and the order they run in does not matter. Every document created is
 * remembered and deleted in [tearDown], which JUnit runs even when an assertion fails.
 */
@RunWith(AndroidJUnit4::class)
class FirestoreEventRepositoryTest {

  private val auth = FirestoreEmulator.auth
  private val firestore = FirestoreEmulator.firestore
  private val teams = FirestoreTeamRepository(firestore, auth)
  private val repository = FirestoreEventRepository(firestore, teams)

  /** Ids of the documents this test created, deleted in [tearDown]. */
  private val createdEventIds = mutableListOf<String>()
  private val createdJoinCodes = mutableListOf<String>()

  /** The teams and their cards written with an event, which deleting the event leaves behind. */
  private val createdPaths = mutableListOf<String>()
  private val organizers = mutableMapOf<String, Account>()

  /** `firestore.rules` only lets signed-in users touch events. */
  @Before
  fun signInAnonymously() = emulatorTest {
    auth.signInForFirestore { auth.signInAnonymously().await() }
  }

  @After
  fun tearDown() = emulatorTest {
    step("cleanup") {
      createdEventIds.forEach { id ->
        FirestoreEmulatorAdmin.deleteDocument("${EventSchema.COLLECTION}/$id")
      }
      createdJoinCodes.forEach { code ->
        FirestoreEmulatorAdmin.deleteDocument("${JoinCodeSchema.COLLECTION}/$code")
      }
      createdPaths.forEach { FirestoreEmulatorAdmin.deleteDocument(it) }
    }
    createdEventIds.clear()
    createdJoinCodes.clear()
    createdPaths.clear()
    auth.signOut()
  }

  @Test
  fun createEvent_generatesANonEmptyIdAndJoinCode() = emulatorTest {
    val created = create(richEvent(uniqueOrganizerId()))

    assertTrue("the generated id must not be empty", created.id.isNotEmpty())
    assertTrue("the generated join code must not be empty", created.joinCode.isNotEmpty())
    assertEquals(JOIN_CODE_LENGTH, created.joinCode.length)

    // Every character must come from the generator's alphabet. A code is read out loud and typed
    // by volunteers, so characters like O/0 and I/1/L must never appear.
    val unexpected = created.joinCode.filterNot { it in JOIN_CODE_ALPHABET }
    assertTrue(
        "join code '${created.joinCode}' uses characters outside the alphabet: '$unexpected'",
        unexpected.isEmpty(),
    )
  }

  @Test
  fun getEvent_returnsTheStoredEventWithEveryDomainField() = emulatorTest {
    val organizerId = uniqueOrganizerId()
    val created = create(richEvent(organizerId))

    val found = repository.getEvent(created.id)

    // Data-class equality covers every field at once, including the generated id and join code.
    assertEquals(created, found)

    // Spelled out as well, so a mapping regression says which field broke.
    checkNotNull(found)
    assertEquals(created.id, found.id)
    assertEquals(created.organizerId, found.organizerId)
    assertEquals("Six stages, 250 volunteers, by the lake.", found.description)
    assertEquals(EventType.MUSIC, found.type)
    assertTrue("a cover must be read back", found.hasCover)
    assertEquals(Instant.parse("2026-07-21T16:00:00Z"), found.startAt)
    assertEquals(Instant.parse("2026-07-26T02:30:00Z"), found.endAt)
    assertEquals("Route de Saint-Cergue 318, 1260 Nyon", found.location.address)
    // checkNotNull rather than !!: a geocoded event must come back with both coordinates set.
    assertEquals(46.3869, checkNotNull(found.location.position?.latitude), COORDINATE_TOLERANCE)
    assertEquals(6.2228, checkNotNull(found.location.position?.longitude), COORDINATE_TOLERANCE)
    assertEquals(2, found.emergencyContacts.size)
    assertEquals(
        EmergencyContact("Site medic", "+41220000001", "Medical"),
        found.emergencyContacts[0],
    )
    assertEquals(EmergencyContact("Night lead", "+41220000002"), found.emergencyContacts[1])
    assertNull("an unset role must stay null", found.emergencyContacts[1].role)
    assertEquals(EventStatus.ONGOING, found.status)
    assertEquals(Instant.parse("2026-01-15T09:00:00Z"), found.createdAt)
  }

  @Test
  fun getEvent_roundTripsAnEventWithoutACoverOrContacts() = emulatorTest {
    // The optional collection and the cover. An empty list must not come back as a missing field.
    val created =
        create(
            richEvent(uniqueOrganizerId()).copy(hasCover = false, emergencyContacts = emptyList())
        )

    val found = repository.getEvent(created.id)

    assertEquals(created, found)
    checkNotNull(found)
    assertFalse("an event without a cover must stay without one", found.hasCover)
    assertTrue("an empty contact list must stay empty", found.emergencyContacts.isEmpty())
  }

  @Test
  fun getEvent_ofAnEventBeingDeleted_readsDeletingAsTrue() = emulatorTest {
    val created = create(richEvent(uniqueOrganizerId()))

    // As its deletion starts, signed in as its organizer since create.
    firestore
        .collection(EventSchema.COLLECTION)
        .document(created.id)
        .update(EventSchema.DELETING, true)
        .await()

    assertEquals(created.copy(deleting = true), repository.getEvent(created.id))
  }

  @Test
  fun getEvent_roundTripsAnEventWithoutCoordinates() = emulatorTest {
    // What the creation screen produces until geocoding exists: an address and no map pin.
    val created =
        create(
            richEvent(uniqueOrganizerId())
                .copy(location = EventLocation("Route de Saint-Cergue 318, 1260 Nyon"))
        )

    val found = repository.getEvent(created.id)

    assertEquals(created, found)
    checkNotNull(found)
    assertEquals("Route de Saint-Cergue 318, 1260 Nyon", found.location.address)
    assertNull("an ungeocoded event must stay without a position", found.location.position)
  }

  @Test
  fun createEvent_doesNotDuplicateTheIdAsADocumentField() = emulatorTest {
    val created = create(richEvent(uniqueOrganizerId()))

    val document =
        firestore.collection(EventSchema.COLLECTION).document(created.id).get(Source.SERVER).await()

    assertEquals("the event id must be the document id", created.id, document.id)
    assertFalse("the id must not be duplicated as a field", document.contains("id"))
  }

  /**
   * Participation lives in `eventParticipants`, so `memberIds` was removed from the event document
   * (#175). The name is spelled out because [EventSchema] no longer declares it, which is the whole
   * point: a test for an absent field has to name that field itself.
   */
  @Test
  fun createEvent_doesNotWriteTheRemovedMemberIdsField() = emulatorTest {
    val created = create(richEvent(uniqueOrganizerId()))

    val document =
        firestore.collection(EventSchema.COLLECTION).document(created.id).get(Source.SERVER).await()

    assertFalse(
        "an event must not carry memberIds: participants live in eventParticipants",
        document.contains("memberIds"),
    )
  }

  @Test
  fun createEvent_withAGivenId_overwritesThatEventInsteadOfDuplicatingIt() = emulatorTest {
    val organizerId = uniqueOrganizerId()
    val event = richEvent(organizerId).copy(id = "event-" + UUID.randomUUID())

    val created = create(event)
    val retried = track(repository.createEvent(event.copy(title = "Retried title")))

    assertEquals(event.id, retried.id)
    // The code reserved by the first attempt is kept, and still opens the event.
    assertEquals(created.joinCode, retried.joinCode)
    assertEquals(event.id, repository.getEventByJoinCode(created.joinCode)?.id)
    assertEquals("Retried title", repository.getEvent(event.id)?.title)
    assertEquals(listOf(event.id), repository.getEventsByOrganizer(organizerId).map { it.id })
  }

  @Test
  fun createEvent_withTeams_writesThemAndTheirCardsUnderTheEvent() = emulatorTest {
    val event = richEvent(uniqueOrganizerId()).copy(id = repository.newEventId())
    val drafted = listOf(draftTeam("Bar"), draftTeam("Logistics"))

    val created = create(event, drafted)

    assertEquals(
        drafted.map { it.copy(eventId = created.id) }.toSet(),
        teams.getTeamsByEvent(created.id).toSet(),
    )
    assertEquals(
        setOf("Bar", "Logistics"),
        teams.getTeamChoices(created.id).map { it.name }.toSet(),
    )
  }

  @Test
  fun createEvent_retriedWithTeams_writesThemAgainInTheSamePlace() = emulatorTest {
    val event = richEvent(uniqueOrganizerId()).copy(id = repository.newEventId())
    val bar = draftTeam("Bar")
    val created = create(event, listOf(bar))

    // A retry after a save the server never confirmed, the team renamed meanwhile.
    val retried = create(event, listOf(bar.copy(name = "Pub")))

    assertEquals(created.joinCode, retried.joinCode)
    assertEquals(listOf(bar.id to "Pub"), teams.getTeamsByEvent(event.id).map { it.id to it.name })
    assertEquals(listOf("Pub"), teams.getTeamChoices(event.id).map { it.name })
  }

  @Test
  fun createEvent_withATeamRefused_writesNeitherTheEventNorItsTeams() = emulatorTest {
    val organizerId = uniqueOrganizerId()
    val event = richEvent(organizerId).copy(id = repository.newEventId())
    // The rules never let a team take the id of the staff channel (#889): the whole commit fails.
    val refused = draftTeam("Staff").copy(id = "staff")
    signIn(organizers.getValue(organizerId))
    createdPaths += teamPaths(event.id, listOf(refused))
    createdEventIds += event.id

    val failure = runCatching {
      repository.createEvent(event, listOf(draftTeam("Bar"), refused))
    }
        .exceptionOrNull()

    assertTrue(
        "expected a refusal, but was: $failure",
        failure is EventRepositoryException.PermissionDenied,
    )
    assertNull(repository.getEvent(event.id))
    assertTrue(repository.getEventsByOrganizer(organizerId).isEmpty())
  }

  @Test
  fun createEvent_withTooManyTeams_writesNothing() = emulatorTest {
    val organizerId = uniqueOrganizerId()
    val event = richEvent(organizerId).copy(id = repository.newEventId())
    signIn(organizers.getValue(organizerId))

    val failure = runCatching {
      repository.createEvent(
          event,
          List(EventRepository.MAX_NEW_TEAMS + 1) { draftTeam("Team $it") },
      )
    }
        .exceptionOrNull()

    assertTrue("expected a refusal, but was: $failure", failure is IllegalArgumentException)
    assertNull(repository.getEvent(event.id))
  }

  @Test
  fun newEventId_returnsAFreshIdThatCreateEventThenUses() = emulatorTest {
    val organizerId = uniqueOrganizerId()
    val id = repository.newEventId()

    val created = create(richEvent(organizerId).copy(id = id))

    assertNotEquals(id, repository.newEventId())
    assertEquals(id, created.id)
    assertEquals(created, repository.getEvent(id))
  }

  @Test
  fun createEvent_neverReusesAnExistingJoinCode() = emulatorTest {
    val organizerId = uniqueOrganizerId()
    // Two repositories seeded identically draw the same first candidate, so the second create has
    // to notice the collision and draw again.
    val first = FirestoreEventRepository(firestore, teams, Random(JOIN_CODE_SEED))
    val second = FirestoreEventRepository(firestore, teams, Random(JOIN_CODE_SEED))

    val firstEvent = track(first.createEvent(richEvent(organizerId)))
    val secondEvent = track(second.createEvent(richEvent(organizerId)))

    assertNotEquals(firstEvent.joinCode, secondEvent.joinCode)
    assertEquals(firstEvent.id, repository.getEventByJoinCode(firstEvent.joinCode)?.id)
    assertEquals(secondEvent.id, repository.getEventByJoinCode(secondEvent.joinCode)?.id)
  }

  @Test
  fun getEvent_returnsNullForAnUnknownId() = emulatorTest {
    assertNull(repository.getEvent("missing-" + UUID.randomUUID()))
  }

  @Test
  fun getEvent_failsLoudlyOnADocumentMissingARequiredField() = emulatorTest {
    val eventId = writeRawEvent { it - EventSchema.TITLE }

    // A document that cannot be mapped is a schema problem, not "no event": returning null, or an
    // Event with a blank title, would hide it.
    assertFailsOnField(eventId, EventSchema.TITLE)
  }

  @Test
  fun getEvent_failsLoudlyOnARequiredFieldWithAWrongType() = emulatorTest {
    // getString would raise a bare Firebase RuntimeException here, which toEvent does not promise
    // and which callers would not recognise as a schema problem.
    val eventId = writeRawEvent { it + (EventSchema.TITLE to 42) }

    assertFailsOnField(eventId, EventSchema.TITLE)
  }

  @Test
  fun getEvent_failsLoudlyOnARequiredTimestampWithAWrongType() = emulatorTest {
    // An instant stored as the string an older tool might have written, rather than as a Timestamp.
    val eventId = writeRawEvent { it + (EventSchema.START_AT to "2026-07-21T16:00:00Z") }

    assertFailsOnField(eventId, EventSchema.START_AT)
  }

  @Test
  fun getEvent_failsLoudlyOnHasCoverWithAWrongType() = emulatorTest {
    // hasCover is optional, so an absent one is legitimate. A value of another type is not:
    // mapping it to false would silently drop the event's cover.
    val eventId = writeRawEvent { it + (EventSchema.HAS_COVER to "yes") }

    assertFailsOnField(eventId, EventSchema.HAS_COVER)
  }

  @Test
  fun getEvent_writtenBeforeTheCoversMoved_readsAsHavingNoCover() = emulatorTest {
    // An event of #920 has an imageUrl and no hasCover: no bucket ever held its cover (#1011).
    val eventId = writeRawEvent {
      it - EventSchema.HAS_COVER + ("imageUrl" to "https://example.org/x.jpg")
    }

    assertEquals(false, repository.getEvent(eventId)?.hasCover)
  }

  @Test
  fun getEvent_mapsAnUnknownTypeToOther() = emulatorTest {
    // A type added by a newer build must not stop this build from reading the event.
    val eventId = writeRawEvent { it + (EventSchema.TYPE to "SPACE_OPERA") }

    assertEquals(EventType.OTHER, repository.getEvent(eventId)?.type)
  }

  @Test
  fun getEvent_failsLoudlyOnAnUnknownStatus() = emulatorTest {
    // Deliberately stricter than the type: EventStatus has no catch-all, and guessing one would
    // either resurrect an archived event or archive a live one.
    val eventId = writeRawEvent { it + (EventSchema.STATUS to "ZOMBIE") }

    assertFailsOnField(eventId, EventSchema.STATUS)
  }

  @Test
  fun getEvent_failsLoudlyOnHalfSetCoordinates() = emulatorTest {
    // A pin at (46.5, nowhere) is not an event waiting to be geocoded, it is a broken document.
    val eventId = writeRawEvent {
      it +
          (EventSchema.LOCATION to
              mapOf(
                  EventSchema.LocationFields.ADDRESS to "Route de Saint-Cergue 318, 1260 Nyon",
                  EventSchema.LocationFields.LATITUDE to 46.5,
                  EventSchema.LocationFields.LONGITUDE to null,
              ))
    }

    assertFailsOnField(eventId, EventSchema.LOCATION)
  }

  @Test
  fun getEvent_failsLoudlyOnACoordinateOutOfRange() = emulatorTest {
    // Like a mission's, the pin must be a point on Earth rather than one the map cannot draw.
    val eventId = writeRawEvent {
      it +
          (EventSchema.LOCATION to
              mapOf(
                  EventSchema.LocationFields.ADDRESS to "Route de Saint-Cergue 318, 1260 Nyon",
                  EventSchema.LocationFields.LATITUDE to 91.0,
                  EventSchema.LocationFields.LONGITUDE to 6.2228,
              ))
    }

    assertFailsOnField(eventId, EventSchema.LOCATION)
  }

  @Test
  fun getEventByJoinCode_returnsTheMatchingEvent() = emulatorTest {
    val created = create(richEvent(uniqueOrganizerId()))

    val found = repository.getEventByJoinCode(created.joinCode)

    assertEquals(created, found)
  }

  @Test
  fun getEventByJoinCode_asAnotherUser_findsTheEventWithoutListingEvents() = emulatorTest {
    val created = create(richEvent(uniqueOrganizerId()))
    auth.signInForFirestore { auth.signInAnonymously().await() }

    assertEquals(created.id, repository.getEventByJoinCode(created.joinCode)?.id)
  }

  @Test
  fun getEventByJoinCode_returnsNullForAnUnknownCode() = emulatorTest {
    // Only twos, which the generator draws once in about a billion codes.
    assertNull(repository.getEventByJoinCode("222222"))
  }

  @Test
  fun getEventByJoinCode_withACodeNeverGenerated_returnsNull() = emulatorTest {
    // Some are not even valid document ids, which Firestore would refuse.
    for (code in listOf("", "AB/CDE", ".", "..", "__AB__", "abc234", "ABC1234")) {
      assertNull(code, repository.getEventByJoinCode(code))
    }
  }

  @Test
  fun getEventsByOrganizer_returnsOnlyTheEventsOfThatOrganizer() = emulatorTest {
    val organizerId = uniqueOrganizerId()
    val otherOrganizerId = uniqueOrganizerId()
    val mine =
        listOf(
            create(richEvent(organizerId).copy(title = "Opening weekend")),
            create(richEvent(organizerId).copy(title = "Closing weekend")),
        )
    val theirs = create(richEvent(otherOrganizerId))
    // Only the organizer lists their events.
    signIn(organizers.getValue(organizerId))

    val found = repository.getEventsByOrganizer(organizerId)

    assertEquals(mine.map { it.id }.toSet(), found.map { it.id }.toSet())
    assertTrue("another organizer's event leaked in", found.none { it.id == theirs.id })
    assertTrue(found.all { it.organizerId == organizerId })
  }

  @Test
  fun getEventsByOrganizer_returnsAnEmptyListForAnOrganizerWithoutEvents() = emulatorTest {
    // A fresh id no event was ever created under, so "no events" cannot be confused with "the
    // other tests' events were cleaned up".
    assertEquals(emptyList<Event>(), repository.getEventsByOrganizer(uniqueOrganizerId()))
  }

  @Test
  fun getEventsByOrganizerFromServer_findsAnEventThisDeviceNeverCached() = emulatorTest {
    // Leaves that organizer signed in, and only the organizer lists their events.
    val organizerId = uniqueOrganizerId()
    val document = firestore.collection(EventSchema.COLLECTION).document()
    createdEventIds += document.id
    // Written past the SDK, so this device has never read or written the document and its cache
    // cannot hold it: no repository call could arrange that.
    step("write") {
      FirestoreEmulatorAdmin.createDocument(
          "${EventSchema.COLLECTION}/${document.id}",
          richEvent(organizerId).toFirestoreMap(),
      )
    }
    // The precondition, asked of the cache alone: getEventsByOrganizer reads the server too, so it
    // would answer the same whether the cache held the event or not.
    val cached =
        step("read the cache") {
          firestore
              .collection(EventSchema.COLLECTION)
              .whereEqualTo(EventSchema.ORGANIZER_ID, organizerId)
              .get(Source.CACHE)
              .await()
        }
    assertEquals(emptyList<String>(), cached.documents.map { it.id })

    val found = repository.getEventsByOrganizerFromServer(organizerId)

    assertEquals(listOf(document.id), found.map { it.id })
  }

  /** Creates [event] through the repository and remembers it for cleanup. */
  private suspend fun create(event: Event, teams: List<Team> = emptyList()): Event {
    signIn(organizers.getValue(event.organizerId))
    return step("create") { track(repository.createEvent(event, teams)) }
        .also { createdPaths += teamPaths(it.id, teams) }
  }

  /** The documents of [teams] under the event [eventId], and of their public cards. */
  private fun teamPaths(eventId: String, teams: List<Team>): List<String> = teams.flatMap { team ->
    listOf(TeamSchema.COLLECTION, PublicTeamSchema.COLLECTION).map {
      "${EventSchema.COLLECTION}/$eventId/$it/${team.id}"
    }
  }

  /** A team set up while creating an event: no event yet, nor manager, nor members. */
  private fun draftTeam(name: String) =
      Team(
          id = UUID.randomUUID().toString(),
          eventId = "",
          name = name,
          description = "What $name does",
          icon = "star",
          createdAt = Instant.parse("2026-06-01T08:00:00Z"),
      )

  private fun track(event: Event): Event = event.also {
    createdEventIds += it.id
    createdJoinCodes += it.joinCode
  }

  /**
   * Writes an event document straight to Firestore, bypassing the repository, and returns its id.
   *
   * No repository call can write a malformed document, but a schema change or a hand edit in the
   * console can, so the mapping tests derive theirs from [richEvent]'s valid document body.
   */
  private suspend fun writeRawEvent(body: (Map<String, Any?>) -> Map<String, Any?>): String {
    val document = firestore.collection(EventSchema.COLLECTION).document()
    createdEventIds += document.id
    val organizerId = uniqueOrganizerId()
    step("write") { document.set(body(richEvent(organizerId).toFirestoreMap())).await() }
    return document.id
  }

  /** Asserts that reading [eventId] fails loudly and that the failure names [field]. */
  private suspend fun assertFailsOnField(eventId: String, field: String) {
    val failure = runCatching { repository.getEvent(eventId) }.exceptionOrNull()

    assertTrue(
        "a malformed document must fail with IllegalStateException, but was: $failure",
        failure is IllegalStateException,
    )
    assertTrue(
        "the failure must name the offending field, but said: ${failure?.message}",
        failure?.message?.contains(field) == true,
    )
  }

  private fun uniqueOrganizerId(): String = runBlocking {
    val account = createTestAccount("organizer")
    organizers[account.uid] = account
    account.uid
  }

  /**
   * An event exercising every non-trivial mapping: a nested location, two emergency contacts (one
   * without a role), a non-null image, a non-default status, and three instants.
   *
   * The instants are whole seconds on purpose: Firestore keeps microseconds, so a sub-microsecond
   * [Instant] would not survive the round trip.
   */
  private fun richEvent(organizerId: String) =
      Event(
          organizerId = organizerId,
          title = "Lakeside Festival",
          description = "Six stages, 250 volunteers, by the lake.",
          type = EventType.MUSIC,
          hasCover = true,
          startAt = Instant.parse("2026-07-21T16:00:00Z"),
          endAt = Instant.parse("2026-07-26T02:30:00Z"),
          location =
              EventLocation("Route de Saint-Cergue 318, 1260 Nyon", GeoPosition(46.3869, 6.2228)),
          emergencyContacts =
              listOf(
                  EmergencyContact("Site medic", "+41220000001", "Medical"),
                  EmergencyContact("Night lead", "+41220000002"),
              ),
          status = EventStatus.ONGOING,
          createdAt = Instant.parse("2026-01-15T09:00:00Z"),
      )

  private companion object {
    const val COORDINATE_TOLERANCE = 1e-9
    const val JOIN_CODE_SEED = 20260705

    /**
     * The alphabet [FirestoreEventRepository] draws join codes from: upper-case letters and digits
     * without the pairs users misread when typing a code, so no `0`/`O` and no `1`/`I`/`L`.
     *
     * Repeated characters are legitimate: `MMMMMM` is a code the generator can produce, `OOOOOO` is
     * not. Kept here rather than read from the repository, whose constants are private, so that
     * widening the alphabet in production fails this test and has to be a deliberate decision.
     */
    const val JOIN_CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
    const val JOIN_CODE_LENGTH = 6
  }
}
