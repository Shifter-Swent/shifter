// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.e2e

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.e2e.EndToEndDriver.GoogleAccount
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.model.user.PUBLIC_PROFILES_COLLECTION
import com.swent.shifter.model.user.USERS_COLLECTION
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Deleting the account from Settings, through the screens and the production repositories on the
 * Auth and Firestore emulators (#690).
 *
 * A volunteer signs in, deletes their account from Settings and lands on sign-in. Firestore is read
 * to check the policy of #688: the private profile is gone and the public one is a tombstone. The
 * same Google account then signs in again and is a new user, asked for the terms and its mode as on
 * a first sign-in, with a user id of its own.
 */
@RunWith(AndroidJUnit4::class)
class AccountDeletionEndToEndTest {

  @get:Rule val composeTestRule = createAndroidComposeRule<ComponentActivity>()

  private val app = EndToEndDriver(composeTestRule)

  private val volunteer = GoogleAccount("Vera")

  @After
  fun tearDown() {
    app.cleanUp()
  }

  @Test
  fun deletingTheAccount_endsTheSessionAndTheNextSignInStartsOver() {
    app.launchApp()
    val deleted = app.signInAs(volunteer)

    app.deleteAccount(volunteer)
    // Registered as soon as it exists, so a failing assertion below still leaves the run clean.
    app.createdPaths += "deletionRequests/$deleted"

    runBlocking {
      assertFalse(
          "the private profile is deleted",
          FirestoreEmulatorAdmin.documentExists("$USERS_COLLECTION/$deleted"),
      )
      // Kept as a tombstone, which is what refuses the account the app and keeps its uid taken.
      assertTrue(
          "the public profile stays as a tombstone",
          FirestoreEmulatorAdmin.documentExists("$PUBLIC_PROFILES_COLLECTION/$deleted"),
      )
    }

    // Asked for the terms and the mode again, as a first sign-in, and under another user id.
    val created = app.signInAs(volunteer)
    assertNotEquals("the same Google account comes back as a new user", deleted, created)
  }
}
