package org.hyperskill.academy.learning.stepik.hyperskill.newProjectUI.notLoggedInPanel

import com.intellij.ide.ui.laf.darcula.ui.DarculaButtonUI
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.panels.NonOpaquePanel
import com.intellij.util.ui.JBUI
import org.hyperskill.academy.learning.authUtils.AuthorizationPlace
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.hyperskill.academy.learning.newproject.ui.coursePanel.CoursePanel
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillConnector
import org.jetbrains.annotations.VisibleForTesting
import java.awt.BorderLayout
import java.awt.FlowLayout
import javax.swing.JButton
import javax.swing.JPanel

/**
 * The strip above the list of courses while the learner isn't logged in: the courses are there to look at,
 * and the strip offers an account, which starting a course needs. Removed once the learner logs in
 */
class HyperskillLoginStrip : JPanel(BorderLayout(JBUI.scale(16), 0)) {
  private val label = JBLabel(EduCoreBundle.message("course.dialog.hyperskill.login.strip.text")).apply {
    setAllowAutoWrapping(true)
  }

  @get:VisibleForTesting
  val text: String get() = label.text

  init {
    background = JBColor.namedColor("SelectCourse.Hyperskill.HyperskillNotLoggedInPanel.LoginBanner.backgroundColor", 0xF7F8FA, 0x2B2D30)
    border = JBUI.Borders.compound(
      JBUI.Borders.customLine(CoursePanel.DIVIDER_COLOR, 0, 0, 1, 0),
      JBUI.Borders.empty(10, 16)
    )
    add(label, BorderLayout.CENTER)

    // Both open the same page of the website, see HyperskillConnector.doSignUp
    val buttons = NonOpaquePanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(8), 0)).apply {
      add(JButton(EduCoreBundle.message("course.dialog.hyperskill.jba.on.hyperskill.sign.up")).apply {
        // An opaque button fills its insets around the rounded body with a dark color
        isOpaque = false
        putClientProperty(DarculaButtonUI.DEFAULT_STYLE_KEY, true)
        addActionListener { HyperskillConnector.getInstance().doSignUp(authorizationPlace = AuthorizationPlace.START_COURSE_DIALOG) }
      })
      add(JButton(EduCoreBundle.message("course.dialog.hyperskill.jba.on.hyperskill.log.in")).apply {
        isOpaque = false
        addActionListener { HyperskillConnector.getInstance().doAuthorize(authorizationPlace = AuthorizationPlace.START_COURSE_DIALOG) }
      })
    }
    add(buttons, BorderLayout.EAST)
  }

  /** Tells the learner that [courseName] starts once they have signed up or logged in in the browser */
  fun showWaitingFor(courseName: String) {
    label.text = EduCoreBundle.message("course.dialog.hyperskill.login.strip.waiting", courseName)
  }
}
