package org.hyperskill.academy.learning.newproject.ui

import com.intellij.ide.BrowserUtil
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationType.WARNING
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.ui.ColorUtil
import com.intellij.ui.HyperlinkLabel
import com.intellij.ui.JBColor
import com.intellij.util.IconUtil
import com.intellij.util.ui.JBUI
import kotlinx.css.*
import kotlinx.css.properties.lh
import org.hyperskill.academy.EducationalCoreIcons
import org.hyperskill.academy.learning.EduNames
import org.hyperskill.academy.learning.courseFormat.Course
import org.hyperskill.academy.learning.courseFormat.PluginInfo
import org.hyperskill.academy.learning.courseFormat.ext.*
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.hyperskill.academy.learning.newproject.HyperskillCourseAdvertiser
import org.hyperskill.academy.learning.notification.EduNotificationManager
import org.hyperskill.academy.learning.ui.EduColors
import org.hyperskill.academy.learning.ui.EduColors.getCurrentThemeName
import java.awt.Color
import java.awt.Component
import java.awt.FlowLayout
import javax.swing.Icon
import javax.swing.JPanel
import javax.swing.UIManager

private val LOG: Logger = Logger.getInstance("org.hyperskill.academy.learning.newproject.ui.utils")

val Course.logo: Icon?
  get() {
    if (this is HyperskillCourseAdvertiser) {
      return EducationalCoreIcons.Platform.HyperskillAcademy
    }
    val logo = try {
      configurator?.logo ?: compatibilityProvider?.logo
    }
    catch (e: LinkageError) {
      // The icon is out of reach in this version of the IDE. That's no reason not to show the course, and the others with it
      LOG.error("Failed to load the logo of a course. language: $languageDisplayName", e)
      return null
    }
    if (logo == null) {
      val language = languageDisplayName
      LOG.info("configurator and compatibilityProvider are null. language: $language, course type: $itemType, environment: $environment")
    }

    return logo
  }

fun Course.getScaledLogo(logoSize: Int, ancestor: Component): Icon? {
  val logo = logo ?: return null
  val scaleFactor = logoSize / logo.iconHeight.toFloat()
  val scaledIcon = IconUtil.scale(logo, ancestor, scaleFactor)
  return IconUtil.toSize(scaledIcon, JBUI.scale(logoSize), JBUI.scale(logoSize))
}

fun getRequiredPluginsMessage(plugins: Collection<PluginInfo>, actionAsLink: Boolean): String {
  if (plugins.isEmpty()) {
    return ""
  }

  val names = plugins.map { it.displayName ?: it.stringId }
  val message = when (names.size) {
    1 -> EduCoreBundle.message("validation.plugins.required.plugins.one", names[0])
    2 -> EduCoreBundle.message("validation.plugins.required.plugins.two", names[0], names[1])
    3 -> EduCoreBundle.message("validation.plugins.required.plugins.three", names[0], names[1], names[2])
    else -> {
      val restPluginsNumber = plugins.size - 2
      EduCoreBundle.message("validation.plugins.required.plugins.more", names[0], names[1], restPluginsNumber)
    }
  }

  return if (actionAsLink) {
    val link = EduNames.PLUGINS_HELP_LINK
    val action = EduCoreBundle.message("validation.plugins.required.plugins.action")
    "$message <a href='$link'>$action</a>"
  }
  else {
    message
  }
}

fun createCourseDescriptionStylesheet() = CssBuilder().apply {
  body {
    fontFamily = "SF UI Text"
    fontSize = JBUI.scaleFontSize(13.0f).pt
    lineHeight = (JBUI.scaleFontSize(16.0f)).px.lh
  }
}

fun createErrorStylesheet() = CssBuilder().apply {
  a {
    color = EduColors.hyperlinkColor.asCssColor()
  }
}

fun Color.asCssColor(): kotlinx.css.Color = Color("#${ColorUtil.toHex(this)}")


fun createHyperlinkWithContextHelp(actionWrapper: ToolbarActionWrapper): JPanel {
  val action = actionWrapper.action
  val hyperlinkLabel = HyperlinkLabel(actionWrapper.text.get())
  hyperlinkLabel.addHyperlinkListener {
    // `now = false` runs the action update off EDT (suspending) instead of blocking it in
    // `runBlockingForActionExpand`, which can deadlock against a background write action.
    // See https://github.com/hyperskill/hyperskill-plugin/issues/61
    ActionManager.getInstance().tryToExecute(
      action,
      null,
      hyperlinkLabel,
      BrowseCoursesDialog.ACTION_PLACE,
      false
    )
  }

  val hyperlinkPanel = JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
    isOpaque = false
  }
  hyperlinkPanel.add(hyperlinkLabel)

  if (action is ContextHelpProvider) {
    hyperlinkPanel.add(action.createContextHelpComponent())
  }

  return hyperlinkPanel
}

fun getColorFromScheme(colorId: String, default: Color): JBColor {
  if (UIManager.getColor(colorId) == null) {
    LOG.warn("Cannot find $colorId for ${getCurrentThemeName()}")
  }
  return JBColor.lazy { UIManager.getColor(colorId) ?: default }
}

fun showNotificationFromCourseValidation(result: CourseValidationResult, title: String) {
  when (result) {
    is PluginsRequired -> {
      // Show dialog immediately for better visibility, especially on Welcome Screen
      result.showPluginInstallAndEnableDialog()
    }

    is ValidationErrorMessage -> {
      EduNotificationManager.create(WARNING, title, result.message).notify(null)
    }

    is ValidationErrorMessageWithHyperlinks -> {
      EduNotificationManager
        .create(WARNING, title, result.message)
        .apply {
          //setting a listener is deprecated, so TextMessageWithHyperlinks should not be used.
          //We need to reword such messages and make viewing a link an action inside a notification
          addAction(NotificationAction.createSimple("Open Link") {
            // This is a simplified replacement that opens the first link found in the message
            // A more complete solution would parse all links from the message and add an action for each
            val linkPattern = "<a href='([^']*)'".toRegex()
            val match = linkPattern.find(result.message)
            if (match != null) {
              val url = match.groupValues[1]
              BrowserUtil.browse(url)
            }
          })
        }.notify(null)
    }
  }
}