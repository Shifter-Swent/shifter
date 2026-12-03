// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.user

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TermsTest {

  @Test
  fun currentVersion_isTheNewestOfThePublishedTexts() {
    // Gradle runs the unit tests from the app module; the pages are published from site/.
    val versions =
        // The French translations carry the same versions, so a page forgotten there fails too.
        listOf("terms.html", "privacy.html", "fr/terms.html", "fr/privacy.html").map { page ->
          val html = File("../site/$page").readText()
          VERSION.find(html)?.groupValues?.get(1) ?: error("No version in site/$page")
        }

    // Versions are year-month, so the newest is the greatest string.
    assertEquals(versions.max(), CURRENT_TERMS_VERSION)
    // Each translation is at the version of its English page.
    assertEquals(versions[0], versions[2])
    assertEquals(versions[1], versions[3])
  }

  @Test
  fun hasAcceptedCurrentTerms_onlyForTheCurrentVersionOrANewerOne() {
    fun accepted(version: String?) =
        User(uid = "uid-1", displayName = "Ada", email = "", acceptedTermsVersion = version)

    assertTrue(accepted(CURRENT_TERMS_VERSION).hasAcceptedCurrentTerms())
    // Accepted in a newer version of the app, on another device.
    assertTrue(accepted("2099-01").hasAcceptedCurrentTerms())
    assertFalse(accepted("2026-01").hasAcceptedCurrentTerms())
    // A profile from before the terms were stored.
    assertFalse(accepted(null).hasAcceptedCurrentTerms())
  }

  private companion object {
    val VERSION = Regex("""<p class="version">Version (\d{4}-\d{2})""")
  }
}
