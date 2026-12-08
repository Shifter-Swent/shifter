// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.team

/**
 * A team as a candidate sees it when they pick the one they apply to (#474): what its public card
 * shows, never who is in it or leads it.
 *
 * @property id the id of the team, which the card shares, so a request names the team picked.
 * @property name the team's name.
 * @property description what the team does, as the organizer wrote it.
 * @property icon identifier of the icon the team is shown with.
 */
data class TeamChoice(
    val id: String,
    val name: String,
    val description: String,
    val icon: String,
)

/** What a candidate sees of this team: the same as its public card. */
fun Team.toChoice(): TeamChoice = TeamChoice(id, name, description, icon)
