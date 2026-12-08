// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.event

/**
 * In-memory [EventCoverRepository] for unit tests.
 *
 * @property organizerId the signed-in user, whose covers [upload] stores.
 * @property failure when set, every call throws it, to simulate a backend error.
 */
class FakeEventCoverRepository(
    var organizerId: String = "organizer",
    var failure: Exception? = null,
) : EventCoverRepository {

  /** The covers stored so far, keyed by their path, `eventCovers/{organizerId}/{eventId}.jpg`. */
  val covers = mutableMapOf<String, ByteArray>()

  override suspend fun upload(eventId: String, image: ByteArray): String {
    failure?.let { throw it }
    val path = pathOf(eventId, organizerId)
    covers[path] = image
    return "https://covers.test/$path"
  }

  override suspend fun delete(eventId: String, organizerId: String) {
    failure?.let { throw it }
    covers.remove(pathOf(eventId, organizerId))
  }

  /** Where the cover of the event [eventId] organized by [organizerId] is stored. */
  fun pathOf(eventId: String, organizerId: String) = "eventCovers/$organizerId/$eventId.jpg"
}
