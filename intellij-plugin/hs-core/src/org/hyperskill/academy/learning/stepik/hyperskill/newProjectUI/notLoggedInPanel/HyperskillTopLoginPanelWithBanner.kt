package org.hyperskill.academy.learning.stepik.hyperskill.newProjectUI.notLoggedInPanel

import com.intellij.ide.ui.laf.darcula.ui.DarculaButtonUI
import com.intellij.openapi.ui.VerticalFlowLayout
import com.intellij.ui.components.panels.Wrapper
import com.intellij.ui.dsl.builder.MAX_LINE_LENGTH_WORD_WRAP
import com.intellij.ui.dsl.builder.TopGap
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.IconUtil
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import org.hyperskill.academy.learning.authUtils.AuthorizationPlace
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillConnector
import java.awt.BorderLayout
import java.awt.Font
import javax.swing.JLabel
import javax.swing.JPanel


private const val PANEL_GAP = 40
private const val LOGO_HEIGHT = 40
private const val ICON_PANEL_TOP_GAP = 20
private const val ICON_PANEL_LEFT_GAP = 29
private const val ICON_PANEL_BOTTOM_GAP = 10
private const val ICON_PANEL_RIGHT_GAP = 0
private const val TITLE_FONT_FACTOR = 7f
private const val MASCOT_LEFT_GAP = 24

/**
 * The banner of the page for a learner who isn't logged in: what Hyperskill Academy is, and how to start, with the
 * waving mascot on the right. It has no background of its own: it is part of the page.
 *
 * @param showLoginButtons whether it has the buttons that create an account or log in. Without them the banner is the
 * first step of the course dialog: it says why an account is needed, and the dialog's **Next** leads to the courses
 */
class HyperskillTopLoginPanelWithBanner(private val showLoginButtons: Boolean = true) : Wrapper() {

  init {
    isOpaque = false
    border = JBUI.Borders.empty(PANEL_GAP)

    setContent(JPanel(BorderLayout()).apply {
      isOpaque = false
      add(createLeftPanel(), BorderLayout.CENTER)
      add(HyperskillMascot().apply { border = JBUI.Borders.emptyLeft(MASCOT_LEFT_GAP) }, BorderLayout.LINE_END)
    })
  }

  private fun createLeftPanel(): JPanel {
    val iconPanel = createIconPanel()
    val labelAndButtonPanel = createLabelAndButtonPanel()

    return JPanel(VerticalFlowLayout()).apply {
      isOpaque = false
      add(iconPanel)
      add(labelAndButtonPanel)
    }
  }

  private fun createLabelAndButtonPanel() = panel {
    row {
      // I haven't found anything more suitable than text()
      @Suppress("DialogTitleCapitalization") text(EduCoreBundle.message("course.dialog.hyperskill.jba.on.hyperskill.label.text")).applyToComponent {
        font = JBFont.regular().biggerOn(TITLE_FONT_FACTOR).deriveFont(Font.PLAIN)
      }
    }
    row {
      // As wide as the banner
      text(
        EduCoreBundle.message("course.dialog.hyperskill.jba.on.hyperskill.description"), maxLineLength = MAX_LINE_LENGTH_WORD_WRAP
      )
    }
    if (!showLoginButtons) {
      row {
        text(EduCoreBundle.message("course.dialog.hyperskill.intro.account"), maxLineLength = MAX_LINE_LENGTH_WORD_WRAP)
      }.topGap(TopGap.SMALL)
    }
    else {
      row {
        // Both open the same page of the website, see HyperskillConnector.doSignUp
        button(EduCoreBundle.message("course.dialog.hyperskill.jba.on.hyperskill.sign.up")) {
          HyperskillConnector.getInstance().doSignUp(authorizationPlace = AuthorizationPlace.START_COURSE_DIALOG)
        }.applyToComponent {
          this.putClientProperty(DarculaButtonUI.DEFAULT_STYLE_KEY, true)
          requestFocus()
        }
        button(EduCoreBundle.message("course.dialog.hyperskill.jba.on.hyperskill.log.in")) {
          HyperskillConnector.getInstance().doAuthorize(authorizationPlace = AuthorizationPlace.START_COURSE_DIALOG)
        }
      }.topGap(TopGap.SMALL)
    }
  }.apply {
    isOpaque = false
    border = JBUI.Borders.emptyLeft(30)
  }

  private fun createIconPanel(): JPanel {
    val jbaAcademyHyperskillLogoIcon = loadIcon(
      "selectCourseDialog/hyperskill/academyHyperskill.svg", HyperskillTopLoginPanelWithBanner::class.java.classLoader
    )

    val scale = JBUI.scale(LOGO_HEIGHT).toFloat() / jbaAcademyHyperskillLogoIcon.iconHeight
    val label = JLabel(IconUtil.scale(jbaAcademyHyperskillLogoIcon, null, scale))

    val iconPanel = JPanel(BorderLayout()).apply {
      isOpaque = false
      add(label, BorderLayout.WEST)
    }

    return Wrapper(iconPanel).apply {
      isOpaque = false
      border = JBUI.Borders.empty(ICON_PANEL_TOP_GAP, ICON_PANEL_LEFT_GAP, ICON_PANEL_BOTTOM_GAP, ICON_PANEL_RIGHT_GAP)
    }
  }
}
