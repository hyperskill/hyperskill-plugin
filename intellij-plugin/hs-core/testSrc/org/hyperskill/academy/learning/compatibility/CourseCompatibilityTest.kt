package org.hyperskill.academy.learning.compatibility

import org.hyperskill.academy.learning.EduTestCase
import org.hyperskill.academy.learning.courseFormat.PluginInfo
import org.hyperskill.academy.learning.courseFormat.ext.compatibility
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.testPluginDescriptor
import org.junit.Test

class CourseCompatibilityTest : EduTestCase() {

  // A Python course in IntelliJ IDEA: the course dialog lists it as one that needs plugins, and offers to install them
  @Test
  fun `test course needs the plugin that supports its language`() {
    val extension = CourseCompatibilityProviderEP()
    extension.language = UNSUPPORTED_LANGUAGE
    extension.implementationClass = NotInstalledPluginCompatibilityProvider::class.java.name
    extension.pluginDescriptor = testPluginDescriptor
    CourseCompatibilityProviderEP.EP_NAME.point.registerExtension(extension, testRootDisposable)

    val compatibility = course().compatibility

    assertTrue(compatibility.toString(), compatibility is CourseCompatibility.PluginsRequired)
    assertEquals(listOf(NOT_INSTALLED_PLUGIN), (compatibility as CourseCompatibility.PluginsRequired).toInstallOrEnable.map { it.stringId })
  }

  @Test
  fun `test course is unsupported when no plugin supports its language`() {
    assertEquals(CourseCompatibility.Unsupported, course().compatibility)
  }

  private fun course(): HyperskillCourse = HyperskillCourse().apply { languageId = UNSUPPORTED_LANGUAGE }

  companion object {
    private const val UNSUPPORTED_LANGUAGE = "LanguageWithoutSupport"
    private const val NOT_INSTALLED_PLUGIN = "org.hyperskill.academy.test.notInstalled"
  }
}

class NotInstalledPluginCompatibilityProvider : CourseCompatibilityProvider {
  override fun requiredPlugins(): List<PluginInfo> = listOf(PluginInfo("org.hyperskill.academy.test.notInstalled", "Not Installed"))

  override val technologyName: String = "Language Without Support"
}
