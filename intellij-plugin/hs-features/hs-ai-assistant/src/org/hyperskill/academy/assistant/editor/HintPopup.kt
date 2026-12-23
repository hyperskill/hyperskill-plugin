package org.hyperskill.academy.assistant.editor

import com.intellij.icons.AllIcons
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.event.VisibleAreaListener
import com.intellij.openapi.editor.markup.RangeHighlighter
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.popup.Balloon
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.ui.InplaceButton
import com.intellij.ui.awt.RelativePoint
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.PositionTracker
import org.hyperskill.academy.assistant.AssistantIcons
import org.hyperskill.academy.assistant.AssistantService
import org.hyperskill.academy.assistant.messages.EduAssistantBundle
import org.hyperskill.academy.assistant.model.ChatMessage
import org.hyperskill.academy.assistant.model.HintLadder
import org.hyperskill.academy.assistant.ui.AssistantColors
import org.hyperskill.academy.assistant.ui.AssistantToolWindowFactory
import org.hyperskill.academy.assistant.ui.FlowPanel
import org.hyperskill.academy.assistant.ui.MessageText
import org.hyperskill.academy.assistant.ui.StackPanel
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.Point
import javax.swing.JPanel

/**
 * The pop-up with a message of the assistant under a line of the code. It stays while the learner types and goes away with
 * the close button, the next check or the next message at a line.
 */
internal class HintPopup private constructor(private val balloon: Balloon) {
  fun close() = balloon.hide()

  companion object {
    private const val WIDTH = 340
    private const val POINTER_SHIFT = 12
    private const val CORNER_TO_POINTER = 30

    fun show(project: Project, editor: Editor, highlighter: RangeHighlighter, message: ChatMessage): HintPopup {
      lateinit var balloon: Balloon
      val content = createContent(project, message) { balloon.hide() }
      balloon = JBPopupFactory.getInstance().createBalloonBuilder(content)
        .setFillColor(AssistantColors.hintPopup)
        .setBorderColor(AssistantColors.hintBorder)
        .setBorderInsets(JBUI.insets(10, 12))
        .setShadow(true)
        // The pointer is near the left corner: the pop-up lies over the code and not over the window to the left of it
        .setPointerShiftedToStart(true)
        .setCornerToPointerDistance(JBUI.scale(CORNER_TO_POINTER))
        .setAnimationCycle(0)
        .setHideOnClickOutside(false)
        .setHideOnKeyOutside(false)
        .setHideOnAction(false)
        .setHideOnFrameResize(false)
        .setHideOnLinkClick(false)
        .setBlockClicksThroughBalloon(true)
        .setRequestFocus(false)
        .setDisposable(LineHints.getInstance(project))
        .createBalloon()
      // Outside of the visible part of the code the pop-up would hang over other windows
      editor.scrollingModel.addVisibleAreaListener(VisibleAreaListener {
        if (!highlighter.isValid || !editor.scrollingModel.visibleArea.contains(anchor(editor, highlighter))) balloon.hide()
      }, balloon)
      balloon.show(object : PositionTracker<Balloon>(editor.contentComponent) {
        override fun recalculateLocation(balloon: Balloon): RelativePoint =
          RelativePoint(editor.contentComponent, anchor(editor, highlighter))
      }, Balloon.Position.below)
      return HintPopup(balloon)
    }

    /** Under the first character of the line. */
    private fun anchor(editor: Editor, highlighter: RangeHighlighter): Point {
      val document = editor.document
      val line = document.getLineNumber(highlighter.startOffset.coerceIn(0, document.textLength))
      val start = document.getLineStartOffset(line)
      val text = document.charsSequence.subSequence(start, document.getLineEndOffset(line))
      val indent = text.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
      val point = editor.visualPositionToXY(editor.offsetToVisualPosition(start + indent))
      return Point(point.x + JBUI.scale(POINTER_SHIFT), point.y + editor.lineHeight - 1)
    }

    fun createContent(project: Project, message: ChatMessage, close: () -> Unit): JPanel {
      val level = message.hint?.level
      val title = if (level != null) {
        EduAssistantBundle.message("hint.number", level, HintLadder.LAST_LEVEL)
      }
      else {
        EduAssistantBundle.message("assistant.name")
      }
      val header = JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
        isOpaque = false
        add(JBLabel(AssistantIcons.Mascot), BorderLayout.WEST)
        add(JBLabel(title).withFont(JBFont.label().asBold()), BorderLayout.CENTER)
        val closeButton = InplaceButton(EduAssistantBundle.message("hint.close"), AllIcons.Actions.Close) { close() }
        add(closeButton, BorderLayout.EAST)
      }
      val text = MessageText().apply { showMarkdown(message.text) }
      val links = FlowPanel(horizontalGap = 16).apply {
        add(ActionLink(EduAssistantBundle.message("hint.open.in.chat")) { AssistantToolWindowFactory.openChat(project, message) })
        // The next step may already be in the chat, then the link is of no use
        val service = AssistantService.getInstance(project)
        val session = service.session
        if (level != null && session != null && level == session.hintLevel && !session.isSolved) {
          val next = session.hintReply()
          add(ActionLink(next.text) { service.pick(next) })
        }
      }
      val stack = StackPanel(gap = 8).apply {
        isOpaque = false
        add(header)
        add(text)
        add(links)
      }
      val width = JBUI.scale(WIDTH)
      stack.preferredSize = Dimension(width, stack.heightForWidth(width))
      return stack
    }
  }
}
