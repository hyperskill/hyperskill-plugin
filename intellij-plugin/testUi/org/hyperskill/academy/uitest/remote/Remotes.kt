package org.hyperskill.academy.uitest.remote

import com.intellij.driver.client.Remote
import com.intellij.driver.sdk.PluginDescriptor
import com.intellij.driver.sdk.Project
import com.intellij.driver.sdk.ui.remote.Component

// Driver proxies of the IDE and plugin classes the UI tests call. A proxy names the class in the IDE process and
// declares the methods used; `plugin` is needed for classes loaded by a plugin's class loader.

private const val PLUGIN_ID = "org.hyperskill.academy"

@Remote("org.jetbrains.ide.BuiltInServerManager")
interface BuiltInServerManager {
  fun getPort(): Int
}

@Remote("com.intellij.ide.util.PropertiesComponent")
interface PropertiesComponent {
  fun getValue(name: String): String?
  fun setValue(name: String, value: String)
}

/**
 * Turns plugins on as the Plugins settings page does: marks them enabled and loads them without a restart.
 * Driver's own `enableUltimateModule` doesn't work on 2026.3: it calls a `DynamicPlugins.loadPlugins` with two
 * parameters, which has three now, and it doesn't clear the mark that keeps the disabled Ultimate module unloaded
 */
@Remote("com.intellij.ide.plugins.PluginEnabler")
interface PluginEnabler {
  fun getInstance(): PluginEnabler
  fun enable(descriptors: List<PluginDescriptor>): Boolean
}

@Remote("javax.swing.AbstractButton")
interface AbstractButton {
  fun doClick()
}

/** A dialog on the screen, which leads to the [DialogWrapper] that made it */
@Remote("com.intellij.openapi.ui.DialogWrapperDialog")
interface DialogWindow {
  fun getDialogWrapper(): DialogWrapper
}

@Remote("com.intellij.openapi.ui.DialogWrapper")
interface DialogWrapper {
  fun close(exitCode: Int)
}

@Remote("com.intellij.ide.GeneralLocalSettings")
interface GeneralLocalSettings {
  fun getDefaultProjectDirectory(): String
  fun setDefaultProjectDirectory(value: String)
}

@Remote("com.intellij.ide.projectView.ProjectView")
interface ProjectView {
  fun getInstance(project: Project): ProjectView
  fun getCurrentViewId(): String?
}

/** Draws the windows of the IDE into files, and nothing else of what is on the screen */
@Remote("com.jetbrains.performancePlugin.commands.TakeScreenshotCommandKt", plugin = "com.jetbrains.performancePlugin")
interface WindowPictures {
  fun takeScreenshotOfAllWindowsBlocking(childFolder: String)
}

@Remote("org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillConnector", plugin = PLUGIN_ID)
interface HyperskillConnector {
  fun isLoggedIn(): Boolean
}

@Remote("javax.swing.text.JTextComponent")
interface TextComponent {
  fun setText(text: String)
}

@Remote("javax.swing.SwingUtilities")
interface SwingUtilities {
  fun getWindowAncestor(component: Component): Window
}

@Remote("java.awt.Window")
interface Window {
  fun setBounds(x: Int, y: Int, width: Int, height: Int)

  /** What has the focus in the window, or gets it when the window becomes the active one */
  fun getMostRecentFocusOwner(): Component?
}

@Remote("com.intellij.ide.ui.LafManager")
interface LafManager {
  fun getDefaultLightLaf(): ThemeInfo
  fun getDefaultDarkLaf(): ThemeInfo
  fun setCurrentUIThemeLookAndFeel(theme: ThemeInfo)
  fun updateUI()
}

@Remote("com.intellij.ide.ui.laf.UIThemeLookAndFeelInfo")
interface ThemeInfo {
  fun isDark(): Boolean
}
