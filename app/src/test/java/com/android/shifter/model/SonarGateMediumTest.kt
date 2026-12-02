// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model

import org.junit.Assert.assertEquals
import org.junit.Test

class SonarGateMediumTest {

  @Test
  fun sum_addsTheEightValues() {
    assertEquals(36, SonarGateMedium.sum(1, 2, 3, 4, 5, 6, 7, 8))
  }
}
