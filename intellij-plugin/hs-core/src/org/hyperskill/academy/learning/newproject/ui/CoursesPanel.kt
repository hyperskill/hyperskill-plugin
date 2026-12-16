package org.hyperskill.academy.learning.newproject.ui

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationNamesInfo
import com.intellij.ui.JBCardLayout
import com.intellij.ui.OnePixelSplitter
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBPanelWithEmptyText
import com.intellij.ui.components.panels.NonOpaquePanel
import com.intellij.util.ui.AsyncProcessIcon
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.hyperskill.academy.learning.EduBrowser
import org.hyperskill.academy.learning.EduNames
import org.hyperskill.academy.learning.courseFormat.Course
import org.hyperskill.academy.learning.courseFormat.CourseMode
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.hyperskill.academy.learning.newproject.CourseCreationInfo
import org.hyperskill.academy.learning.newproject.CoursesDownloadingException
import org.hyperskill.academy.learning.newproject.ui.coursePanel.CoursePanel
import org.hyperskill.academy.learning.newproject.ui.coursePanel.SelectCourseBackgroundColor
import org.hyperskill.academy.learning.newproject.ui.coursePanel.groups.CoursesGroup
import org.hyperskill.academy.learning.newproject.ui.coursePanel.groups.CoursesListPanel
import org.hyperskill.academy.learning.newproject.ui.filters.CoursesSearchComponent
import org.hyperskill.academy.learning.newproject.ui.welcomeScreen.JBACourseFromStorage
import org.jetbrains.annotations.VisibleForTesting
import java.awt.BorderLayout
import java.awt.Rectangle
import javax.swing.JComponent
import javax.swing.JPanel


private const val CONTENT_CARD_NAME = "CONTENT"
private const val LOADING_CARD_NAME = "PROGRESS"
private const val NO_COURSES = "NO_COURSES"

