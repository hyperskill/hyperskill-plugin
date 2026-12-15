package org.hyperskill.academy.learning.platform

import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.extensions.PluginId

/**
 * IDE detection utilities using public APIs.
 * Replaces internal PlatformUtils usage.
 *
 * Product codes from: https://plugins.jetbrains.com/docs/marketplace/product-codes.html
 */
object IdeDetector {
  private val currentProductCode: String by lazy {
    ApplicationInfo.getInstance().build.productCode
  }

  // IntelliJ IDEA
  fun isIntelliJ(): Boolean = currentProductCode in listOf("IC", "IU")
  fun isIdeaUltimate(): Boolean = currentProductCode == "IU"

  /**
   * IntelliJ IDEA without a subscription. Since 2025.3 it is one distribution, `IU`, which turns off the plugins of
   * a subscription, e.g. Node.js, by disabling `com.intellij.modules.ultimate`; paid plugins such as Go don't work in it
   */
  fun isIdeaFreeMode(): Boolean = isIdeaUltimate() && PluginManagerCore.isDisabled(PluginId.getId("com.intellij.modules.ultimate"))

  // PyCharm
  fun isPyCharm(): Boolean = currentProductCode in listOf("PC", "PY", "DS")

  // Other IDEs
  fun isCLion(): Boolean = currentProductCode == "CL"
  fun isGoLand(): Boolean = currentProductCode == "GO"
  fun isWebStorm(): Boolean = currentProductCode == "WS"
  fun isRider(): Boolean = currentProductCode == "RD"
  fun isDataSpell(): Boolean = currentProductCode == "DS"
  fun isDataGrip(): Boolean = currentProductCode == "DB"

  // Android Studio
  fun isAndroidStudio(): Boolean = currentProductCode == "AI"

  // Educational IDEs (deprecated, but still need detection for migration)
  fun isPyCharmEducational(): Boolean = currentProductCode == "PE"
  fun isEducationalIde(): Boolean = currentProductCode in listOf("PE", "IE")

  /**
   * Returns the product code (e.g., "IU", "PY", "CL").
   * Use this for User-Agent strings and analytics.
   */
  fun getProductCode(): String = currentProductCode
}
