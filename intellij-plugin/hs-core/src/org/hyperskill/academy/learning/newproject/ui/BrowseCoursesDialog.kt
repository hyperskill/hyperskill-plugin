package org.hyperskill.academy.learning.newproject.ui

import com.intellij.ide.plugins.DynamicPluginListener
import com.intellij.ide.plugins.IdeaPluginDescriptor
import com.intellij.notification.Notification
import com.intellij.notification.Notifications
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.asContextElement
import com.intellij.openapi.application.runInEdt
import com.intellij.openapi.util.Disposer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.hyperskill.academy.learning.EduLogInListener
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.hyperskill.academy.learning.newproject.ui.coursePanel.SelectCourseBackgroundColor
import org.hyperskill.academy.learning.stepik.hyperskill.metrics.HyperskillMetricsService
import org.hyperskill.academy.learning.stepik.hyperskill.newProjectUI.notLoggedInPanel.HyperskillNotLoggedInPanel
import org.hyperskill.academy.learning.stepik.hyperskill.settings.HyperskillSettings
import org.jetbrains.annotations.NonNls
import java.awt.CardLayout
import java.awt.event.ActionEvent
import javax.swing.AbstractAction
import javax.swing.Action
import javax.swing.JComponent
import javax.swing.JPanel
import kotlin.coroutines.CoroutineContext

class BrowseCoursesDialog(place: CourseDialogPlace = CourseDialogPlace.MENU) : OpenCourseDialogBase(), CoroutineScope {
  private val job = SupervisorJob()
  private val panel = CoursesPanelWithTabs(this, disposable)

  /**
   * The first step for a learner who isn't logged in: what Hyperskill Academy is. **Next** leads to the courses,
   * which load meanwhile. `null` once the courses are shown
   */
  private var intro: JComponent? = if (HyperskillSettings.INSTANCE.account == null) HyperskillNotLoggedInPanel(showLoginButtons = false) else null

  private val content = JPanel(CardLayout()).apply { background = SelectCourseBackgroundColor }

  private val nextAction = NextAction()

  /**
   * The bar at the bottom with **Next**, on the first step only. The courses need no button: the dialog closes with its
   * cross or Esc, and **Close** read as if something had to be finished first. Set by [createSouthPanel], which [init] calls
   */
  private var southPanel: JComponent? = null

  override val coroutineContext: CoroutineContext
    get() = job + Dispatchers.Main + ModalityState.any().asContextElement()

  init {
    title = EduCoreBundle.message("course.dialog.title")
    content.add(panel, COURSES_CARD)
    intro?.let {
      content.add(it, INTRO_CARD)
      (content.layout as CardLayout).show(content, INTRO_CARD)
    }
    init()
    rootPane.background = SelectCourseBackgroundColor

    Disposer.register(disposable) { job.cancel() }
    setupPluginListeners(disposable)
    // Logged in meanwhile, e.g. from the website: the courses of the account are what's left to see
    ApplicationManager.getApplication().messageBus.connect(disposable).subscribe(
      HyperskillSettings.LOGGED_IN_TO_HYPERSKILL,
      object : EduLogInListener {
        override fun userLoggedIn() {
          runInEdt(ModalityState.any()) { showCourses() }
        }
      }
    )
    panel.loadCourses()
    HyperskillMetricsService.getInstance().courseDialogOpened(place)
  }

  override fun createActions(): Array<out Action> = arrayOf(nextAction)

  override fun createSouthPanel(): JComponent? {
    if (intro == null) return null
    return super.createSouthPanel().also { southPanel = it }
  }

  override fun createCenterPanel(): JComponent = content

  override fun getPreferredFocusedComponent(): JComponent = intro ?: panel

  private fun showCourses() {
    if (intro == null) return
    intro = null
    (content.layout as CardLayout).show(content, COURSES_CARD)
    panel.onShown()
    southPanel?.isVisible = false
    rootPane.defaultButton = null
  }

  /** **Next** at the bottom right of the first step */
  private inner class NextAction : AbstractAction(EduCoreBundle.message("course.dialog.hyperskill.intro.next")) {
    init {
      putValue(DEFAULT_ACTION, true)
    }

    override fun actionPerformed(e: ActionEvent) {
      showCourses()
    }
  }

  private fun setupPluginListeners(disposable: Disposable) {
    val connection = ApplicationManager.getApplication().messageBus.connect(disposable)
    connection.subscribe(DynamicPluginListener.TOPIC, object : DynamicPluginListener {
      override fun pluginLoaded(pluginDescriptor: IdeaPluginDescriptor) {
        panel.doValidation()
      }

      override fun beforePluginUnload(pluginDescriptor: IdeaPluginDescriptor, isUpdate: Boolean) {
        ApplicationManager.getApplication().invokeLater { panel.doValidation() }
      }
    })
    connection
      // TODO: find out a better way to be notified when plugin installation finishes
      .subscribe(Notifications.TOPIC, object : Notifications {
        override fun notify(notification: Notification) {
          if (notification.groupId == IDE_AND_PLUGIN_UPDATES_NOTIFICATION_GROUP) {
            panel.doValidation()
            // TODO: investigate why it leads to IDE freeze when you install python plugin
            // ApplicationManager.getApplication().invokeLater {
            //  PluginManagerConfigurable.shutdownOrRestartApp()
            // }
          }
        }
      })
  }

  companion object {
    @NonNls
    const val ACTION_PLACE = "COURSE_SELECTION_DIALOG"

    private const val COURSES_CARD = "COURSES"
    private const val INTRO_CARD = "INTRO"

    // The group of `UpdateChecker.getNotificationGroup()`. The class itself can't be used:
    // since 2026.3 it belongs to the internal `intellij.platform.ide.updateChecker` module, which plugins can't depend on
    @NonNls
    private const val IDE_AND_PLUGIN_UPDATES_NOTIFICATION_GROUP = "IDE and Plugin Updates"
  }
}
