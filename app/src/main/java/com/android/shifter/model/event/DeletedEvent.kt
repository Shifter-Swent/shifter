// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.event

import java.time.Instant

/**
 * The notice an event's deletion leaves to a member who was in it, so the event does not vanish
 * from their events without a reason. It keeps only what a card needs, since the event itself is
 * gone.
 *
 * @property eventId the deleted event.
 * @property title its title when it was deleted.
 * @property startAt when it was to start.
 * @property endAt when it was to end; the notice is of no use after it.
 */
data class DeletedEvent(
    val eventId: String,
    val title: String,
    val startAt: Instant,
    val endAt: Instant,
)
