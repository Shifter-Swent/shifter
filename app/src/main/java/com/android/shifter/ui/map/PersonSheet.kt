// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.shifter.R
import com.swent.shifter.model.chat.ChatChannelId
import com.swent.shifter.ui.components.Pill
import com.swent.shifter.ui.components.PillColors
import kotlin.math.roundToInt

object PersonSheetTestTags {
  const val SHEET = "MapPersonSheet"
  const val HANDLE = "MapPersonSheetHandle"
  const val NAME = "MapPersonSheetName"
  const val ROLE = "MapPersonSheetRole"
  const val DISTANCE = "MapPersonSheetDistance"
  const val AGE = "MapPersonSheetAge"
  const val CONTACT = "MapPersonSheetContact"
}

/** The size of the person's dot on their card, larger than on the map. */
private val AVATAR_SIZE = 48.dp

/** Below this, a distance is given to the meter; from it, to ten meters. */
private const val TENS_FROM_METERS = 100

private const val METERS_PER_KILOMETER = 1_000

/**
 * The card of a person tapped on the map, rising over it in the [SwipeDownSheet] of the mission
 * cards: a neutral card under a band of their role's colour, with their dot, their name, their
 * teams and a badge of their role, then how far they are from the user and how old their position
 * is. A stale position is told as when they were last seen, their dot muted as on the map. Under
 * them, a Contact button opens their [MapPerson.channel] through [onContact] (#887). Pulling the
 * sheet down closes it ([onDismiss]).
 *
 * @param selected the person and their distance, as [MapViewModel.selectedPerson] gives them.
 */
@Composable
fun PersonSheet(
    selected: SelectedPerson,
    onDismiss: () -> Unit,
    onContact: (ChatChannelId) -> Unit,
    modifier: Modifier = Modifier,
) {
  val person = selected.person
  // The band and the badge keep the role's own colours, even for a stale position: only the dot
  // fades, as on the map.
  val role = personDotColors(person.role, isStale = false)
  SwipeDownSheet(
      onDismiss = onDismiss,
      handleTag = PersonSheetTestTags.HANDLE,
      modifier = modifier.testTag(PersonSheetTestTags.SHEET),
  ) {
    Column(
        modifier =
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer)
    ) {
      Box(Modifier.fillMaxWidth().height(6.dp).background(role.fill))
      Column(
          modifier = Modifier.padding(start = 20.dp, top = 16.dp, end = 20.dp, bottom = 18.dp),
          verticalArrangement = Arrangement.spacedBy(14.dp),
      ) {
        Who(person, badge = PillColors(content = role.initials, container = role.fill))
        WhereAndWhen(person, selected.distanceMeters)
        CardButton(
            text = stringResource(R.string.map_person_contact),
            icon = Icons.AutoMirrored.Outlined.Chat,
            description =
                stringResource(R.string.map_person_contact_description, shownName(person)),
            onClick = { onContact(person.channel) },
            modifier = Modifier.testTag(PersonSheetTestTags.CONTACT),
        )
      }
    }
  }
}

/** The person's dot, their name and teams, and the badge of their role at the end of the row. */
@Composable
private fun Who(person: MapPerson, badge: PillColors) {
  val dot = personDotColors(person.role, person.isStale)
  Row(verticalAlignment = Alignment.Top) {
    Dot(color = dot.fill, ring = dot.ring, ringWidth = 3.dp, size = AVATAR_SIZE) {
      Text(
          text = initials(shownName(person)),
          color = dot.initials,
          fontSize = 16.sp,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
      )
    }
    Column(
        modifier = Modifier.weight(1f).padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Text(
          text = shownName(person),
          color = MaterialTheme.colorScheme.onSurface,
          fontSize = 18.sp,
          lineHeight = 24.sp,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.testTag(PersonSheetTestTags.NAME),
      )
      if (person.teams.isNotEmpty()) {
        Text(
            text = person.teams.joinToString(", "),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
      }
    }
    Pill(
        text = stringResource(person.role.badge),
        colors = badge,
        modifier = Modifier.testTag(PersonSheetTestTags.ROLE),
    )
  }
}

/**
 * How far the person is, when the user's own position is known, and how old their position is: its
 * age while fresh, when they were last seen, muted, once stale.
 */
@Composable
private fun WhereAndWhen(person: MapPerson, distanceMeters: Double?) {
  val resources = LocalResources.current
  Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
    distanceMeters?.let {
      Detail(
          icon = Icons.Outlined.Place,
          text = stringResource(R.string.map_person_distance, distanceText(resources, it)),
          color = MaterialTheme.colorScheme.onSurface,
          tag = PersonSheetTestTags.DISTANCE,
      )
    }
    val ago =
        if (person.minutesAgo == 0L) stringResource(R.string.map_person_just_now)
        else stringResource(R.string.map_person_ago, volunteerAge(resources, person.minutesAgo))
    Detail(
        icon = Icons.Outlined.Schedule,
        text = if (person.isStale) stringResource(R.string.map_person_last_seen, ago) else ago,
        color =
            if (person.isStale) MaterialTheme.colorScheme.onSurfaceVariant
            else MaterialTheme.colorScheme.onSurface,
        tag = PersonSheetTestTags.AGE,
    )
  }
}

/** A detail of the card: a decorative [icon] before its [text], which says it all. */
@Composable
private fun Detail(icon: ImageVector, text: String, color: Color, tag: String) {
  Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
    Text(
        text = text,
        color = color,
        fontSize = 14.sp,
        maxLines = 1,
        modifier = Modifier.testTag(tag),
    )
  }
}

/** The name of a role on a person's badge. */
@get:StringRes
private val PersonRole.badge: Int
  get() =
      when (this) {
        PersonRole.VOLUNTEER -> R.string.map_role_volunteer
        PersonRole.MANAGER -> R.string.map_role_manager
        PersonRole.ORGANIZER -> R.string.map_role_organizer
      }

/**
 * A distance of [meters] as a person's card gives it: to the meter close by, to ten meters further,
 * then in kilometers with one decimal from a kilometer on, so it stays short to read.
 */
private fun distanceText(resources: Resources, meters: Double): String {
  val shown =
      if (meters < TENS_FROM_METERS) meters.roundToInt() else (meters / 10).roundToInt() * 10
  return if (shown < METERS_PER_KILOMETER) {
    resources.getString(R.string.map_person_meters, shown)
  } else {
    resources.getString(R.string.map_person_kilometers, meters / METERS_PER_KILOMETER)
  }
}
