package org.hyperskill.academy.learning.ui

import org.hyperskill.academy.EducationalCoreIcons
import org.hyperskill.academy.learning.EduTestCase
import org.hyperskill.academy.learning.ui.EducationalCoreIconsTest.Companion.iconExists
import org.hyperskill.academy.learning.ui.EducationalCoreIconsTest.Companion.loadIconMappings
import org.junit.Test

/**
 * Checks both sides of every entry in `EduToolsIconMappings.json`.
 *
 * [EducationalCoreIconsTest] starts from the icons declared in [EducationalCoreIcons] and follows their mappings,
 * so it doesn't see an entry whose old UI path no icon uses: one left behind by a removed icon, or one with a mistyped path.
 */
class EduToolsIconMappingsTest : EduTestCase() {

  @Test
  fun `test every mapped icon exists`() {
    // In tests, the mappings of other plugins (Python, Scala) are loaded for the same classloader.
    // The new UI path of an entry is built from the JSON keys, so it tells which file the entry came from.
    val mappings = loadIconMappings(project).filterValues { it.startsWith(NEW_UI_ICONS_ROOT) }
    assertFalse("No icon mappings are loaded from `EduToolsIconMappings.json`", mappings.isEmpty())

    val missingIcons = mappings
      .flatMap { (oldUiPath, newUiPath) -> listOf(oldUiPath, newUiPath) }
      .distinct()
      .filterNot { iconExists(it) }
    assertEmpty("These icons from `EduToolsIconMappings.json` don't exist in resources", missingIcons)
  }

  companion object {
    /** The root of the new UI icons in `EduToolsIconMappings.json`, that is, the path its JSON keys start with */
    private const val NEW_UI_ICONS_ROOT = "icons/org/hyperskill/academy/expui/"
  }
}
