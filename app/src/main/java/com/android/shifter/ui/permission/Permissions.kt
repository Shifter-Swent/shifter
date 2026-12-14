// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.permission

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/** Whether this app holds [permission], e.g. `Manifest.permission.CAMERA`. */
internal fun Context.hasPermission(permission: String): Boolean =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

/**
 * Whether Android would still show the dialog of [permission] with a rationale, i.e. the user
 * refused it once without blocking it. Always false without an activity, e.g. in a preview or a
 * test that only has a plain `Context`.
 */
internal fun Activity?.shouldShowRationale(permission: String): Boolean =
    this != null && ActivityCompat.shouldShowRequestPermissionRationale(this, permission)

/**
 * Whether Android shows Shifter's notifications: false with the permission refused on Android 13+,
 * or with every notification of the app turned off. The same rule as `AndroidNotifier.canShow()`,
 * which the engine reads before posting: the Settings banner (#764) is right only while both agree,
 * so change them together.
 */
internal fun Context.notificationsEnabled(): Boolean =
    NotificationManagerCompat.from(this).areNotificationsEnabled()
