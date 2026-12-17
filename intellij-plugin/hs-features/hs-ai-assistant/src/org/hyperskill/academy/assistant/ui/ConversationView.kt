package org.hyperskill.academy.assistant.ui

import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import org.hyperskill.academy.assistant.AssistantIcons
import org.hyperskill.academy.assistant.messages.EduAssistantBundle
import org.hyperskill.academy.assistant.model.ChatMessage
import org.hyperskill.academy.assistant.model.TaskKind
import java.awt.Dimension
import java.awt.Rectangle
import javax.swing.JViewport
import javax.swing.Scrollable
import javax.swing.SwingConstants

/**
 * All messages about the current task, the newest one at the bottom.
 */
internal class ConversationView(private val actions: MessageActions) : StackPanel(gap = 12), Scrollable {
  private val views = mutableListOf<MessageView>()
  private val welcome = Welcome()

  init {
    isOpaque = false
    border = JBUI.Borders.empty(12, 12, 16, 12)
    add(welcome)
  }

  /** @param kind what the learner does on this step: it decides what the greeting says */
  fun showMessages(messages: List<ChatMessage>, kind: TaskKind) {
    welcome.update(kind)
    if (views.map { it.message } != messages) {
      val known = views.associateBy { it.message }
      views.clear()
      messages.mapTo(views) { known[it] ?: MessageView(it, actions) }
      removeAll()
      if (views.isEmpty()) add(welcome) else views.forEach { add(it) }
    }
    views.forEachIndexed { index, view -> view.update(isLast = index == views.lastIndex) }
    revalidate()
    repaint()
  }

  fun update(message: ChatMessage) {
    views.lastOrNull { it.message === message }?.update(isLast = message === views.last().message)
  }

  fun boundsOf(message: ChatMessage): Rectangle? = views.find { it.message === message }?.bounds

  /** Where the newest message begins. The panel asks for it while it is laid out itself, when the messages are not in place yet. */
  fun topOfNewestMessage(): Int? {
    doLayout()
    return views.lastOrNull()?.y
  }

  override fun getPreferredSize(): Dimension {
    // The view of a scroll pane is asked for its height before it gets its new width
    val width = (parent as? JViewport)?.width?.takeIf { it > 0 } ?: width
    return if (width > 0) Dimension(width, heightForWidth(width)) else super.getPreferredSize()
  }

  override fun getPreferredScrollableViewportSize(): Dimension = preferredSize
  override fun getScrollableUnitIncrement(visible: Rectangle, orientation: Int, direction: Int): Int = JBUI.scale(16)
  override fun getScrollableBlockIncrement(visible: Rectangle, orientation: Int, direction: Int): Int = visible.height
  override fun getScrollableTracksViewportWidth(): Boolean = true
  override fun getScrollableTracksViewportHeight(): Boolean = false

  /**
   * What is there before the first message: the mascot behind a card with the greeting. It isn't a message, the assistant
   * is quiet until something happens.
   */
  private class Welcome : StackPanel(gap = 0) {
    private val text = MessageText()

    init {
      isOpaque = false
      add(JBLabel(AssistantIcons.MascotGreeting, SwingConstants.LEADING).apply { border = JBUI.Borders.emptyLeft(12) })
      add(Bubble().apply {
        setColors(AssistantColors.bubble, AssistantColors.bubbleBorder)
        add(text)
      })
    }

    fun update(kind: TaskKind) {
      text.showMarkdown(
        when (kind) {
          TaskKind.THEORY -> EduAssistantBundle.message("chat.welcome.theory")
          TaskKind.QUESTION -> EduAssistantBundle.message("chat.welcome.question")
          TaskKind.CODE -> EduAssistantBundle.message("chat.welcome")
        }
      )
    }
  }
}
