// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.report

/**
 * Errors thrown by [ReportRepository]. Implementations translate their backend errors into these,
 * so ViewModels can handle failures without depending on Firebase.
 */
sealed class ReportRepositoryException(message: String, cause: Throwable? = null) :
    Exception(message, cause) {

  /** The user may not do this: nobody is signed in, or they are not the event's organizer. */
  class NotAllowed(cause: Throwable? = null) :
      ReportRepositoryException("Access to the reports is not allowed", cause)

  /** The backend could not be reached, typically because the device is offline. */
  class Unavailable(cause: Throwable? = null) :
      ReportRepositoryException("The reports are unavailable", cause)

  /**
   * Any other failure: a backend error that is neither a refusal nor an outage, or an id no
   * document can have, such as an empty one or one holding a `/`.
   */
  class Unknown(cause: Throwable? = null) :
      ReportRepositoryException("Unexpected error while accessing the reports", cause)
}
