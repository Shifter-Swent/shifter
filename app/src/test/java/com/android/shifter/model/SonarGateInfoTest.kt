// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model

import org.junit.Assert.assertEquals
import org.junit.Test

class SonarGateInfoTest {

  @Test
  fun twice_doublesTheValue() {
    assertEquals(6, SonarGateInfo.twice(3))
  }
}
