// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model

import org.junit.Assert.assertEquals
import org.junit.Test

class SonarGateHighTest {

  @Test
  fun label_coversEveryBranch() {
    assertEquals("all", SonarGateHigh.label(1, 1, 1))
    assertEquals("ab", SonarGateHigh.label(1, 1, 0))
    assertEquals("ab-", SonarGateHigh.label(1, 1, -1))
    assertEquals("ac", SonarGateHigh.label(1, 0, 1))
    assertEquals("x", SonarGateHigh.label(2, -1, -1))
    assertEquals("none", SonarGateHigh.label(0, 0, 0))
  }
}
