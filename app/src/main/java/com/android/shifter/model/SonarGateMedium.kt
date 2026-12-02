// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model

/** Only proves that the Sonar quality gate refuses a Medium issue (#744): never merged. */
internal object SonarGateMedium {
  fun twice(value: Int, unused: Int): Int = value * 2
}
