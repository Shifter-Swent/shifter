// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState

/**
 * Opens a picker for one photo, which reports the photo chosen, if any, to the callback it was
 * remembered with. A screen takes one as a parameter, so a test gives it a fake rather than the
 * system's picker, which it cannot drive.
 */
fun interface PhotoPicker {
  fun pick()
}

/**
 * Builds the [PhotoPicker] a screen uses, given what to do with the URI of the photo chosen. The
 * screens default to [rememberSystemPhotoPicker]; a test passes its own.
 */
typealias PhotoPickerFactory = @Composable (onPicked: (String) -> Unit) -> PhotoPicker

/**
 * The Android Photo Picker, images only, which needs no storage permission: [onPicked] gets the URI
 * of the photo chosen, readable by the app until it is stopped, or for longer once the app takes
 * that right with `ContentResolver.takePersistableUriPermission`. Leaving the picker without a
 * photo calls nothing.
 */
@Composable
fun rememberSystemPhotoPicker(onPicked: (String) -> Unit): PhotoPicker {
  val currentOnPicked by rememberUpdatedState(onPicked)
  val launcher =
      rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        uri?.let { currentOnPicked(it.toString()) }
      }
  return remember(launcher) {
    PhotoPicker { launcher.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }
  }
}
