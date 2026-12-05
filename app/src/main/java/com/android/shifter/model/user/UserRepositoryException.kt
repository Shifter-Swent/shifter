// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.user

/**
 * Errors thrown by [UserRepository], and by the account deletion built on it ([OwnsEvents]).
 * Implementations translate their backend errors into these, so ViewModels can handle failures
 * without depending on Firebase.
 */
sealed class UserRepositoryException(message: String, cause: Throwable? = null) :
    Exception(message, cause) {

  /** The signed-in user is not allowed to access this profile. */
  class PermissionDenied(cause: Throwable? = null) :
      UserRepositoryException("Access to the user profile was denied", cause)

  /** The backend could not be reached, typically because the device is offline. */
  class Unavailable(cause: Throwable? = null) :
      UserRepositoryException("The user profile service is unavailable", cause)

  /**
   * The account started being deleted and the deletion was never finished: the public profile is a
   * tombstone and the private one is gone. Signing in cannot create a profile again, so the user is
   * asked to finish the deletion instead.
   *
   * Sign-in does not reach this yet: `SignInViewModel` reads the profile with
   * [UserRepository.getUser] first, and a missing one sends the user to the choice of a mode, where
   * `ChooseModeViewModel` calls [UserRepository.getOrCreateUser] and this is thrown. #690 moves the
   * check before that, so the deletion is offered to be finished instead.
   */
  class DeletionInProgress(cause: Throwable? = null) :
      UserRepositoryException("This account is being deleted", cause)

  /**
   * The account still owns the events [eventIds], so [AccountDeletion] refuses to delete it: an
   * event whose organizer is gone can no longer be run or deleted by anyone. The way out is the
   * same in both cases — delete those events, which their organizer still may, then run the
   * deletion again — but what to tell the user is not: [alreadyStarted] says the tombstone is
   * already committed, so the account can no longer be kept, while without it nothing has been
   * written yet.
   */
  class OwnsEvents(val eventIds: List<String>, val alreadyStarted: Boolean) :
      UserRepositoryException("This account still owns ${eventIds.size} event(s)")

  /** Any other failure. */
  class Unknown(cause: Throwable? = null) :
      UserRepositoryException("Unexpected error while accessing the user profile", cause)
}
