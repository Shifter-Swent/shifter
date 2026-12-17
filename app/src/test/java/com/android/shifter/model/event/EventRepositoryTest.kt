// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.event

import com.swent.shifter.model.team.Team
import java.time.Instant
import java.util.UUID
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * The default members of [EventRepository], called on [FakeEventRepository], which does not
 * override them: what runs is the interface's code, not the fake's. Then what
 * [EventRepository.requireNewTeams] lets an event be created with (#415).
 */
class EventRepositoryTest {

  @Test
  fun newEventId_byDefault_drawsAFreshUuid() {
    val repository: EventRepository = FakeEventRepository()

    val id = repository.newEventId()

    UUID.fromString(id)
    assertNotEquals(id, repository.newEventId())
  }

  private fun team(id: String = "team-1") =
      Team(
          id = id,
          eventId = "",
          name = "Bar",
          description = "Serves the drinks",
          icon = "bar",
          createdAt = Instant.EPOCH,
      )

  @Test
  fun requireNewTeams_upToTheMost_accepts() {
    EventRepository.requireNewTeams(emptyList())
    EventRepository.requireNewTeams(List(EventRepository.MAX_NEW_TEAMS) { team("team-$it") })
  }

  @Test
  fun requireNewTeams_withOneTooMany_refuses() {
    assertThrows(IllegalArgumentException::class.java) {
      EventRepository.requireNewTeams(List(EventRepository.MAX_NEW_TEAMS + 1) { team("team-$it") })
    }
  }

  @Test
  fun requireNewTeams_withABlankId_refuses() {
    assertThrows(IllegalArgumentException::class.java) {
      EventRepository.requireNewTeams(listOf(team(id = " ")))
    }
  }

  @Test
  fun requireNewTeams_withAManagerOrMembers_refuses() {
    assertThrows(IllegalArgumentException::class.java) {
      EventRepository.requireNewTeams(listOf(team().copy(managerId = "manager-1")))
    }
    assertThrows(IllegalArgumentException::class.java) {
      EventRepository.requireNewTeams(listOf(team().copy(memberIds = listOf("volunteer-1"))))
    }
  }
}
