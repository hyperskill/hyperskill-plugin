package org.hyperskill.academy.learning.configuration

import com.intellij.openapi.fileTypes.PlainTextLanguage
import com.intellij.testFramework.LoggedErrorProcessor
import org.hyperskill.academy.learning.EduTestCase
import org.hyperskill.academy.learning.courseFormat.EduFormatNames.DEFAULT_ENVIRONMENT
import org.hyperskill.academy.learning.courseFormat.EduFormatNames.HYPERSKILL
import org.hyperskill.academy.learning.stepik.hyperskill.isHyperskillSupportAvailable
import org.hyperskill.academy.learning.testPluginDescriptor
import org.junit.Test

class EduConfiguratorManagerTest : EduTestCase() {

  // A configurator registered with a wrong class name made the whole Hyperskill integration unavailable in CLion (ALT-11074)
  @Test
  fun `test configurator that fails to load does not break other configurators`() {
    val brokenExtension = EducationalExtensionPoint<EduConfigurator<*>>()
    brokenExtension.language = PlainTextLanguage.INSTANCE.id
    brokenExtension.implementationClass = "org.hyperskill.academy.learning.configuration.NonExistentConfigurator"
    brokenExtension.courseType = HYPERSKILL
    brokenExtension.environment = BROKEN_ENVIRONMENT
    brokenExtension.pluginDescriptor = testPluginDescriptor
    EducationalExtensionPoint.EP_NAME.point.registerExtension(brokenExtension, testRootDisposable)

    val error = LoggedErrorProcessor.executeAndReturnLoggedError {
      assertTrue(isHyperskillSupportAvailable())
      assertNull(EduConfiguratorManager.findConfigurator(HYPERSKILL, BROKEN_ENVIRONMENT, PlainTextLanguage.INSTANCE))
      assertNotNull(EduConfiguratorManager.findConfigurator(HYPERSKILL, DEFAULT_ENVIRONMENT, PlainTextLanguage.INSTANCE))
    }
    assertTrue(error.message.orEmpty().contains("NonExistentConfigurator"))
  }

  companion object {
    private const val BROKEN_ENVIRONMENT = "Broken"
  }
}
