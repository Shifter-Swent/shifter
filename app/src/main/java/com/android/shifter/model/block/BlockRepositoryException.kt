// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.block

/**
 * Errors thrown by [BlockRepository]. Implementations translate their backend errors into these, so
 * ViewModels can handle failures without depending on Firebase.
 */
sealed class BlockRepositoryException(message: String, cause: Throwable? = null) :
    Exception(message, cause) {

  /** The signed-in user may not read this list: it is someone else's. */
  class NotAllowed(cause: Throwable? = null) :
      BlockRepositoryException("Access to the blocked people is not allowed", cause)

  /** The backend could not be reached, typically because the device is offline. */
  class Unavailable(cause: Throwable? = null) :
      BlockRepositoryException("The blocked people are unavailable", cause)

  /**
   * Any other failure: a backend error that is neither a refusal nor an outage, a stored block that
   * cannot be read, or an id no user can have, such as an empty one or one holding a `/`.
   */
  class Unknown(cause: Throwable? = null) :
      BlockRepositoryException("Unexpected error while accessing the blocked people", cause)
}
