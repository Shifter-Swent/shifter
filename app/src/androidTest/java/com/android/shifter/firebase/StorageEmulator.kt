// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.firebase

import com.google.firebase.storage.FirebaseStorage

/**
 * The Cloud Storage emulator used by instrumented tests, reached like [FirestoreEmulator] through
 * the host's loopback interface. It enforces `storage.rules` and reads who is signed in from the
 * shared FirebaseAuth instance, so tests sign in through [FirestoreEmulator.auth].
 *
 * Instrumented tests must go through [storage] and never through `FirebaseStorage.getInstance()`
 * directly, so that they never upload to the production bucket.
 */
object StorageEmulator {

  /** Must stay in sync with `emulators.storage.port` in `firebase.json`. */
  const val PORT = 9199

  /**
   * The Storage instance every instrumented test should use, wired to the emulator. `useEmulator`
   * may only be called once per process, before any use, so the instance is created lazily.
   */
  val storage: FirebaseStorage by
      lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        FirebaseStorage.getInstance().apply { useEmulator(FirestoreEmulator.HOST, PORT) }
      }
}
