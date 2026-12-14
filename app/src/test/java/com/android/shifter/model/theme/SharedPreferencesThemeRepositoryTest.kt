// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.model.theme

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Covers the theme kept on the phone: what is read back from the file, and what a file that cannot
 * be written does.
 */
@RunWith(RobolectricTestRunner::class)
class SharedPreferencesThemeRepositoryTest {

  private val context: Context = ApplicationProvider.getApplicationContext()

  private val preferences: SharedPreferences =
      context.getSharedPreferences("theme_test", Context.MODE_PRIVATE)

  @Before
  fun setUp() {
    preferences.edit().clear().commit()
  }

  @Test
  fun choice_withNothingKeptOrAThemeItDoesNotKnow_isTheSystemTheme() {
    assertEquals(ThemeChoice.SYSTEM, SharedPreferencesThemeRepository(preferences).choice.value)

    // A file written by another version of the app, or by hand, never leaves the app themeless.
    preferences.edit().putString("choice", "SEPIA").commit()

    assertEquals(ThemeChoice.SYSTEM, SharedPreferencesThemeRepository(preferences).choice.value)
  }

  @Test
  fun choose_keepsTheThemeAndAppliesIt() = runTest {
    val repository = SharedPreferencesThemeRepository(preferences)

    repository.choose(ThemeChoice.LIGHT)

    assertEquals(ThemeChoice.LIGHT, repository.choice.value)
    // Read by a repository built later, as the next start of the app builds one.
    assertEquals(ThemeChoice.LIGHT, SharedPreferencesThemeRepository(preferences).choice.value)
  }

  @Test
  fun choose_whenTheFileCannotBeWritten_keepsTheThemeItWasDrawingAndThrows() = runTest {
    val refusing = refusingPreferences()
    val repository = SharedPreferencesThemeRepository(refusing)

    val thrown = runCatching { repository.choose(ThemeChoice.DARK) }.exceptionOrNull()

    assertTrue("$thrown", thrown is IOException)
    assertEquals(ThemeChoice.SYSTEM, repository.choice.value)
    // A refused write leaves what it could not keep in the preferences' own memory: read again,
    // they would hand back a theme the file does not hold, so they are read once and no more.
    verify(exactly = 1) { refusing.getString(any(), null) }
  }

  @Test
  fun choose_calledInARowThenCancelled_endsOnTheLastThemeAsked() = runTest {
    val gate = CountDownLatch(1)
    val held = HeldPreferences(preferences, gate)
    val repository = SharedPreferencesThemeRepository(held)
    val scope = CoroutineScope(Job())

    // Four taps in a row, each queued behind the one before, then Settings left before any lands.
    // Started on this thread, as Settings starts them on the taps' own.
    val asked = listOf(ThemeChoice.DARK, ThemeChoice.LIGHT, ThemeChoice.DARK, ThemeChoice.SYSTEM)
    val saves = asked.map {
      scope.launch(start = CoroutineStart.UNDISPATCHED) { repository.choose(it) }
    }
    scope.cancel()
    gate.countDown()
    saves.joinAll()

    // None was dropped and none overtook another, so the theme asked for last is the one kept,
    // and the file and the theme being drawn agree on it.
    assertEquals(asked.map { it.name }, held.written)
    assertEquals(ThemeChoice.SYSTEM, repository.choice.value)
    assertEquals(ThemeChoice.SYSTEM, SharedPreferencesThemeRepository(preferences).choice.value)
  }

  /** [real], each of whose writes waits for [gate], so another change queues behind one. */
  private class HeldPreferences(
      private val real: SharedPreferences,
      private val gate: CountDownLatch,
  ) : SharedPreferences by real {
    /** The themes written, in the order they were written. */
    val written = CopyOnWriteArrayList<String>()

    override fun edit(): SharedPreferences.Editor = HeldEditor(real.edit(), gate, written)

    private class HeldEditor(
        private val real: SharedPreferences.Editor,
        private val gate: CountDownLatch,
        private val written: MutableList<String>,
    ) : SharedPreferences.Editor by real {
      private var theme: String? = null

      // Answers itself, not what [real] answers, which is [real]'s own editor: the chained
      // `commit` would then be that one's rather than this one's, and never wait.
      override fun putString(key: String?, value: String?): SharedPreferences.Editor = also {
        theme = value
        real.putString(key, value)
      }

      override fun commit(): Boolean {
        gate.await()
        theme?.let { written += it }
        return real.commit()
      }
    }
  }

  /** Preferences whose writes all fail, as a full or unreadable file's would. */
  private fun refusingPreferences(): SharedPreferences {
    val editor = mockk<SharedPreferences.Editor>()
    every { editor.putString(any(), any()) } returns editor
    every { editor.commit() } returns false
    return mockk {
      every { getString(any(), null) } returns null
      every { edit() } returns editor
    }
  }

  @Test
  fun of_readsTheFileOfTheApp() {
    context
        .getSharedPreferences("theme", Context.MODE_PRIVATE)
        .edit()
        .putString("choice", ThemeChoice.DARK.name)
        .commit()

    assertEquals(ThemeChoice.DARK, SharedPreferencesThemeRepository.of(context).choice.value)
  }
}