abstract class CoursesPanel(
  private val coursesProvider: CoursesPlatformProvider,
  private val scope: CoroutineScope,
  disposable: Disposable
) : JPanel() {

  @VisibleForTesting
  @Suppress("LeakingThis")
  var coursePanel: CoursePanel = createCoursePanel(disposable)

  protected val coursesSearchComponent: CoursesSearchComponent = CoursesSearchComponent(
    getEmptySearchText(),
    { coursesGroups },
    { groups -> updateModel(groups, selectedCourse) }
  )
  private val coursesListDecorator = CoursesListDecorator(this.createCoursesListPanel(), this.tabDescription(), this.toolbarAction())

  private val cardLayout = JBCardLayout()
  private lateinit var noCoursesPanel: JPanel
  protected val coursesGroups = mutableListOf<CoursesGroup>()

  @Volatile
  private var loadingFinished = false

  val languageSettings get() = coursePanel.languageSettings
  private val selectedCourse get() = coursesListDecorator.getSelectedCourse()

  init {
    layout = cardLayout
    background = SelectCourseBackgroundColor
    coursesListDecorator.setSelectionListener { this.processSelectionChanged() }

    @Suppress("LeakingThis")
    this.add(createContentPanel(), CONTENT_CARD_NAME)
    this.add(createLoadingPanel(), LOADING_CARD_NAME)
    @Suppress("LeakingThis")
    noCoursesPanel = createNoCoursesPanel()
    this.add(noCoursesPanel, NO_COURSES)
    showProgressState()
  }

  open fun updateModelAfterCourseDeletedFromStorage(deletedCourse: JBACourseFromStorage) {
    // Remove the deleted course from coursesGroups
    val updatedGroups = coursesGroups.map { group ->
      CoursesGroup(group.name, group.courses.filter { it.id != deletedCourse.id })
    }.filter { it.courses.isNotEmpty() }

    coursesGroups.clear()
    coursesGroups.addAll(updatedGroups)

    updateModel(coursesGroups, null, true)
  }

  private fun getEmptySearchText(): String = EduCoreBundle.message("course.dialog.search.placeholder")

  open fun createNoCoursesPanel(): JPanel {
    val emptyTextPanel = JBPanelWithEmptyText()
    setNoCoursesPanelDefaultText(emptyTextPanel)

    return emptyTextPanel
  }

  open fun showErrorMessage(e: CoursesDownloadingException) {}

  protected open fun createContentPanel(): JPanel {
    val mainPanel = JPanel(BorderLayout()).apply {
      add(coursesSearchComponent, BorderLayout.PAGE_START)
      add(createSplitPane(), BorderLayout.CENTER)
      background = SelectCourseBackgroundColor
    }

    return mainPanel
  }

  suspend fun loadCourses() {
    try {
      coursesGroups.addAll(withContext(Dispatchers.IO) {
        coursesProvider.loadCourses()
      })
    }
    catch (e: CoursesDownloadingException) {
      showErrorMessage(e)
    }

    loadingFinished = true
    if (isShowing) {
      onTabSelection()
    }
  }

  fun onTabSelection() {
    if (loadingFinished) {
      updateFilters(coursesGroups)
      // Before the list is filled: if that fails, the loading icon must not stay there forever
      showContent(coursesGroups.isEmpty())
      updateModel(coursesGroups, null)
    }
  }

  private fun createSplitPane(): JPanel {
    val splitPane = OnePixelSplitter()
    splitPane.firstComponent = coursesListDecorator
    splitPane.secondComponent = coursePanel
    splitPane.divider.background = CoursePanel.DIVIDER_COLOR
    splitPane.proportion = 0.46f

    val splitPaneRoot = NonOpaquePanel() // needed to set borders
    splitPaneRoot.add(splitPane, BorderLayout.CENTER)
    splitPaneRoot.border = JBUI.Borders.customLine(CoursePanel.DIVIDER_COLOR, 1, 0, 0, 0)
    return splitPaneRoot
  }

  protected open fun toolbarAction(): ToolbarActionWrapper? = null

  protected open fun tabDescription(): String? = null

  private fun createLoadingPanel() = JPanel(BorderLayout()).apply {
    add(CenteredIcon(), BorderLayout.CENTER)
  }

  protected open fun setNoCoursesPanelDefaultText(panel: JBPanelWithEmptyText) {
    val text = panel.emptyText
    text.text = EduCoreBundle.message("course.dialog.no.courses", ApplicationNamesInfo.getInstance().fullProductName)
    text.appendSecondaryText(EduCoreBundle.message("help.use.guide1") + " ", SimpleTextAttributes.GRAYED_ATTRIBUTES, null)
    @Suppress("DialogTitleCapitalization") // it's ok to start from lowercase as it's the second part of a sentence
    text.appendSecondaryText(
      EduCoreBundle.message("help.use.guide2"),
      SimpleTextAttributes.LINK_ATTRIBUTES
    ) { EduBrowser.getInstance().browse(EduNames.NO_COURSES_URL) }
  }

  private fun showProgressState() = cardLayout.show(this, LOADING_CARD_NAME)

  protected fun showContent(empty: Boolean) {
    if (empty) {
      cardLayout.show(this, NO_COURSES)
      return
    }
    cardLayout.show(this, CONTENT_CARD_NAME)
  }

  protected fun updateNoCoursesPanel() {
    val newPanel = createNoCoursesPanel()
    val index = getComponentZOrder(noCoursesPanel)
    remove(noCoursesPanel)
    noCoursesPanel = newPanel
    add(noCoursesPanel, NO_COURSES, index)
    revalidate()
    repaint()
  }

  protected open fun updateFilters(coursesGroups: List<CoursesGroup>) {
    coursesSearchComponent.updateFilters(coursesGroups)
  }

  protected open fun createCoursesListPanel(): CoursesListPanel = CoursesListWithResetFilters()

  open fun processSelectionChanged() {
    val course = selectedCourse
    if (course != null) {
      coursePanel.bindCourse(course)
    }
    else {
      coursePanel.showEmptyState()
    }
    doValidation()
  }

  fun doValidation() {
    coursePanel.doValidation()
  }

  /** The groups the list shows out of [groups], all by default; e.g. one tab of them */
  protected open fun groupsToShow(groups: List<CoursesGroup>): List<CoursesGroup> = groups

  fun updateModel(allCoursesGroups: List<CoursesGroup>, courseToSelect: Course?, filterCourses: Boolean = true) {
    val coursesGroups = groupsToShow(allCoursesGroups)
    if (filterCourses) {
      val filteredCoursesGroups = coursesGroups.map {
        CoursesGroup(it.name, coursesSearchComponent.filterCourses(it.courses))
      }
      coursesListDecorator.updateModel(filteredCoursesGroups, courseToSelect)
    }
    else {
      coursesListDecorator.updateModel(coursesGroups, courseToSelect)
    }
  }

  fun scheduleUpdateAfterLogin() {
    scope.launch {
      updateCoursesAfterLogin()
    }
  }

  protected open suspend fun updateCoursesAfterLogin(preserveSelection: Boolean = true) {
    updateFilters(coursesGroups)
    showContent(coursesGroups.isEmpty())

    // hack: selection in org.hyperskill.academy.learning.newproject.ui.coursePanel.groups.CoursesListPanel.updateModel can't scroll correctly
    // as all the child components have 0 bounds at the moment of update
    val courseToSelect = selectedCourse
    updateModel(coursesGroups, null)
    if (preserveSelection) {
      coursesListDecorator.setSelectedValue(courseToSelect)
    }
  }

  open inner class CoursesListWithResetFilters : CoursesListPanel() {

    override fun resetFilters() {
      coursesSearchComponent.resetSearchField()
      coursesSearchComponent.resetSelection()
      updateModel(coursesGroups, null, true)
    }
  }

  protected open fun createCoursePanel(disposable: Disposable): CoursePanel {
    return DialogCoursePanel(disposable)
  }

  private inner class DialogCoursePanel(disposable: Disposable) : CoursePanel(disposable, true) {
    override fun joinCourseAction(info: CourseCreationInfo, mode: CourseMode) {
      coursesProvider.joinAction(info, mode, this)
    }
  }
}

private class CenteredIcon : AsyncProcessIcon.Big("Loading") {
  override fun calculateBounds(container: JComponent): Rectangle {
    val size = container.size
    val iconSize = preferredSize
    return Rectangle((size.width - iconSize.width) / 2, (size.height - iconSize.height) / 2, iconSize.width, iconSize.height)
  }
}
