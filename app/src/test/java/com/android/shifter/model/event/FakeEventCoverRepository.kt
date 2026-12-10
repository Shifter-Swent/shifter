// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.event

/**
 * In-memory [EventCoverRepository] for unit tests.
 *
 * @property failure when set, every call throws it, to simulate a backend error.
 */
class FakeEventCoverRepository(var failure: Exception? = null) : EventCoverRepository {

  /** The covers stored so far, keyed by the id of their event. */
  val covers = mutableMapOf<String, ByteArray>()

  override suspend fun upload(eventId: String, image: ByteArray) {
    failure?.let { throw it }
    covers[eventId] = image
  }

  override suspend fun getCover(eventId: String): ByteArray? {
    failure?.let { throw it }
    return covers[eventId]
  }

  override suspend fun delete(eventId: String) {
    failure?.let { throw it }
    covers.remove(eventId)
  }

  /** Keeps every cover: the fake does not record who uploaded each one. */
  override suspend fun deleteOrphans(organizerId: String) {
    failure?.let { throw it }
  }
}
