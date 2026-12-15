package org.hyperskill.academy.learning.stepik.hyperskill.newProjectUI

import com.intellij.openapi.ui.VerticalFlowLayout
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBRadioButton
import com.intellij.ui.components.panels.HorizontalLayout
import com.intellij.ui.components.panels.NonOpaquePanel
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import org.hyperskill.academy.learning.EduBrowser
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillProject
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.hyperskill.academy.learning.newproject.ui.GRAY_COLOR
import org.hyperskill.academy.learning.newproject.ui.coursePanel.CourseBindData
import org.hyperskill.academy.learning.newproject.ui.coursePanel.CourseSelectionListener
import org.hyperskill.academy.learning.newproject.ui.coursePanel.DESCRIPTION_AND_SETTINGS_TOP_OFFSET
import org.jetbrains.annotations.VisibleForTesting
import java.awt.Font
import javax.swing.ButtonGroup

/**
 * The projects of a course, under its description in the course dialog, see [HyperskillTrackCourse.projects].
 *
 * The learner picks one, or none to learn the course's topics only, and **Start** saves the choice, see [HyperskillCourseChoice].
 * A free account can't choose a project: it sees them marked Premium, and the mark opens the plans
 */
class HyperskillTrackProjectsPanel(leftMargin: Int) : NonOpaquePanel(VerticalFlowLayout(0, 5)), CourseSelectionListener {

  init {
    border = JBUI.Borders.empty(DESCRIPTION_AND_SETTINGS_TOP_OFFSET, leftMargin, 0, 0)
    isVisible = false
  }

  override fun onCourseSelectionChanged(data: CourseBindData) {
    removeAll()
    val course = data.course as? HyperskillTrackCourse
    isVisible = course != null && course.projects.isNotEmpty()
    if (course != null && isVisible) {
      add(JBLabel(EduCoreBundle.message("course.dialog.hyperskill.track.projects")).apply {
        font = JBFont.label().biggerOn(2f).deriveFont(Font.BOLD)
      })
      if (course.projectsNeedPremium) {
        addPremiumProjects(course.projects)
      }
      else {
        addProjectChoice(course)
      }
    }
    revalidate()
    repaint()
  }

  private fun addPremiumProjects(projects: List<HyperskillProject>) {
    add(JBLabel(EduCoreBundle.message("course.dialog.hyperskill.track.projects.premium")).apply { foreground = GRAY_COLOR })
    for (project in projects) {
      add(NonOpaquePanel(HorizontalLayout(JBUI.scale(8))).apply {
        add(JBLabel(project.title))
        add(ActionLink(EduCoreBundle.message("course.dialog.hyperskill.track.project.premium")) {
          EduBrowser.getInstance().browse(HyperskillCourseChoice.pricingUrl)
        })
      })
    }
  }

  private fun addProjectChoice(course: HyperskillTrackCourse) {
    val group = ButtonGroup()
    fun addOption(text: String, project: HyperskillProject?) {
      val button = JBRadioButton(text, course.chosenProject?.id == project?.id).apply {
        isOpaque = false
        addActionListener { course.chosenProject = project }
      }
      group.add(button)
      add(button)
    }

    addOption(EduCoreBundle.message("course.dialog.hyperskill.track.projects.none"), null)
    for (project in course.projects) {
      addOption(project.title, project)
    }
  }

  @VisibleForTesting
  fun optionTexts(): List<String> = components.mapNotNull { (it as? JBRadioButton)?.text }
}
