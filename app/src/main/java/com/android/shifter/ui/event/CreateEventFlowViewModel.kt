// Co-authored-by: Codex <codex@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.event

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The steps of the event creation, in order, each with the fields its Next checks. Review checks
 * none: its Create validates the whole form.
 */
enum class CreateEventStep(val fields: Set<EventFormField>) {
  DETAILS(setOf(EventFormField.TITLE, EventFormField.TYPE, EventFormField.DESCRIPTION)),
  LOCATION(setOf(EventFormField.ADDRESS)),
  DATES(setOf(EventFormField.START, EventFormField.END)),
  REVIEW(emptySet()),
}

/**
 * The event creation in steps (#1155): holds the step the organizer is on, while the event's
 * fields, their rules, the cover and the save stay in [form], the [CreateEventViewModel] of the
 * one-page form it replaces. Nothing is written before Create, on Review.
 *
 * Both share the destination, so they are cleared together; [form] is the one the screen draws the
 * fields from.
 *
 * @param savedState the destination's handle, where the step is kept while Android stops the app,
 *   as [form] keeps the fields there.
 */
class CreateEventFlowViewModel(
    private val form: CreateEventViewModel,
    private val savedState: SavedStateHandle,
) : ViewModel() {

  private val _step = MutableStateFlow(savedState.savedStep())

  /** The step shown. */
  val step: StateFlow<CreateEventStep> = _step.asStateFlow()

  /**
   * Whether the form is saving or already created the event, when the step must not change: the
   * fields stay in view during saving, then the sheet shows the saved event’s confirmation.
   */
  private val isLocked: Boolean
    get() = form.uiState.value.let { it.isSaving || it.createdEvent != null }

  /**
   * Goes on from the current step once its fields are valid, showing their errors otherwise. On
   * Review, creates the event: a field found invalid then, such as a start that went by while the
   * organizer read the review, opens the first step holding one, its error under it.
   */
  fun next() {
    if (isLocked) return
    val current = _step.value
    if (current == CreateEventStep.REVIEW) return create()
    if (form.checkFields(current.fields)) goTo(CreateEventStep.entries[current.ordinal + 1])
  }

  /**
   * Goes back one step, keeping what was entered. Ignored on the first step, which the screen
   * leaves by closing the sheet.
   */
  fun back() {
    val current = _step.value
    if (isLocked || current.ordinal == 0) return
    goTo(CreateEventStep.entries[current.ordinal - 1])
  }

  /**
   * Creates the event again after a failed save, from the Retry of its Snackbar: from whichever
   * step is shown, as the organizer may have gone to change one meanwhile, which is saved with it.
   */
  fun retry() {
    if (isLocked) return
    create()
  }

  /** Opens [step] from Review, to change what it shows; ignored from any other step. */
  fun edit(step: CreateEventStep) {
    if (isLocked || _step.value != CreateEventStep.REVIEW) return
    goTo(step)
  }

  private fun create() {
    form.createEvent()
    val errors = form.uiState.value.errors
    CreateEventStep.entries
        .firstOrNull { step -> errors.any { it.field in step.fields } }
        ?.let(::goTo)
  }

  private fun goTo(step: CreateEventStep) {
    _step.value = step
    savedState[STEP_KEY] = step.name
  }

  companion object {
    /**
     * Builds the factory for `viewModel(factory = ...)`, over the [form] of the same destination.
     */
    fun factory(
        form: CreateEventViewModel,
        savedState: SavedStateHandle,
    ): ViewModelProvider.Factory = viewModelFactory {
      initializer { CreateEventFlowViewModel(form, savedState) }
    }
  }
}

/** Where the step is kept, next to the form's own keys in the destination's handle. */
private const val STEP_KEY = "createEvent.step"

/** The step kept in this handle, or the first one; a step the app no longer has is the first. */
private fun SavedStateHandle.savedStep(): CreateEventStep =
    get<String>(STEP_KEY)?.let { saved -> CreateEventStep.entries.firstOrNull { it.name == saved } }
        ?: CreateEventStep.DETAILS
