package org.hyperskill.academy.assistant.ui

import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.IconLoader
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.JBColor
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.util.IconUtil
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import org.hyperskill.academy.assistant.AssistantIcons
import org.hyperskill.academy.assistant.AssistantListener
import org.hyperskill.academy.assistant.AssistantService
import org.hyperskill.academy.assistant.backend.AssistantBackends
import org.hyperskill.academy.assistant.backend.BackendState
import org.hyperskill.academy.assistant.context.TaskContext
import org.hyperskill.academy.assistant.editor.LineHints
import org.hyperskill.academy.assistant.messages.EduAssistantBundle
import org.hyperskill.academy.assistant.model.ChatMessage
import org.hyperskill.academy.assistant.model.QuickReply
import org.jetbrains.annotations.VisibleForTesting
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.Rectangle
import java.awt.event.ActionEvent
import java.awt.event.AdjustmentEvent
import java.awt.event.AdjustmentListener
import java.awt.event.KeyEvent
import javax.swing.AbstractAction
import javax.swing.JButton
import javax.swing.JPanel
import javax.swing.JScrollBar
import javax.swing.KeyStroke
import javax.swing.ScrollPaneConstants
import javax.swing.SwingUtilities
import javax.swing.event.DocumentEvent

/**
 * The window of the assistant: the place in the program on top, the conversation, what the learner can ask for, and a field
 * to ask in their own words.
 */
