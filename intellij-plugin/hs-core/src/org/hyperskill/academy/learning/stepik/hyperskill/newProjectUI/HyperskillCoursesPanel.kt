package org.hyperskill.academy.learning.stepik.hyperskill.newProjectUI

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationActivationListener
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.runInEdt
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.ui.VerticalFlowLayout
import com.intellij.openapi.wm.IdeFrame
import com.intellij.ui.components.JBTabbedPane
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.hyperskill.academy.learning.EduLogInListener
import org.hyperskill.academy.learning.courseFormat.Course
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.hyperskill.academy.learning.newproject.ui.CourseCardComponent
import org.hyperskill.academy.learning.newproject.ui.CoursesPanel
import org.hyperskill.academy.learning.newproject.ui.coursePanel.SelectCourseBackgroundColor
import org.hyperskill.academy.learning.newproject.ui.coursePanel.groups.CoursesGroup
import org.hyperskill.academy.learning.newproject.ui.welcomeScreen.JBACourseFromStorage
import org.hyperskill.academy.learning.stepik.StepikNames
import org.hyperskill.academy.learning.stepik.hyperskill.JBA_HELP
import org.hyperskill.academy.learning.stepik.hyperskill.newProjectUI.notLoggedInPanel.HyperskillLoginStrip
import org.hyperskill.academy.learning.stepik.hyperskill.newProjectUI.notLoggedInPanel.HyperskillNotLoggedInPanel
import org.hyperskill.academy.learning.stepik.hyperskill.settings.HyperskillSettings
import java.awt.BorderLayout
import java.awt.Dimension
import javax.swing.JPanel

private val LOG = logger<HyperskillCoursesPanel>()

