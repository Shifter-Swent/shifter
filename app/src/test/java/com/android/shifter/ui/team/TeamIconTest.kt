// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.team

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The icons a team can be given, as their ids are stored with the teams. */
class TeamIconTest {

  @Test
  fun everyId_staysTheOneStoredWithTeams() {
    // Teams store these ids: renaming one would leave the teams created with it without an icon.
    mapOf(
            "truck" to TeamIcon.TRUCK,
            "wine" to TeamIcon.WINE,
            "chef-hat" to TeamIcon.CHEF_HAT,
            "shield" to TeamIcon.SHIELD,
            "heart-pulse" to TeamIcon.HEART_PULSE,
            "ticket" to TeamIcon.TICKET,
            "info" to TeamIcon.INFO,
            "music" to TeamIcon.MUSIC,
            "wrench" to TeamIcon.WRENCH,
            "sparkles" to TeamIcon.SPARKLES,
            "car" to TeamIcon.CAR,
            "megaphone" to TeamIcon.MEGAPHONE,
        )
        .forEach { (id, icon) -> assertEquals(icon, TeamIcon.fromId(id)) }
  }

  @Test
  fun entries_neverShareAnIdDrawableOrLabel() {
    val icons = TeamIcon.entries
    assertEquals(icons.size, icons.map { it.id }.toSet().size)
    assertEquals(icons.size, icons.map { it.drawable }.toSet().size)
    assertEquals(icons.size, icons.map { it.label }.toSet().size)
  }

  @Test
  fun idNotOffered_findsNoIcon() {
    assertNull(TeamIcon.fromId("rocket"))
    assertNull(TeamIcon.fromId(""))
    assertNull(TeamIcon.fromId(null))
  }
}