internal class AssistantPanel(
  private val project: Project,
  parentDisposable: Disposable
) : JPanel(BorderLayout()), AssistantListener, MessageActions {
  private val service = AssistantService.getInstance(project)
  private val place = JBLabel().withFont(JBFont.label().asBold())
  private val title = JBLabel().withFont(JBFont.medium())
  private val mark = JBLabel(EduAssistantBundle.message("mark.solved.with.help")).withFont(JBFont.medium())
  private val notice = JPanel(BorderLayout(0, JBUI.scale(4)))
  private val conversation = ConversationView(this)
  private val scrollPane =
    JBScrollPane(conversation, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER)
  private val suggestions = FlowPanel()
  private val south = StackPanel(gap = 8)
  private val footnote = JBLabel().withFont(JBFont.small())

  val input = JBTextArea(1, 20)

  @VisibleForTesting
  val sendButton = JButton(AssistantIcons.Send)

  init {
    isOpaque = true
    title.foreground = UIUtil.getContextHelpForeground()
    mark.foreground = UIUtil.getContextHelpForeground()
    footnote.foreground = UIUtil.getContextHelpForeground()
    footnote.icon = com.intellij.icons.AllIcons.Diff.Lock
    add(createNorth(), BorderLayout.NORTH)
    scrollPane.border = JBUI.Borders.empty()
    scrollPane.isOpaque = false
    scrollPane.viewport.isOpaque = false
    scrollPane.verticalScrollBar.addAdjustmentListener(EndKeeper())
    add(scrollPane, BorderLayout.CENTER)
    add(createSouth(), BorderLayout.SOUTH)

    service.addListener(this, parentDisposable)
    conversationChanged()
    checkBackend()
  }

  override fun getBackground(): java.awt.Color = JBUI.CurrentTheme.ToolWindow.background()

  private fun createNorth(): JPanel {
    val names = StackPanel(gap = 1).apply {
      isOpaque = false
      add(place)
      add(title)
      add(mark)
    }
    val header = JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
      isOpaque = false
      border = JBUI.Borders.empty(8, 12)
      add(JBLabel(IconUtil.scale(AssistantIcons.Mascot, this, 1.25f)), BorderLayout.WEST)
      add(names, BorderLayout.CENTER)
    }
    notice.isVisible = false
    notice.background = AssistantColors.notice
    notice.border = JBUI.Borders.compound(JBUI.Borders.customLine(AssistantColors.noticeBorder, 1, 0, 1, 0), JBUI.Borders.empty(8, 12))
    return JPanel(BorderLayout()).apply {
      isOpaque = false
      border = JBUI.Borders.customLineBottom(JBColor.border())
      add(header, BorderLayout.NORTH)
      add(notice, BorderLayout.SOUTH)
    }
  }

  private fun createSouth(): JPanel {
    input.lineWrap = true
    input.wrapStyleWord = true
    input.font = JBFont.label()
    input.emptyText.text = EduAssistantBundle.message("chat.input.placeholder")
    input.accessibleContext.accessibleName = EduAssistantBundle.message("chat.input.placeholder")
    input.isOpaque = false
    input.border = JBUI.Borders.empty(6, 8)
    input.getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), SEND)
    input.getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, KeyEvent.SHIFT_DOWN_MASK), "insert-break")
    input.actionMap.put(SEND, object : AbstractAction() {
      override fun actionPerformed(e: ActionEvent?) = send()
    })
    input.document.addDocumentListener(object : DocumentAdapter() {
      override fun textChanged(e: DocumentEvent) {
        sendButton.isEnabled = input.text.isNotBlank()
        south.revalidate()
      }
    })
    sendButton.isEnabled = false
    sendButton.disabledIcon = IconLoader.getDisabledIcon(AssistantIcons.Send)
    sendButton.isBorderPainted = false
    sendButton.isContentAreaFilled = false
    sendButton.toolTipText = EduAssistantBundle.message("chat.send")
    sendButton.accessibleContext.accessibleName = EduAssistantBundle.message("chat.send")
    sendButton.preferredSize = Dimension(JBUI.scale(32), JBUI.scale(28))
    sendButton.addActionListener { send() }

    val inputScroll = JBScrollPane(
      input,
      ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
      ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
    ).apply {
      border = JBUI.Borders.empty()
      isOpaque = false
      viewport.isOpaque = false
    }
    val field = Bubble().apply {
      border = JBUI.Borders.empty(1)
      setColors(JBColor.lazy { UIUtil.getTextFieldBackground() }, JBColor.namedColor("Component.borderColor", JBColor.border()))
      add(object : JPanel(BorderLayout()), WidthAware {
        init {
          isOpaque = false
          add(inputScroll, BorderLayout.CENTER)
          add(JPanel(BorderLayout()).apply {
            isOpaque = false
            add(sendButton, BorderLayout.SOUTH)
          }, BorderLayout.EAST)
        }

        override fun heightForWidth(width: Int): Int {
          input.setSize(maxOf(1, width - sendButton.preferredSize.width), Short.MAX_VALUE.toInt())
          val line = input.getFontMetrics(input.font).height
          return input.preferredSize.height.coerceIn(JBUI.scale(28), line * MAX_INPUT_LINES + JBUI.scale(12))
        }

        override fun naturalWidth(): Int = preferredSize.width
      })
    }
    return south.apply {
      isOpaque = false
      border = JBUI.Borders.compound(JBUI.Borders.customLineTop(JBColor.border()), JBUI.Borders.empty(8, 12))
      add(suggestions)
      add(field)
      add(footnote)
    }
  }

  private fun send() {
    val text = input.text
    if (text.isBlank()) return
    input.text = ""
    service.say(text)
  }

  override fun conversationChanged() {
    val session = service.session
    val taskPlace = session?.let { TaskContext.placeOf(it.task) }
    place.text = taskPlace?.position ?: EduAssistantBundle.message("place.none")
    title.text = taskPlace?.title
    title.toolTipText = title.text
    mark.isVisible = session?.isSolvedWithHelp == true
    input.isEnabled = session != null

    val messages = session?.messages.orEmpty()
    conversation.showMessages(messages)
    val inMessage = messages.lastOrNull()?.replies.orEmpty()
    val offered = session?.suggestions(service.hasNextStage).orEmpty().filter { it !in inMessage }
    suggestions.removeAll()
    for (reply in offered) suggestions.add(ChipButton(reply.text) { pick(reply) })
    suggestions.isVisible = offered.isNotEmpty() && !service.isThinking
    south.revalidate()
    south.repaint()
    showState(AssistantBackends.getInstance().state)
    scrollToEnd()
  }

  override fun messageChanged(message: ChatMessage) = conversation.update(message)

  private fun scrollToEnd() {
    SwingUtilities.invokeLater {
      scrollPane.validate()
      val bar = scrollPane.verticalScrollBar
      bar.value = bar.maximum
    }
  }

  fun scrollTo(message: ChatMessage) {
    SwingUtilities.invokeLater {
      scrollPane.validate()
      val bounds = conversation.boundsOf(message) ?: return@invokeLater
      conversation.scrollRectToVisible(Rectangle(0, bounds.y - JBUI.scale(12), 1, bounds.height + JBUI.scale(24)))
    }
  }

  private fun checkBackend() = service.refreshBackend(::showState)

  /** Says who answers. Prepared replies must not be taken for a live model. */
  private fun showState(state: BackendState?) {
    footnote.text = when (state) {
      null -> EduAssistantBundle.message("chat.footnote")
      BackendState.CLAUDE -> EduAssistantBundle.message("chat.footnote.claude")
      else -> EduAssistantBundle.message("chat.footnote.prepared")
    }
    val reason = when (state) {
      BackendState.CLAUDE_NOT_INSTALLED -> EduAssistantBundle.message("notice.not.installed")
      BackendState.CLAUDE_NOT_SIGNED_IN -> EduAssistantBundle.message("notice.not.signed.in")
      else -> null
    }
    notice.removeAll()
    notice.isVisible = reason != null
    if (reason != null) {
      notice.add(object : StackPanel(gap = 4) {
        init {
          isOpaque = false
          add(MessageText().apply { showMarkdown(reason) })
          add(FlowPanel().apply { add(ActionLink(EduAssistantBundle.message("notice.check.again")) { checkBackend() }) })
        }
      }, BorderLayout.CENTER)
    }
    revalidate()
    repaint()
  }

  override fun pick(reply: QuickReply) = service.pick(reply)

  override fun stop() = service.stop()

  override fun showInEditor(message: ChatMessage) {
    val hints = LineHints.getInstance(project)
    val task = service.session?.task ?: return
    if (hints.isShown(message)) hints.openPopup(message) else hints.show(task, message)
  }

  /**
   * Keeps the end of the conversation in sight when its height changes: the next part of a reply has arrived, the window
   * has got another width. A learner who has scrolled up to read stays where they are.
   */
  private class EndKeeper : AdjustmentListener {
    private var height = 0
    private var visibleHeight = 0
    private var isAtEnd = true

    override fun adjustmentValueChanged(e: AdjustmentEvent) {
      val bar = e.adjustable as? JScrollBar ?: return
      if (bar.maximum == height && bar.visibleAmount == visibleHeight) {
        isAtEnd = bar.value + bar.visibleAmount >= bar.maximum - JBUI.scale(40)
        return
      }
      height = bar.maximum
      visibleHeight = bar.visibleAmount
      if (isAtEnd) bar.value = bar.maximum
    }
  }

  companion object {
    private const val SEND = "hyperskill.assistant.send"
    private const val MAX_INPUT_LINES = 5
  }
}
