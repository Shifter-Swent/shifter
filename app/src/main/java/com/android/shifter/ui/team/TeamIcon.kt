// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.team

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.swent.shifter.R

/**
 * An icon a team can be shown with, as offered by the team creation form.
 *
 * Which icons exist is the screen's business, as [com.swent.shifter.ui.team.CreateTeamUiState.icon]
 * says: [id] is the only part that leaves it, stored as [com.swent.shifter.model.team.Team.icon].
 * Offering one more icon is one more entry here, with its drawable and its label. An entry is
 * named, like its id and its resources, after its Lucide glyph; the label says the kind of team.
 * The entries are listed in the picker in their order here, which can change freely: teams store
 * the id.
 *
 * @property id the identifier persisted with the team. Stable: changing one would leave the teams
 *   already created with it without an icon.
 * @property drawable the glyph, a Lucide icon, tinted by the caller.
 * @property label what the icon stands for, shown next to it in the picker.
 */
enum class TeamIcon(
    val id: String,
    @get:DrawableRes val drawable: Int,
    @get:StringRes val label: Int,
) {
  TRUCK("truck", R.drawable.ic_truck, R.string.create_team_icon_truck),
  WINE("wine", R.drawable.ic_wine, R.string.create_team_icon_wine),
  CHEF_HAT("chef-hat", R.drawable.ic_chef_hat, R.string.create_team_icon_chef_hat),
  SHIELD("shield", R.drawable.ic_shield, R.string.create_team_icon_shield),
  HEART_PULSE("heart-pulse", R.drawable.ic_heart_pulse, R.string.create_team_icon_heart_pulse),
  TICKET("ticket", R.drawable.ic_ticket, R.string.create_team_icon_ticket),
  INFO("info", R.drawable.ic_info, R.string.create_team_icon_info),
  MUSIC("music", R.drawable.ic_music, R.string.create_team_icon_music),
  WRENCH("wrench", R.drawable.ic_wrench, R.string.create_team_icon_wrench),
  SPARKLES("sparkles", R.drawable.ic_sparkles, R.string.create_team_icon_sparkles),
  CAR("car", R.drawable.ic_car, R.string.create_team_icon_car),
  MEGAPHONE("megaphone", R.drawable.ic_megaphone, R.string.create_team_icon_megaphone);

  companion object {
    /** The icon [id] stands for, or null when none has been chosen yet or it is not offered. */
    fun fromId(id: String?): TeamIcon? = entries.firstOrNull { it.id == id }
  }
}
