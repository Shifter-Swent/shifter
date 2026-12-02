// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model

import org.junit.Assert.assertEquals
import org.junit.Test

class SonarGateMediumTest {

  @Test
  fun twice_doublesTheValue() {
    assertEquals(6, SonarGateMedium.twice(3, 0))
  }
}
