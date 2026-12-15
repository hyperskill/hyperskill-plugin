package org.hyperskill.academy.learning

import com.intellij.ide.AppLifecycleListener
import com.intellij.ide.BrowserUtil
import com.intellij.ide.IdeBundle
import com.intellij.ide.RecentProjectsManagerBase
import com.intellij.ide.plugins.DynamicPluginListener
import com.intellij.ide.plugins.IdeaPluginDescriptor
import com.intellij.ide.util.PropertiesComponent
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationType.ERROR
import com.intellij.notification.NotificationType.INFORMATION
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ApplicationNamesInfo
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.util.PathUtil
import org.hyperskill.academy.learning.authUtils.OAuthUtils.isBuiltinPortValid
import org.hyperskill.academy.learning.courseFormat.Course
import org.hyperskill.academy.learning.courseFormat.EduFormatNames.HYPERSKILL
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.hyperskill.academy.learning.newproject.coursesStorage.CoursesStorage
import org.hyperskill.academy.learning.newproject.ui.BrowseCoursesDialog
import org.hyperskill.academy.learning.newproject.ui.CourseDialogPlace
import org.hyperskill.academy.learning.notification.EduNotificationManager
import org.hyperskill.academy.learning.platform.IdeDetector
import org.hyperskill.academy.learning.stepik.hyperskill.settings.HyperskillSettings
import org.hyperskill.academy.learning.yaml.YamlConfigSettings
import org.hyperskill.academy.learning.yaml.YamlConfigSettings.REMOTE_COURSE_CONFIG
import org.hyperskill.academy.learning.yaml.YamlDeserializer.deserializeCourse
import org.hyperskill.academy.learning.yaml.YamlDeepLoader.loadRemoteInfo
import org.hyperskill.academy.learning.yaml.YamlMapper
import org.jetbrains.ide.BuiltInServerManager
import java.io.File

class InitializationListener : AppLifecycleListener, DynamicPluginListener {

  override fun appFrameCreated(commandLineArgs: List<String>) {
    init()
  }

  /** The projects the IDE opens at startup are open by now: the greeting comes after them, when the IDE restarts after the installation */
  override fun appStarted() {
    greetOnce()
  }

  /** The plugin has been installed without a restart */
  override fun pluginLoaded(pluginDescriptor: IdeaPluginDescriptor) {
    if (pluginDescriptor.pluginId.idString == EduNames.PLUGIN_ID) {
      init()
      greetOnce()
    }
  }

  private fun init() {
    if (isUnitTestMode) return

    val port = BuiltInServerManager.getInstance().port
    if (!isBuiltinPortValid(port)) {
      notifyUnsupportedPort(port)
    }

    val propertiesComponent = PropertiesComponent.getInstance()
    if (!propertiesComponent.isValueSet(RECENT_COURSES_FILLED)) {
      fillRecentCourses()
      propertiesComponent.setValue(RECENT_COURSES_FILLED, true)
    }

    if (!propertiesComponent.isValueSet(STEPIK_AUTH_RESET)) {
      EduSettings.getInstance().user = null
      propertiesComponent.setValue(STEPIK_AUTH_RESET, true)
    }

    if (!RemoteEnvHelper.isRemoteDevServer() && isEducationalIde()) {
      showSwitchFromEduNotification()
    }
  }

  private fun greetOnce() {
    if (isUnitTestMode) return
    val propertiesComponent = PropertiesComponent.getInstance()
    if (propertiesComponent.isValueSet(GREETING_SHOWN)) return
    propertiesComponent.setValue(GREETING_SHOWN, true)
    if (!needsGreeting()) return
    // Not over a modal dialog, e.g. the settings where the plugin has just been installed before 2026.2:
    // the course dialog opens when they are closed. Since 2026.2 the settings are a window of their own, and it opens at once
    ApplicationManager.getApplication().invokeLater({ greet() }, ModalityState.nonModal())
  }

  /**
   * The course dialog opens by itself: a notification is easy to miss, and without a course the plugin does nothing.
   * If the learner closes the dialog without starting a course, a notification offers it again
   */
  private fun greet() {
    // Meanwhile the learner may have logged in or opened a course from the website
    if (!needsGreeting()) return
    LOG.info("Opening the course dialog after the installation")
    val courseStarted = BrowseCoursesDialog(CourseDialogPlace.INSTALL).showAndGet()
    if (!courseStarted && needsGreeting()) {
      showGreeting()
    }
  }

  /**
   * Most people install the plugin from **Settings | Plugins** with a project open, where the Welcome screen tab isn't visible.
   * Someone who has used the plugin before, logged in or opened a course, needs no greeting: they get none after an update either
   */
  private fun needsGreeting(): Boolean {
    if (RemoteEnvHelper.isRemoteDevServer() || isEducationalIde()) return false
    if (HyperskillSettings.INSTANCE.account != null) return false
    return CoursesStorage.getInstance().state.courses.none { it.type == HYPERSKILL }
  }

