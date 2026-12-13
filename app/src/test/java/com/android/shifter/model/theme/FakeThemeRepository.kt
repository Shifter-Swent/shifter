// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.model.theme

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * In-memory [ThemeRepository] for the tests, which applies a theme only once it has kept it, as the
 * app's does. [choice] is the theme already kept on this phone.
 */
class FakeThemeRepository(choice: ThemeChoice = ThemeChoice.SYSTEM) : ThemeRepository {

  private val state = MutableStateFlow(choice)

  override val choice: StateFlow<ThemeChoice> = state.asStateFlow()

  /** The themes [choose] was asked for, in order, whether or not they were kept. */
  val chosen = mutableListOf<ThemeChoice>()

  /** The themes that cannot be kept, as a file that cannot be written would refuse them. */
  val refused = mutableSetOf<ThemeChoice>()

  /** Once set, holds every save until the test completes it, as a slow file would. */
  var held: CompletableDeferred<Unit>? = null

  override suspend fun choose(theme: ThemeChoice) {
    chosen += theme
    held?.await()
    if (theme in refused) throw IOException("Could not keep the theme")
    state.value = theme
  }
}
