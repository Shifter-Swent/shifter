// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.notification

import com.swent.shifter.R
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventLocation
import com.swent.shifter.model.event.EventRepository
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.event.FakeEventRepository
import com.swent.shifter.model.mission.FakeMissionRepository
import com.swent.shifter.model.mission.Mission
import com.swent.shifter.model.mission.MissionRepository
import com.swent.shifter.model.user.UserMode
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Covers, through [OpenSpots.run], which missions are short (the 24 h window, started, full,
 * completed), and what is shown: each short mission once, forgotten once it is full again or has
 * started, so its notification is removed, again once it was full then short again, the other
 * events' missions when one event's cannot be read, every failure reported when several cannot, and
 * nothing marked when a text fails.
 */
class OpenSpotsTest {

  /** 08:00 in Zurich, where the texts are written, so a mission at 08:00 UTC reads "09:00". */
  private val now = Instant.parse("2026-11-21T07:00:00Z")

  private val texts = FakeNotificationTexts(ZoneId.of("Europe/Zurich"))

  private val eventRepository = FakeEventRepository()

  private val missionRepository = FakeMissionRepository(Clock.fixed(now, ZoneOffset.UTC))

  private val seen = InMemorySeenStore()

  private val openSpots = OpenSpots(eventRepository, missionRepository, texts)

  private fun mission(
      startAt: Instant = now + Duration.ofHours(1),
      volunteersNeeded: Int = 2,
      assigneeIds: List<String> = emptyList(),
      completed: Boolean = false,
      eventId: String = "event-1",
      title: String = "Set up the stands",
  ) =
      Mission(
          eventId = eventId,
          title = title,
          description = "",
          teamId = "team",
          volunteersNeeded = volunteersNeeded,
          startAt = startAt,
          endAt = startAt + Duration.ofHours(2),
          assigneeIds = assigneeIds,
          createdAt = now - Duration.ofDays(7),
          completed = completed,
      )

  private suspend fun createEvent(
      organizerId: String = "organizer",
      title: String = "Food drive",
      endAt: Instant = now + Duration.ofDays(2),
  ) =
      eventRepository.createEvent(
          Event(
              organizerId = organizerId,
              title = title,
              description = "",
              type = EventType.MARKET,
              startAt = endAt - Duration.ofDays(3),
              endAt = endAt,
              location = EventLocation("Rue du Marché 1, Lausanne"),
              createdAt = now - Duration.ofDays(30),
          )
      )

  /** Whether a first run notifies [mission], created in an event of the organizer. */
  private suspend fun notifies(mission: Mission): Boolean {
    createEvent()
    val created = missionRepository.createMission(mission).value
    return openSpots.run("organizer", now, seen).any { it.key == created.id }
  }

  @Test
  fun run_withAMissionAtExactly24h_notifiesIt() = runTest {
    assertTrue(notifies(mission(startAt = now + Duration.ofHours(24))))
  }

  @Test
  fun run_withAMissionAfter24h_staysSilent() = runTest {
    assertFalse(notifies(mission(startAt = now + Duration.ofHours(24).plusSeconds(1))))
  }

  @Test
  fun run_withAMissionStartingNow_notifiesIt() = runTest {
    assertTrue(notifies(mission(startAt = now)))
  }

  @Test
  fun run_withAStartedMission_staysSilent() = runTest {
    assertFalse(notifies(mission(startAt = now - Duration.ofMinutes(1))))
  }

  @Test
  fun run_withAFullMission_staysSilent() = runTest {
    assertFalse(notifies(mission(assigneeIds = listOf("alice", "bob"))))
  }

  @Test
  fun run_withACompletedMission_staysSilent() = runTest {
    assertFalse(notifies(mission(completed = true)))
  }

