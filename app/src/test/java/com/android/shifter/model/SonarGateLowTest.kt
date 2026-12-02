// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model

import org.junit.Assert.assertEquals
import org.junit.Test

class SonarGateLowTest {

  @Test
  fun twiceOf_doublesTheValue() {
    assertEquals(6, SonarGateLow.twice_of(3))
  }
}
