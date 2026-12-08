// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.event

/**
 * Errors thrown by [EventCoverRepository] when the backend fails. Implementations translate their
 * backend errors into these, so ViewModels can handle failures without depending on Firebase.
 */
sealed class EventCoverRepositoryException(message: String, cause: Throwable? = null) :
    Exception(message, cause) {

  /** The signed-in user may not write this cover, or nobody is signed in. */
  class PermissionDenied(cause: Throwable? = null) :
      EventCoverRepositoryException("Access to the event cover was denied", cause)

  /** The backend could not be reached in time, typically because the device is offline. */
  class Unavailable(cause: Throwable? = null) :
      EventCoverRepositoryException("The cover storage is unavailable", cause)

  /** Any other backend failure. */
  class Unknown(cause: Throwable? = null) :
      EventCoverRepositoryException("Unexpected error while storing the event cover", cause)
}