  @Test
  fun run_withAShortMission_notifiesItOnce() = runTest {
    val event = createEvent()
    val created =
        missionRepository
            .createMission(mission(startAt = Instant.parse("2026-11-21T08:00:00Z")))
            .value

    val shown = openSpots.run("organizer", now, seen)

    assertEquals(
        listOf(
            AppNotification(
                kind = NotificationKind.OPEN_SPOTS,
                key = created.id,
                title = "Food drive",
                text = "${R.plurals.notification_open_spots_text}#2[Set up the stands, 09:00, 2]",
                at = now,
                target =
                    NotificationTarget.Mission(
                        event.id,
                        "Food drive",
                        UserMode.ORGANIZER,
                        created.id,
                    ),
            )
        ),
        shown,
    )
    assertEquals(emptyList<AppNotification>(), openSpots.run("organizer", now, seen))
  }

  @Test
  fun run_withOneSpotLeft_usesTheSingular() = runTest {
    createEvent()
    missionRepository.createMission(mission(assigneeIds = listOf("alice")))

    val shown = openSpots.run("organizer", now, seen)

    assertEquals(
        "${R.plurals.notification_open_spots_text}#1[Set up the stands, 09:00, 1]",
        shown.single().text,
    )
  }

  @Test
  fun run_afterFullThenShortAgain_showsItAgain() = runTest {
    val event = createEvent()
    val created = missionRepository.createMission(mission(volunteersNeeded = 1)).value
    openSpots.run("organizer", now, seen)

    missionRepository.updateAssignees(event.id, created.id, listOf("alice"))
    assertEquals(emptyList<AppNotification>(), openSpots.run("organizer", now, seen))
    missionRepository.updateAssignees(event.id, created.id, emptyList())

    assertEquals(listOf(created.id), openSpots.run("organizer", now, seen).map { it.key })
  }

  @Test
  fun run_withAMissionFullAgain_forgetsIt() = runTest {
    val event = createEvent()
    val created = missionRepository.createMission(mission(volunteersNeeded = 1)).value
    openSpots.run("organizer", now, seen)
    missionRepository.updateAssignees(event.id, created.id, listOf("alice"))

    openSpots.run("organizer", now, seen)

    assertFalse(seen.wasShown(created.id))
  }

  @Test
  fun run_withAMissionStartedSinceItWasShown_forgetsIt() = runTest {
    createEvent()
    val created = missionRepository.createMission(mission(startAt = now)).value
    openSpots.run("organizer", now, seen)

    assertEquals(
        emptyList<AppNotification>(),
        openSpots.run("organizer", now + Duration.ofMinutes(1), seen),
    )
    assertFalse(seen.wasShown(created.id))
  }

  @Test
  fun run_withSeveralEvents_notifiesEachShortMission() = runTest {
    val first = createEvent(title = "Food drive")
    val second = createEvent(title = "Flea market")
    missionRepository.createMission(mission(eventId = first.id, title = "Set up the stands"))
    missionRepository.createMission(mission(eventId = second.id, title = "Sell the books"))
    missionRepository.createMission(mission(eventId = second.id, assigneeIds = listOf("a", "b")))

    val shown = openSpots.run("organizer", now, seen)

    assertEquals(listOf("Food drive", "Flea market"), shown.map { it.title })
  }

  @Test
  fun run_withAnotherOrganizersEvent_showsNothing() = runTest {
    val event = createEvent(organizerId = "someone-else")
    missionRepository.createMission(mission(eventId = event.id))

    assertEquals(emptyList<AppNotification>(), openSpots.run("organizer", now, seen))
  }

  @Test
  fun run_withAnEventOver_doesNotReadItsMissions() = runTest {
    val event = createEvent(endAt = now - Duration.ofHours(1))
    // A short mission left in the window, which would be shown if the event were read.
    missionRepository.createMission(mission(eventId = event.id))

    assertEquals(emptyList<AppNotification>(), openSpots.run("organizer", now, seen))
  }

