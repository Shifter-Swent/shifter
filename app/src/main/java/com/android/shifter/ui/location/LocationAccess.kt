// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.location

import com.swent.shifter.model.location.LocationStatus

/** What the location permission UI shows, from the provider's status and the permission dialog. */
enum class LocationAccess {
  /** The permission was never asked in this screen: explain why it is needed and ask. */
  NOT_REQUESTED,

  /** The user refused, but the permission can be asked again. */
  DENIED,

  /**
   * Only the approximate location was granted, which cannot tell if one is in a mission's zone, and
   * the dialog can still ask for the precise one.
   */
  APPROXIMATE_ONLY,

  /**
   * Only the approximate location was granted, the dialog for the precise one was already tried
   * from the card and the precise location is still refused: only the app settings can turn it on.
   */
  APPROXIMATE_ONLY_FOR_GOOD,

  /** The user refused for good: the dialog no longer shows, only the app settings can grant it. */
  PERMANENTLY_DENIED,

  /** The permission is granted but location services are turned off. */
  LOCATION_OFF,

  /** Positions are delivered: nothing to show. */
  GRANTED,
}

/**
 * Tells which [LocationAccess] to show. Android only says whether to show a rationale, which is
 * false both before the first request and once the user refused for good, so [requested] tells the
 * two apart. A granted approximate location means the user was already asked, so it needs no
 * [requested], and it always says that only the precise location is missing (#750).
 *
 * With only the approximate location, the rationale is false too after choosing "Approximate" in
 * the first dialog, though Android still shows the dialog for the precise one once, until the user
 * keeps the approximate location there. Android does not tell the two apart, so [preciseRequested]
 * does: the card tries that dialog once before it sends the user to the settings.
 *
 * @param requested whether the permission dialog was already shown in this screen.
 * @param shouldShowRationale `shouldShowRequestPermissionRationale` for the precise location.
 * @param approximateGranted whether the approximate location permission is granted.
 * @param preciseRequested whether the dialog was shown in this screen while only the approximate
 *   location was granted.
 */
fun locationAccess(
    status: LocationStatus,
    requested: Boolean,
    shouldShowRationale: Boolean,
    approximateGranted: Boolean,
    preciseRequested: Boolean,
): LocationAccess =
    when {
      status == LocationStatus.GRANTED -> LocationAccess.GRANTED
      status == LocationStatus.LOCATION_OFF -> LocationAccess.LOCATION_OFF
      approximateGranted ->
          if (shouldShowRationale || !preciseRequested) LocationAccess.APPROXIMATE_ONLY
          else LocationAccess.APPROXIMATE_ONLY_FOR_GOOD
      !requested -> LocationAccess.NOT_REQUESTED
      shouldShowRationale -> LocationAccess.DENIED
      else -> LocationAccess.PERMANENTLY_DENIED
    }
