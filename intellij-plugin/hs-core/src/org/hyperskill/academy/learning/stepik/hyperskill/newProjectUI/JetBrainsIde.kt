package org.hyperskill.academy.learning.stepik.hyperskill.newProjectUI

import com.intellij.openapi.application.ApplicationInfo

/**
 * The JetBrains IDE a course of Hyperskill opens in when the current IDE can't open it even with plugins,
 * e.g. C++ in IntelliJ IDEA. The course dialog lists such courses and offers the IDE, see [HyperskillTrackCourse.otherIde]
 *
 * @param productCodes the codes of the IDE's builds, as [com.intellij.openapi.util.BuildNumber.getProductCode] gives them
 */
enum class JetBrainsIde(val displayName: String, private val productCodes: Set<String>, val downloadUrl: String) {
  INTELLIJ_IDEA("IntelliJ IDEA", setOf("IU", "IC", "IE"), "https://www.jetbrains.com/idea/download/"),
  PYCHARM("PyCharm", setOf("PY", "PC", "PE"), "https://www.jetbrains.com/pycharm/download/"),
  WEBSTORM("WebStorm", setOf("WS"), "https://www.jetbrains.com/webstorm/download/"),
  GOLAND("GoLand", setOf("GO"), "https://www.jetbrains.com/go/download/"),
  CLION("CLion", setOf("CL"), "https://www.jetbrains.com/clion/download/"),
  RIDER("Rider", setOf("RD"), "https://www.jetbrains.com/rider/download/"),
  DATAGRIP("DataGrip", setOf("DB"), "https://www.jetbrains.com/datagrip/download/");

  companion object {
    /** The IDE for a course whose projects are in [hyperskillLanguage], as Hyperskill names it, see [HyperskillTrackCourse.hyperskillLanguage] */
    fun forLanguage(hyperskillLanguage: String): JetBrainsIde? = when (hyperskillLanguage) {
      "java", "kotlin", "scala", "scala3", "shell" -> INTELLIJ_IDEA
      "python" -> PYCHARM
      "javascript" -> WEBSTORM
      "go" -> GOLAND
      "cpp", "c++" -> CLION
      "unity" -> RIDER
      "sql" -> DATAGRIP
      else -> null
    }

    /** The IDE the plugin runs in, `null` for one not listed here, e.g. Android Studio */
    val current: JetBrainsIde?
      get() {
        val productCode = ApplicationInfo.getInstance().build.productCode
        return entries.find { productCode in it.productCodes }
      }
  }
}
