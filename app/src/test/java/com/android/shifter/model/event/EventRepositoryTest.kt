// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.event

import java.util.UUID
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * The default members of [EventRepository], called on [FakeEventRepository], which does not
 * override them: what runs is the interface's code, not the fake's.
 */
class EventRepositoryTest {

  @Test
  fun newEventId_byDefault_drawsAFreshUuid() {
    val repository: EventRepository = FakeEventRepository()

    val id = repository.newEventId()

    UUID.fromString(id)
    assertNotEquals(id, repository.newEventId())
  }
}
