package org.hyperskill.academy.learning.stepik.hyperskill.newProjectUI

import com.intellij.openapi.ui.VerticalFlowLayout
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBRadioButton
import com.intellij.ui.components.panels.NonOpaquePanel
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import org.hyperskill.academy.learning.EduBrowser
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillProject
import org.hyperskill.academy.learning.messages.EduCoreBundle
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
 * A free account can't choose a project: it sees them listed under a note whose Premium link opens the plans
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

  /** One link to the plans, in the note above the projects: a mark on every project would repeat the same */
  private fun addPremiumProjects(projects: List<HyperskillProject>) {
    add(panel {
      row {
        comment(EduCoreBundle.message("course.dialog.hyperskill.track.projects.premium")) {
          EduBrowser.getInstance().browse(HyperskillCourseChoice.pricingUrl)
        }
      }
    }.apply { isOpaque = false })
    for (project in projects) {
      add(JBLabel(project.title))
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
