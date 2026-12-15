package org.hyperskill.academy.assistant.ui

import com.intellij.ui.AnimatedIcon
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.GraphicsUtil
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import org.hyperskill.academy.assistant.AssistantIcons
import org.hyperskill.academy.assistant.messages.EduAssistantBundle
import org.hyperskill.academy.assistant.model.Author
import org.hyperskill.academy.assistant.model.ChatMessage
import org.hyperskill.academy.assistant.model.HintLadder
import org.hyperskill.academy.assistant.model.QuickReply
import java.awt.Color
import java.awt.Container
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.LayoutManager
import javax.swing.JPanel
import javax.swing.SwingConstants

/** What the learner can do from a message. */
internal interface MessageActions {
  fun pick(reply: QuickReply)
  fun stop()
  fun showInEditor(message: ChatMessage)
}

/**
 * One message: the assistant's one is on the left with the face of the assistant, the learner's one is on the right.
 */
internal class MessageView(val message: ChatMessage, private val actions: MessageActions) : JPanel(), WidthAware {
  private val text = MessageText()
  private val bubble = Bubble()
  private val face = JBLabel(AssistantIcons.Mascot).apply { verticalAlignment = SwingConstants.TOP }

  init {
    isOpaque = false
    layout = object : LayoutManager {
      override fun addLayoutComponent(name: String?, component: java.awt.Component?) {}
      override fun removeLayoutComponent(component: java.awt.Component?) {}
      override fun minimumLayoutSize(parent: Container): Dimension = Dimension(0, 0)
      override fun preferredLayoutSize(parent: Container): Dimension = Dimension(parent.width, heightForWidth(parent.width))
      override fun layoutContainer(parent: Container) {
        val bubbleWidth = bubbleWidth(width)
        val height = bubble.heightForWidth(bubbleWidth)
        when (message.author) {
          Author.ASSISTANT -> {
            face.setBounds(0, faceTop, faceWidth, face.preferredSize.height)
            bubble.setBounds(faceWidth + faceGap, 0, bubbleWidth, height)
          }
          Author.LEARNER -> bubble.setBounds(width - bubbleWidth, 0, bubbleWidth, height)
          Author.PLUGIN -> bubble.setBounds(0, 0, bubbleWidth, height)
        }
      }
    }
    when (message.author) {
      Author.ASSISTANT -> {
        bubble.setColors(AssistantColors.bubble, AssistantColors.bubbleBorder)
        add(face)
      }
      Author.LEARNER -> bubble.setColors(AssistantColors.learnerBubble, AssistantColors.learnerBubble)
      Author.PLUGIN -> bubble.setColors(AssistantColors.notice, AssistantColors.noticeBorder)
    }
    add(bubble)
  }

  /**
   * @param isLast the ready answers belong to the last message only: the question of an older one is not asked anymore
   */
  fun update(isLast: Boolean) {
    bubble.removeAll()
    if (message.author == Author.ASSISTANT) {
      text.showMarkdown(message.text)
      face.icon = when {
        !message.isComplete -> AssistantIcons.MascotThinking
        isLast && QuickReply.SKIP_QUESTION in message.replies -> AssistantIcons.MascotHappy
        else -> AssistantIcons.Mascot
      }
    }
    else {
      text.showPlain(message.text)
    }
    if (message.text.isNotEmpty()) bubble.add(text)
    if (!message.isComplete) bubble.add(createProgress())
    createFooter()?.let { bubble.add(it) }
    if (isLast && message.replies.isNotEmpty()) {
      bubble.add(FlowPanel().apply {
        for (reply in message.replies) add(ChipButton(reply.text) { actions.pick(reply) })
      })
    }
    revalidate()
    repaint()
  }

  private fun createProgress(): JPanel = FlowPanel(horizontalGap = 8).apply {
    val thinking = JBLabel(EduAssistantBundle.message("chat.thinking"), AnimatedIcon.Default.INSTANCE, SwingConstants.LEADING)
    thinking.font = JBFont.medium()
    thinking.foreground = UIUtil.getContextHelpForeground()
    add(thinking)
    add(ActionLink(EduAssistantBundle.message("chat.stop")) { actions.stop() }.apply { font = JBFont.medium() })
  }

  private fun createFooter(): JPanel? {
    val hint = message.hint ?: return null
    return FlowPanel(horizontalGap = 12).apply {
      if (hint.level != null) {
        add(JBLabel(EduAssistantBundle.message("hint.number", hint.level, HintLadder.LAST_LEVEL)).withFont(JBFont.medium()).apply {
          foreground = UIUtil.getContextHelpForeground()
        })
      }
      if (hint.location != null) {
        val link = ActionLink(EduAssistantBundle.message("chat.shown.on.line", hint.location.line)) { actions.showInEditor(message) }
        link.font = JBFont.medium()
        add(link)
      }
    }
  }

  override fun heightForWidth(width: Int): Int {
    val height = bubble.heightForWidth(bubbleWidth(width))
    return if (message.author == Author.ASSISTANT) maxOf(height, faceTop + face.preferredSize.height) else height
  }

  override fun naturalWidth(): Int = leftSpace + bubble.naturalWidth()

  private fun bubbleWidth(width: Int): Int {
    val available = maxOf(0, width - leftSpace)
    val limit = when (message.author) {
      Author.ASSISTANT, Author.PLUGIN -> available
      // A gap on the left shows whose message it is even when the text is long
      Author.LEARNER -> available * 85 / 100
    }
    return minOf(limit, bubble.naturalWidth())
  }

  /** The face is beside the first line of the text. */
  private val faceTop: Int get() = JBUI.scale(6)
  private val faceWidth: Int get() = face.preferredSize.width
  private val faceGap: Int get() = JBUI.scale(8)
  private val leftSpace: Int get() = if (message.author == Author.ASSISTANT) faceWidth + faceGap else 0
}

/**
 * A rounded rectangle with the parts of a message one under another.
 */
internal class Bubble : StackPanel(gap = 8) {
  private var fill: Color? = null
  private var line: Color? = null

  init {
    isOpaque = false
    border = JBUI.Borders.empty(8, 11)
  }

  fun setColors(fill: Color, line: Color) {
    this.fill = fill
    this.line = line
  }

  override fun paintComponent(g: Graphics) {
    val g2 = g.create() as Graphics2D
    try {
      GraphicsUtil.setupAAPainting(g2)
      val arc = JBUI.scale(16)
      g2.color = fill
      g2.fillRoundRect(0, 0, width - 1, height - 1, arc, arc)
      g2.color = line
      g2.drawRoundRect(0, 0, width - 1, height - 1, arc, arc)
    }
    finally {
      g2.dispose()
    }
  }
}
