// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model

/** Only proves that the Sonar quality gate refuses a High issue (#744): never merged. */
internal object SonarGateHigh {
  fun label(a: Int, b: Int, c: Int): String {
    val out = StringBuilder()
    if (a > 0) {
      if (b > 0) {
        when {
          c > 0 -> out.append("all")
          c == 0 -> out.append("ab")
          else -> out.append("ab-")
        }
      } else {
        for (i in 0 until a) {
          if (i % 2 == 0 && c < 0) {
            out.append("x")
          }
          if (b == 0 && c > 0) {
            out.append("ac")
          }
        }
      }
    } else {
      out.append("none")
    }
    return out.toString()
  }
}
