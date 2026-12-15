// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatChannelIdTest {

  @Test
  fun kind_namesTheKindOfEachChannel() {
    assertEquals(ChannelKind.TEAM, ChatChannelId.Team("e1", "t1").kind)
    assertEquals(ChannelKind.GENERAL, ChatChannelId.General("e1").kind)
    assertEquals(ChannelKind.ADMIN, ChatChannelId.Admin("e1").kind)
    assertEquals(ChannelKind.DIRECT, ChatChannelId.Direct("e1", "bob").kind)
  }
}
