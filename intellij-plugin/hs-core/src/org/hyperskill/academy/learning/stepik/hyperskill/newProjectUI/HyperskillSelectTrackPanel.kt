package org.hyperskill.academy.learning.stepik.hyperskill.newProjectUI

import com.intellij.ide.BrowserUtil
import com.intellij.ide.ui.laf.darcula.ui.DarculaButtonUI
import com.intellij.openapi.util.text.HtmlBuilder
import com.intellij.openapi.util.text.HtmlChunk
import com.intellij.ui.components.panels.Wrapper
import com.intellij.ui.dsl.builder.Align
import com.intellij.ui.dsl.builder.TopGap
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.dsl.gridLayout.UnscaledGapsY
import com.intellij.util.ui.JBFont
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.hyperskill.academy.learning.stepik.hyperskill.HYPERSKILL_URL
import org.hyperskill.academy.learning.stepik.hyperskill.newProjectUI.notLoggedInPanel.loadIcon
import java.awt.BorderLayout
import javax.swing.JLabel
import javax.swing.JPanel

/**
 * Shown to a logged-in learner who has nothing to open yet.
 * The course is chosen on the website. The dialog stays open meanwhile: once a course or a project is chosen,
 * it appears in the list when the learner comes back to the IDE, see [HyperskillCoursesPanel]
 *
 * @param onWebsiteOpened called when the learner has gone to the website to choose
 * @param onRefresh called when the learner asks to look for the choice again
 */
class HyperskillSelectTrackPanel(
  private val onWebsiteOpened: () -> Unit,
  private val onRefresh: () -> Unit
) : JPanel(BorderLayout()) {
  private val icon = loadIcon("selectCourseDialog/hyperskill/select-track.png", this::class.java.classLoader)

  /** Whether the learner has gone to the website to choose a course */
  var isWaitingForChoice: Boolean = false
    private set

  init {
    showContent()
  }

  private fun showContent() {
    removeAll()
    add(createContent(), BorderLayout.CENTER)
    revalidate()
    repaint()
  }

  private fun createContent() = panel {
    row {
      val bannerPanel = Wrapper(JLabel(icon))
      cell(bannerPanel).align(Align.FILL)
    }
    row {
      text(EduCoreBundle.message("course.dialog.hyperskill.jba.on.hyperskill.choose.your.course")).applyToComponent {
        font = JBFont.h1().asBold()
      }.align(Align.CENTER)
    }.customize(UnscaledGapsY(40))
    row {
      val descriptionKey = if (isWaitingForChoice) {
        "course.dialog.hyperskill.jba.on.hyperskill.choose.your.course.waiting"
      }
      else {
        "course.dialog.hyperskill.jba.on.hyperskill.choose.your.course.description"
      }
      val text = HtmlBuilder()
        .appendRaw(EduCoreBundle.message(descriptionKey))
        .wrapWith(HtmlChunk.div("text-align: center;"))
        .toString()
      comment(text, maxLineLength = 40).align(Align.CENTER)
    }
    row {
      button(EduCoreBundle.message("course.dialog.hyperskill.jba.on.hyperskill.select.course")) {
        openCatalog()
      }.applyToComponent {
        this.putClientProperty(DarculaButtonUI.DEFAULT_STYLE_KEY, !isWaitingForChoice)
        requestFocus()
      }.align(Align.CENTER)
    }.topGap(TopGap.SMALL)
    if (isWaitingForChoice) {
      row {
        link(EduCoreBundle.message("course.dialog.hyperskill.jba.on.hyperskill.choose.your.course.refresh")) {
          onRefresh()
        }.align(Align.CENTER)
      }
    }
  }

  private fun openCatalog() {
    BrowserUtil.open(catalogUrl)
    if (!isWaitingForChoice) {
      isWaitingForChoice = true
      showContent()
    }
    onWebsiteOpened()
  }

  companion object {
    private val catalogUrl: String get() = "$HYPERSKILL_URL/courses?utm_source=plugin_ha&utm_medium=plugin&utm_campaign=ha"
  }
}