class HyperskillCoursesPanel(
  private val platformProvider: HyperskillPlatformProvider,
  private val scope: CoroutineScope,
  private val disposable: Disposable
) : CoursesPanel(platformProvider, scope, disposable) {

  /** Set once the learner has gone to the website to choose a course, see [HyperskillSelectTrackPanel] */
  private var isWaitingForWebsiteChoice: Boolean = false

  private var reloadJob: Job? = null

  /** The course whose **Start** the learner pressed before logging in: it starts once they have logged in */
  @Volatile
  private var courseIdToStartAfterLogin: Int? = null

  /**
   * One tab for each group of courses, see [HyperskillPlatformProvider.doLoadCourses]: a group the learner doesn't
   * scroll to is still seen. Set by [createContentPanel], which the constructor of [CoursesPanel] calls, so it has no initializer
   */
  private lateinit var tabs: JBTabbedPane

  /** The names of the groups the tabs show, in their order */
  private var tabGroupNames: List<String> = emptyList()

  private var isUpdatingTabs: Boolean = false

  init {
    subscribeToLoginEvents(disposable)
  }

  private fun subscribeToLoginEvents(disposable: Disposable) {
    val connection = ApplicationManager.getApplication().messageBus.connect(disposable)
    connection.subscribe(
      HyperskillSettings.LOGGED_IN_TO_HYPERSKILL,
      object : EduLogInListener {
        override fun userLoggedIn() {
          LOG.info("userLoggedIn event received")
          runInEdt(ModalityState.any()) {
            onUserLoggedIn()
          }
        }
      }
    )
  }

  private fun onUserLoggedIn() {
    LOG.info("Updating panels after login")

    loginStrip?.let { strip ->
      val parent = strip.parent
      parent.remove(strip)
      parent.revalidate()
      parent.repaint()
    }

    // Update no courses panel (it may show different content based on login state)
    updateNoCoursesPanel()

    // Load courses and update UI: the course of the account and its projects
    scope.launch {
      updateCoursesAfterLogin(false)
      startCourseChosenBeforeLogin()
    }
    LOG.info("Panel update completed")
  }

  /**
   * **Start** on [course] before the login: the learner signs up or logs in in the browser,
   * and the course starts once they have, see [startCourseChosenBeforeLogin]
   */
  fun startAfterLogin(course: HyperskillTrackCourse) {
    LOG.info("The course ${course.id} starts after the login")
    courseIdToStartAfterLogin = course.id
    loginStrip?.showWaitingFor(course.name)
  }

  /** The courses are loaded again after the login: the course is one of them, now with the projects the account can choose */
  private fun startCourseChosenBeforeLogin() {
    val courseId = courseIdToStartAfterLogin ?: return
    courseIdToStartAfterLogin = null
    val course = coursesGroups.asSequence()
      .flatMap { it.courses }
      .filterIsInstance<HyperskillTrackCourse>()
      .find { it.id == courseId }
    if (course == null) {
      LOG.warn("The course $courseId chosen before the login isn't listed after it")
      return
    }
    selectTabOf(course)
    updateModel(coursesGroups, course)
    // Saving the choice shows a modal progress, which is not for the inside of a coroutine
    ApplicationManager.getApplication().invokeLater(
      { HyperskillCourseChoice.chooseAndStart(course, this) },
      ModalityState.stateForComponent(this)
    )
  }

  private val loginStrip: HyperskillLoginStrip?
    get() = UIUtil.findComponentOfType(this, HyperskillLoginStrip::class.java)

  override fun tabDescription(): String {
    val linkText = """<a href="$JBA_HELP">${StepikNames.PLUGIN_NAME}</a>"""
    return EduCoreBundle.message("hyperskill.courses.explanation", linkText)
  }

  override fun updateModelAfterCourseDeletedFromStorage(deletedCourse: JBACourseFromStorage) {
    // Update UI immediately to remove the course card
    super.updateModelAfterCourseDeletedFromStorage(deletedCourse)

    // Reload courses from API in background to refresh the list
    scope.launch {
      val reloadedGroups = withContext(Dispatchers.IO) { platformProvider.loadCourses() }
      coursesGroups.clear()
      coursesGroups.addAll(reloadedGroups)
      showContent(coursesGroups.isEmpty())
    }
  }

  /**
   * Called from the constructor of [CoursesPanel], before the fields of this class are initialized,
   * and again after a login
   */
  override fun createNoCoursesPanel(): JPanel {
    return if (isLoggedIn()) {
      HyperskillSelectTrackPanel(onWebsiteOpened = { waitForWebsiteChoice() }, onRefresh = { reloadCourses() })
    }
    else {
      // Before the login the list is empty only when the catalog can't be loaded, e.g. offline
      HyperskillNotLoggedInPanel()
    }
  }

  /**
   * The learner chooses a course or a project on the website and comes back to the IDE.
   * The list is loaded again each time the IDE is activated until the choice shows up
   */
  private fun waitForWebsiteChoice() {
    if (isWaitingForWebsiteChoice) return
    isWaitingForWebsiteChoice = true
    LOG.info("Waiting for a course to be chosen on the website")

    ApplicationManager.getApplication().messageBus.connect(disposable).subscribe(
      ApplicationActivationListener.TOPIC,
      object : ApplicationActivationListener {
        override fun applicationActivated(ideFrame: IdeFrame) {
          if (isWaitingForWebsiteChoice) {
            reloadCourses()
          }
        }
      }
    )
  }

  private fun reloadCourses() {
    if (reloadJob?.isActive == true) return
    reloadJob = scope.launch {
      updateCoursesAfterLogin(false)
      if (coursesGroups.isNotEmpty()) {
        LOG.info("A course chosen on the website has been found")
        isWaitingForWebsiteChoice = false
      }
    }
  }

  override fun createCoursesListPanel() = HyperskillCoursesListPanel()

  /**
   * Called from the constructor of [CoursesPanel].
   * Before the login the catalog is listed too, under the offer of an account, which starting a course needs
   */
  override fun createContentPanel(): JPanel {
    LOG.info("createContentPanel called, isLoggedIn=${isLoggedIn()}")
    val coursesContent = super.createContentPanel()
    tabs = createTabs()
    val top = JPanel(VerticalFlowLayout(VerticalFlowLayout.TOP, 0, 0, true, false)).apply {
      background = SelectCourseBackgroundColor
      if (!isLoggedIn()) {
        add(HyperskillLoginStrip())
      }
      add(tabs)
    }
    return JPanel(BorderLayout()).apply {
      background = SelectCourseBackgroundColor
      add(top, BorderLayout.PAGE_START)
      add(coursesContent, BorderLayout.CENTER)
    }
  }

  private fun createTabs(): JBTabbedPane = JBTabbedPane().apply {
    tabComponentInsets = JBUI.emptyInsets()
    background = SelectCourseBackgroundColor
    border = JBUI.Borders.emptyLeft(8)
    isVisible = false
    addChangeListener {
      if (!isUpdatingTabs) {
        updateModel(coursesGroups, null)
      }
    }
  }

  /** Called whenever the courses are loaded, before the list is filled */
  override fun updateFilters(coursesGroups: List<CoursesGroup>) {
    super.updateFilters(coursesGroups)
    updateTabs(coursesGroups)
  }

  /** A tab for each group with the number of its courses, the selected one kept. Hidden when there is one group */
  private fun updateTabs(groups: List<CoursesGroup>) {
    val selectedName = selectedGroupName
    isUpdatingTabs = true
    try {
      tabs.removeAll()
      for (group in groups) {
        val title = EduCoreBundle.message("course.dialog.hyperskill.group.tab", group.name, group.courses.size)
        tabs.addTab(title, EmptyPage())
      }
      tabGroupNames = groups.map { it.name }
      if (groups.isNotEmpty()) {
        tabs.selectedIndex = tabGroupNames.indexOf(selectedName).takeIf { it >= 0 } ?: 0
      }
      tabs.isVisible = groups.size > 1
    }
    finally {
      isUpdatingTabs = false
    }
  }

  /**
   * The list under the tabs is the same for all of them, so their own pages are empty. Still, a page has to be as wide as the dialog:
   * the tabs ask for the height they would take in the width of their pages, and in a page of no width they stand one under another
   */
  private inner class EmptyPage : JPanel() {
    override fun getPreferredSize(): Dimension = Dimension(tabs.parent?.width ?: 0, 0)
  }

  private val selectedGroupName: String?
    get() = if (::tabs.isInitialized) tabGroupNames.getOrNull(tabs.selectedIndex) else null

  /** The group of the selected tab, its name left out: the tab tells it */
  override fun groupsToShow(groups: List<CoursesGroup>): List<CoursesGroup> {
    if (!::tabs.isInitialized || !tabs.isVisible) return groups
    val name = selectedGroupName ?: return groups
    return groups.filter { it.name == name }.map { CoursesGroup("", it.courses) }
  }

  private fun selectTabOf(course: Course) {
    val group = coursesGroups.find { group -> group.courses.any { it === course } } ?: return
    val index = tabGroupNames.indexOf(group.name)
    if (index < 0 || index == tabs.selectedIndex) return
    isUpdatingTabs = true
    try {
      tabs.selectedIndex = index
    }
    finally {
      isUpdatingTabs = false
    }
  }

  override suspend fun updateCoursesAfterLogin(preserveSelection: Boolean) {
    val academyCoursesGroups = withContext(Dispatchers.IO) { platformProvider.loadCourses() }
    coursesGroups.clear()
    coursesGroups.addAll(academyCoursesGroups)
    super.updateCoursesAfterLogin(false)
  }

  private fun isLoggedIn() = HyperskillSettings.INSTANCE.account != null

  inner class HyperskillCoursesListPanel : CoursesListWithResetFilters() {
    override fun createCardForNewCourse(course: Course): CourseCardComponent {
      return HyperskillCourseCard(course)
    }
  }
}