  @Test
  fun run_whenOneEventsMissionsFail_notifiesTheOtherEvents() = runTest {
    val malformed = createEvent(title = "Test1")
    val readable = createEvent(title = "Food drive")
    val created = missionRepository.createMission(mission(eventId = readable.id)).value
    missionRepository.createMission(mission(eventId = malformed.id))
    val failure = IllegalStateException("missing or invalid 'completed' field")
    val failing =
        object : MissionRepository by missionRepository {
          override suspend fun getMissionsByEvent(eventId: String): List<Mission> =
              if (eventId == malformed.id) throw failure
              else missionRepository.getMissionsByEvent(eventId)
        }

    val thrown = runCatching {
      OpenSpots(eventRepository, failing, texts).run("organizer", now, seen)
    }
        .exceptionOrNull()

    assertTrue(thrown is PartialCheckException)
    val partial = thrown as PartialCheckException
    assertSame(failure, partial.cause)
    assertEquals(listOf(created.id), partial.notifications.map { it.key })
    assertTrue(seen.wasShown(created.id))
  }

  @Test
  fun run_whenSeveralEventsMissionsFail_reportsEveryFailure() = runTest {
    val first = createEvent(title = "Test1")
    val second = createEvent(title = "Test2")
    val failures =
        mapOf(
            first.id to IllegalStateException("missing or invalid 'completed' field"),
            second.id to IllegalStateException("missing or invalid 'startAt' field"),
        )
    val failing =
        object : MissionRepository by missionRepository {
          override suspend fun getMissionsByEvent(eventId: String): List<Mission> =
              throw failures.getValue(eventId)
        }

    val thrown = runCatching {
      OpenSpots(eventRepository, failing, texts).run("organizer", now, seen)
    }
        .exceptionOrNull()

    val cause = (thrown as PartialCheckException).cause
    assertSame(failures.getValue(first.id), cause)
    assertEquals(listOf(failures.getValue(second.id)), cause?.suppressed?.toList())
  }

  @Test
  fun run_whenCancelledWhileReadingMissions_stopsAtOnce() = runTest {
    createEvent(title = "Food drive")
    createEvent(title = "Flea market")
    var reads = 0
    val cancelled =
        object : MissionRepository by missionRepository {
          override suspend fun getMissionsByEvent(eventId: String): List<Mission> {
            reads++
            throw CancellationException("stopped")
          }
        }

    val thrown = runCatching {
      OpenSpots(eventRepository, cancelled, texts).run("organizer", now, seen)
    }
        .exceptionOrNull()

    assertTrue(thrown is CancellationException)
    // The second event is never read: the cancellation is not caught like a failure.
    assertEquals(1, reads)
  }

  @Test
  fun run_whenTheEventsCannotBeRead_throwsTheFailure() = runTest {
    val failure = IOException("offline")
    val failing =
        object : EventRepository by eventRepository {
          override suspend fun getEventsByOrganizer(organizerId: String): List<Event> =
              throw failure
        }

    val thrown = runCatching {
      OpenSpots(failing, missionRepository, texts).run("organizer", now, seen)
    }
        .exceptionOrNull()

    assertSame(failure, thrown)
  }

  @Test
  fun run_whenALaterTextFails_marksNothing() = runTest {
    createEvent()
    val first = missionRepository.createMission(mission(title = "Set up the stands")).value
    missionRepository.createMission(mission(title = "Sell the books"))
    // Writes the first text, then fails on the second, like a malformed translation.
    val failingTexts =
        object : NotificationTexts by texts {
          private var calls = 0

          override fun plural(id: Int, count: Int, vararg args: Any): String {
            if (++calls > 1) throw IllegalStateException("bad translation")
            return texts.plural(id, count, *args)
          }
        }

    val result = runCatching {
      OpenSpots(eventRepository, missionRepository, failingTexts).run("organizer", now, seen)
    }

    assertTrue(result.exceptionOrNull() is IllegalStateException)
    assertFalse(seen.wasShown(first.id))
  }
}
