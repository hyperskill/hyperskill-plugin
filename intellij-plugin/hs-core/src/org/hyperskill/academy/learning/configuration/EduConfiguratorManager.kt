package org.hyperskill.academy.learning.configuration

import com.intellij.lang.Language
import com.intellij.openapi.diagnostic.ControlFlowException
import com.intellij.openapi.diagnostic.Logger
import org.hyperskill.academy.learning.courseFormat.EduFormatNames.HYPERSKILL
import org.hyperskill.academy.learning.courseFormat.EduFormatNames.PYCHARM
import java.util.concurrent.ConcurrentHashMap

object EduConfiguratorManager {

  /**
   * Returns any enabled [EduConfigurator] for given language, courseType and environment
   */
  fun findConfigurator(courseType: String, environment: String, language: Language): EduConfigurator<*>? =
    findExtension(courseType, environment, language)?.instance

  fun findExtension(courseType: String, environment: String, language: Language): EducationalExtensionPoint<EduConfigurator<*>>? {
    var configurator =
      allExtensions().find { extension ->
        extension.language == language.id &&
        extension.courseType == courseType &&
        extension.environment == environment
      }
    if (configurator == null) {
      configurator = allExtensions().find { extension ->
        extension.language == language.id &&
        compatibleCourseType(extension, courseType) &&
        extension.environment == environment
      }
    }
    return configurator
  }

  /**
   * Returns all extension points of [EduConfigurator] where instance of [EduConfigurator] is enabled
   */
  fun allExtensions(): List<EducationalExtensionPoint<EduConfigurator<*>>> =
    EducationalExtensionPoint.EP_NAME.extensions.filter { it.isLoadedAndEnabled() }

  /**
   * A configurator that can't be instantiated (e.g., its class is missing) is skipped instead of failing the caller.
   * Otherwise, it breaks everything that iterates over configurators, including opening any Hyperskill project from the browser.
   */
  private fun EducationalExtensionPoint<EduConfigurator<*>>.isLoadedAndEnabled(): Boolean {
    val configurator = try {
      instance
    }
    catch (e: Exception) {
      if (e is ControlFlowException) throw e
      // Report each broken configurator once, as configurators are iterated very often, e.g., on every settings update
      if (reportedBrokenConfigurators.add(implementationClass.orEmpty())) {
        LOG.error("Failed to load configurator `$implementationClass`", e)
      }
      return false
    }
    return configurator.isEnabled
  }

  private val reportedBrokenConfigurators: MutableSet<String> = ConcurrentHashMap.newKeySet()

  private val LOG: Logger = Logger.getInstance(EduConfiguratorManager::class.java)

  private val compatibleCourseTypes: List<String> = listOf(HYPERSKILL)

  private fun compatibleCourseType(extension: EducationalExtensionPoint<EduConfigurator<*>>, courseType: String): Boolean {
    return extension.courseType == PYCHARM && courseType in compatibleCourseTypes
  }

}
