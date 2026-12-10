// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.events.components

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.shifter.R
import com.swent.shifter.ui.components.RoundedCard
import com.swent.shifter.ui.components.refreshAction
import com.swent.shifter.ui.events.MyEventsTestTags
import com.swent.shifter.ui.theme.shifterColors

/**
 * What an empty My Events tells the user to do next: one hint per mode.
 *
 * @property button the text of the button to tap, which [body] shows in place of its `%1$s`: a new
 *   text for that string shows in the hint too, though a button given another string would not.
 *   Null when the button has no text, as the volunteer's +, which [body] then describes.
 */
enum class EmptyEventsHint(
    @StringRes val title: Int,
    @StringRes val body: Int,
    @StringRes val button: Int?,
) {
  /** A volunteer joins an event with the code the organizer gives. */
  VOLUNTEER(R.string.my_events_hint_volunteer_title, R.string.my_events_hint_volunteer, null),

  /** An organizer creates their event. */
  ORGANIZER(
      R.string.my_events_hint_organizer_title,
      R.string.my_events_hint_organizer,
      R.string.my_events_create_event,
  ),
}

/**
 * [hint] in a card at the top of the list's place, for a user who has no event yet. It sits in a
 * list, like the other messages of My Events, so that it can be pulled to reload too.
 *
 * @param bottomPadding the height of the bottom bar, kept free so that the end of the text can
 *   always be scrolled above the floating buttons (landscape, large fonts).
 */
@Composable
internal fun EmptyEventsHintCard(hint: EmptyEventsHint, bottomPadding: Dp) {
  LazyColumn(
      Modifier.fillMaxSize(),
      contentPadding =
          PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = bottomPadding + 16.dp),
  ) {
    item {
      RoundedCard(
          // Read as one block, title then text, where the screen reader can also reload.
          Modifier.semantics(mergeDescendants = true) {}
              .refreshAction()
              .testTag(MyEventsTestTags.EMPTY_STATE)
      ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
          Box(
              contentAlignment = Alignment.Center,
              modifier =
                  Modifier.size(40.dp)
                      .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
          ) {
            // A calendar, not a +: the card is a message, the text names the button to tap.
            Icon(
                imageVector = Icons.Outlined.Event,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
          }
          Text(
              text = stringResource(hint.title),
              color = MaterialTheme.colorScheme.onSurface,
              fontSize = 15.sp,
              fontWeight = FontWeight.SemiBold,
              textAlign = TextAlign.Center,
          )
          Text(
              text =
                  hint.button?.let { stringResource(hint.body, stringResource(it)) }
                      ?: stringResource(hint.body),
              color = MaterialTheme.shifterColors.mutedText,
              fontSize = 12.sp,
              textAlign = TextAlign.Center,
          )
        }
      }
    }
  }
}
