package org.hyperskill.academy.cpp.radler

import com.intellij.clion.radler.core.settings.migration.OCLanguageStub
import com.intellij.ide.AppLifecycleListener
import com.intellij.ide.plugins.DynamicPluginListener
import com.intellij.ide.plugins.IdeaPluginDescriptor
import com.intellij.lang.Language
import com.intellij.openapi.diagnostic.Logger
import org.hyperskill.academy.learning.EduNames
import org.hyperskill.academy.learning.courseFormat.EduFormatNames

/**
 * C/C++ courses use the `ObjectiveC` language id ([EduFormatNames.CPP]), and their configurators are registered for it.
 *
 * Nova suppresses the classic engine plugin that provides `OCLanguage` (and since 2026.2 CLion doesn't ship it at all),
 * so the only language with this id is radler's [OCLanguageStub].
 * [Language.findLanguageByID] finds a language only after its instance is created, and radler creates the stub
 * only when it migrates code style settings.
 * Until then, C/C++ courses are reported as unsupported, e.g., when a Hyperskill project is opened from the browser
 * on the welcome screen ("CLion doesn't support Cpp").
 */
class ObjectiveCLanguageRegistrar : AppLifecycleListener, DynamicPluginListener {

  override fun appFrameCreated(commandLineArgs: List<String>) {
    registerLanguage()
  }

  override fun pluginLoaded(pluginDescriptor: IdeaPluginDescriptor) {
    if (pluginDescriptor.pluginId.idString == EduNames.PLUGIN_ID) {
      registerLanguage()
    }
  }

  private fun registerLanguage() {
    // Accessing the stub object creates its instance, which registers the language
    val language = Language.findLanguageByID(EduFormatNames.CPP) ?: OCLanguageStub
    LOG.info("Language of C/C++ courses: ${language.javaClass.name}")
  }

  companion object {
    private val LOG: Logger = Logger.getInstance(ObjectiveCLanguageRegistrar::class.java)
  }
}
