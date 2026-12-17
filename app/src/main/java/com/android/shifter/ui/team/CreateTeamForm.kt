// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.team

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.swent.shifter.R
import com.swent.shifter.model.Saved
import com.swent.shifter.model.team.Team
import com.swent.shifter.ui.components.FailureSnackbar
import com.swent.shifter.ui.components.FormPrimaryButton

/** Tags of the whole form: the card of [CreateTeamContent] and the actions under it. */
object CreateTeamFormTestTags {
  const val FORM = "CreateTeamForm"
  const val NAME_FIELD = "CreateTeamNameField"
  const val ICON_SELECTOR = "CreateTeamIconSelector"
  const val DESCRIPTION_FIELD = "CreateTeamDescriptionField"
  const val SUBMIT_BUTTON = "CreateTeamSubmitButton"
  const val CANCEL_BUTTON = "CreateTeamCancelButton"
  const val SAVING_INDICATOR = "CreateTeamSavingIndicator"

  fun iconOption(icon: TeamIcon) = "CreateTeamIconOption_${icon.id}"

  fun error(field: TeamFormField) = "CreateTeamError_${field.name}"
}

/**
 * Creates one team, as the card the organizer opens inside the teams of an event.
 *
 * Inline, not a page: no header, no scrolling of its own and no navigation, so the screen that
 * shows the teams can drop it under them and take it away again. It only says what happened through
 * [onTeamCreated] and [onCancel]; what to do about it is that screen's business.
 *
 * Everything the form decides — what is valid, when errors appear, whether it can still be
 * submitted — belongs to [viewModel], which the caller builds for the right event.
 *
 * @param onTeamCreated called once with the persisted team, even if this is recomposed or recreated
 *   afterwards, [Saved.pending] when it is kept on this phone until the connection is back.
 *   [viewModel] refuses to create a second one, so the caller gives each new team a fresh instance.
 * @param onCancel called when the organizer gives up on the team: the form is dismissed and nothing
 *   is saved.
 * @param snackbarHostState the Snackbar of the screen around the form, which says a failed
 *   creation: the form has no `Scaffold` of its own.
 */
@Composable
fun CreateTeamForm(
    viewModel: CreateTeamViewModel,
    onTeamCreated: (Saved<Team>) -> Unit,
    onCancel: () -> Unit,
    snackbarHostState: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
  val uiState by viewModel.uiState.collectAsState()

  val createdTeam = uiState.createdTeam
  LaunchedEffect(createdTeam, uiState.createdTeamHandled) {
    if (createdTeam != null && !uiState.createdTeamHandled) {
      viewModel.onTeamCreatedHandled()
      onTeamCreated(createdTeam)
    }
  }

  CreateTeamFormContent(
      state = uiState,
      actions =
          CreateTeamActions(
              onNameChange = viewModel::onNameChange,
              onIconChange = viewModel::onIconChange,
              onDescriptionChange = viewModel::onDescriptionChange,
          ),
      onSubmit = viewModel::createTeam,
      onCancel = onCancel,
      snackbarHostState = snackbarHostState,
      onErrorShown = viewModel::onErrorShown,
      modifier = modifier,
  )
}

/**
 * Stateless form of [CreateTeamForm]: the card of the designs, then the two actions that only the
 * parent around it owns.
 *
 * A failed creation is said in a Snackbar of [snackbarHostState], the screen's, whose Retry submits
 * the form again, as it is when tapped; [onErrorShown] reports it said.
 */
@Composable
fun CreateTeamFormContent(
    state: CreateTeamUiState,
    actions: CreateTeamActions,
    onSubmit: () -> Unit,
    onCancel: () -> Unit,
    snackbarHostState: SnackbarHostState,
    modifier: Modifier = Modifier,
    onErrorShown: () -> Unit = {},
) {
  FailureSnackbar(
      failure = state.saveFailure,
      message = stringResource(R.string.create_team_error_save_failed),
      hostState = snackbarHostState,
      onShown = onErrorShown,
      onRetry = { onSubmit() },
  )
  Column(
      modifier = modifier.fillMaxWidth(),
      verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    CreateTeamContent(state = state, actions = actions)

    TeamFormActions(
        submitLabel = stringResource(R.string.create_team_submit),
        // False once the team exists, so a second tap cannot create it twice.
        canSubmit = state.canSubmit,
        isSaving = state.isSaving,
        cancelEnabled = state.isEditable,
        onSubmit = onSubmit,
        onCancel = onCancel,
        cancelTestTag = CreateTeamFormTestTags.CANCEL_BUTTON,
        submitTestTag = CreateTeamFormTestTags.SUBMIT_BUTTON,
        savingTestTag = CreateTeamFormTestTags.SAVING_INDICATOR,
    )
  }
}

/**
 * The two actions under the form of a team: Cancel, then the primary one, which shows a spinner
 * while it runs. Shared by the creation form, which ends with Create the team, and by the card of a
 * team being edited, which ends with Save, each under the tags it gives.
 */
@Composable
internal fun TeamFormActions(
    submitLabel: String,
    canSubmit: Boolean,
    isSaving: Boolean,
    cancelEnabled: Boolean,
    onSubmit: () -> Unit,
    onCancel: () -> Unit,
    cancelTestTag: String,
    submitTestTag: String,
    savingTestTag: String,
) {
  Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    OutlinedButton(
        onClick = onCancel,
        enabled = cancelEnabled,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.weight(1f).height(ACTION_HEIGHT).testTag(cancelTestTag),
    ) {
      Text(
          text = stringResource(R.string.create_team_cancel),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          fontWeight = FontWeight.SemiBold,
      )
    }
    // FormPrimaryButton fills the width it is given, so the box is what gives it half the row.
    Box(modifier = Modifier.weight(1f)) {
      FormPrimaryButton(
          text = submitLabel,
          onClick = onSubmit,
          testTag = submitTestTag,
          enabled = canSubmit,
          isLoading = isSaving,
          loadingIndicatorTestTag = savingTestTag,
      )
    }
  }
}

/** Tags of the card of a team being edited: its two actions, under the fields of the form. */
object EditTeamTestTags {
  const val SAVE_BUTTON = "EditTeamSaveButton"
  const val CANCEL_BUTTON = "EditTeamCancelButton"
  const val SAVING_INDICATOR = "EditTeamSavingIndicator"
}

/** Height of both actions, which is the one [FormPrimaryButton] gives itself. */
private val ACTION_HEIGHT = 48.dp