  private fun showGreeting() {
    EduNotificationManager.create(
      INFORMATION,
      EduCoreBundle.message("notification.greeting.title"),
      EduCoreBundle.message("notification.greeting.content"),
    ).apply {
      isSuggestionType = true
      addAction(NotificationAction.createSimpleExpiring(EduCoreBundle.message("notification.greeting.action")) {
        BrowseCoursesDialog(CourseDialogPlace.GREETING).show()
      })
    }.notify(null)
  }

  private fun showSwitchFromEduNotification() {
    EduNotificationManager.create(
      ERROR,
      EduCoreBundle.message(
        "notification.ide.switch.from.hyperskill.ide.title",
        ApplicationNamesInfo.getInstance().fullProductNameWithEdition
      ),
      EduCoreBundle.message(
        "notification.ide.switch.from.hyperskill.ide.description",
        "${ApplicationNamesInfo.getInstance().fullProductName} Community"
      ),
    ).apply {
      isSuggestionType = true
      configureDoNotAskOption(
        SWITCH_TO_COMMUNITY_DO_NOT_ASK_OPTION_ID,
        EduCoreBundle.message("notification.ide.switch.from.hyperskill.ide.do.not.ask")
      )
      addAction(
        NotificationAction.createSimple(EduCoreBundle.message("notification.ide.switch.from.hyperskill.ide.acton.title")) {
          val link = if (isPyCharmEducational()) {
            "https://www.jetbrains.com/pycharm/download/"
          }
          else {
            "https://www.jetbrains.com/idea/download/"
          }
          BrowserUtil.browse(link)
          this@apply.expire()
        })
      addAction(NotificationAction.createSimple((IdeBundle.message("notifications.toolwindow.dont.show.again"))) {
        @Suppress("UnstableApiUsage") // Notification.setDoNotAskFor is experimental
        this@apply.setDoNotAskFor(null)
        this@apply.expire()
      })
    }.notify(null)
  }

  private fun fillRecentCourses() {
    val state = RecentProjectsManagerBase.getInstanceEx().state
    val recentPathsInfo = state.additionalInfo
    recentPathsInfo.forEach {
      val projectPath = it.key
      val course = deserializeHyperskillCourse(projectPath)
      if (course != null) {
        // Note: we don't set course progress here, because we didn't load course items here
        CoursesStorage.getInstance().addCourse(course, projectPath)
      }
    }
  }

  /**
   * Deserializes course from the given project path, returning only Hyperskill courses.
   * Non-Hyperskill courses are handled by other plugins (e.g., JetBrains Academy).
   */
  private fun deserializeHyperskillCourse(projectPath: String): Course? {
    val projectFile = File(PathUtil.toSystemDependentName(projectPath))
    val projectDir = VfsUtil.findFile(projectFile.toPath(), true) ?: return null
    val courseConfig = projectDir.findChild(YamlConfigSettings.COURSE_CONFIG) ?: return null
    return runReadAction {
      ProgressManager.getInstance().computeInNonCancelableSection<Course?, Exception> {
        try {
          val course = YamlMapper.basicMapper().deserializeCourse(VfsUtil.loadText(courseConfig))
          // Only return Hyperskill courses, ignore other course types
          if (course !is HyperskillCourse) return@computeInNonCancelableSection null

          // Load remote info to get hyperskillProject with correct id
          val remoteInfoConfig = projectDir.findChild(REMOTE_COURSE_CONFIG)
          if (remoteInfoConfig != null) {
            course.loadRemoteInfo(remoteInfoConfig)
          }
          course
        }
        catch (e: Exception) {
          // Ignore deserialization errors for non-Hyperskill courses
          null
        }
      }
    }
  }

  private fun notifyUnsupportedPort(port: Int) {
    EduNotificationManager.create(
      ERROR,
      EduNames.JBA,
      EduCoreBundle.message("hyperskill.unsupported.port.extended.message", port.toString(), EduNames.OUTSIDE_OF_KNOWN_PORT_RANGE_URL)
    ).addAction(NotificationAction.createSimpleExpiring("Open in Browser") {
      EduBrowser.getInstance().browse(EduNames.OUTSIDE_OF_KNOWN_PORT_RANGE_URL)
    })
      .notify(null)
  }

  companion object {
    const val RECENT_COURSES_FILLED = "HyperskillEducational.recentCoursesFilled"
    const val STEPIK_AUTH_RESET = "HyperskillEducational.stepikOAuthReset"
    const val GREETING_SHOWN = "HyperskillEducational.greetingShown"
    private const val SWITCH_TO_COMMUNITY_DO_NOT_ASK_OPTION_ID = "Edu IDEs aren't supported"
    private val LOG = logger<InitializationListener>()

    private fun isEducationalIde(): Boolean = IdeDetector.isEducationalIde()

    private fun isPyCharmEducational(): Boolean = IdeDetector.isPyCharmEducational()
  }
}