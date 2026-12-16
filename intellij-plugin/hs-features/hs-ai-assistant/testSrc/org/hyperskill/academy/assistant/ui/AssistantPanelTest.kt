package org.hyperskill.academy.assistant.ui

import com.intellij.testFramework.PlatformTestUtil
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.UIUtil
import org.hyperskill.academy.assistant.AssistantTestCase
import org.hyperskill.academy.assistant.editor.HintPopup
import org.hyperskill.academy.assistant.model.ChatMessage
import org.hyperskill.academy.assistant.model.QuickReply
import org.hyperskill.academy.learning.courseFormat.CheckResult
import org.junit.Test
import java.awt.Component
import java.awt.Container
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

class AssistantPanelTest : AssistantTestCase() {
  private val panel: AssistantPanel by lazy { AssistantPanel(project, testRootDisposable) }

  @Test
  fun `test the window says what the assistant is for until the first message`() {
    layOut(340, 620)
    assertTrue(texts(), texts().contains("I don't write the solution"))
    finishCheck(exception)
    assertFalse(texts(), texts().contains("I don't write the solution"))
  }

  @Test
  fun `test buttons of a failed check lead through the ladder`() {
    panel
    finishCheck(exception)
    assertEquals(listOf("Give me a hint", "Explain the error", "I don't understand the task"), chips())

    click("Give me a hint")
    waitForReply()
    assertEquals(1, session.hintLevel)
    assertEquals(listOf("Next hint", "Explain the error"), chips())
  }

  @Test
  fun `test sending a typed message`() {
    panel.input.text = "what is an empty list?"
    assertTrue(panel.sendButton.isEnabled)
    panel.sendButton.doClick()

    assertEquals("", panel.input.text)
    assertFalse(panel.sendButton.isEnabled)
    waitForReply()
    assertEquals("what is an empty list?", session.messages.first().text)
  }

  @Test
  fun `test messages are laid out without overlapping`() {
    panel
    finishCheck(exception)
    click("Give me a hint")
    waitForReply()
    service.say("a long question " + "with many words ".repeat(20))
    waitForReply()

    for (width in listOf(260, 340, 700)) {
      layOut(width, 900)
      val views = UIUtil.findComponentsOfType(panel, MessageView::class.java)
      assertEquals(session.messages.size, views.size)
      views.zipWithNext { upper, lower -> assertTrue("$width: ${upper.bounds} ${lower.bounds}", upper.y + upper.height <= lower.y) }
      for (view in views) {
        assertTrue("$width: ${view.bounds}", view.x >= 0 && view.x + view.width <= panel.width)
        for (child in view.components) {
          val isInside = child.x >= 0 && child.x + child.width <= view.width && child.y + child.height <= view.height
          assertTrue("$width: ${child.bounds} in ${view.bounds}", isInside)
        }
      }
    }
  }

  @Test
  fun `test the end of the conversation stays in sight until the learner scrolls up`() {
    panel
    finishCheck(exception)
    repeat(3) {
      service.say("a long question " + "with many words ".repeat(20))
      waitForReply()
    }
    layOut(340, 500)
    PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
    val bar = UIUtil.findComponentsOfType(panel, JBScrollPane::class.java).first { it.viewport.view is ConversationView }.verticalScrollBar
    val height = bar.maximum
    assertEquals(height, bar.value + bar.visibleAmount)

    layOut(260, 500)
    assertTrue("$height ${bar.maximum}", bar.maximum > height)
    assertEquals(bar.maximum, bar.value + bar.visibleAmount)

    bar.value = 0
    layOut(300, 500)
    assertEquals(0, bar.value)
  }

  @Test
  fun `test a reply that doesn't fit is shown from its beginning`() {
    panel
    finishCheck(exception)
    service.say("what is an empty list?")
    waitForReply()
    layOut(340, 420)
    PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
    val bar = UIUtil.findComponentsOfType(panel, JBScrollPane::class.java).first { it.viewport.view is ConversationView }.verticalScrollBar
    fun topOfNewest() = UIUtil.findComponentsOfType(panel, MessageView::class.java).last().y

    val reply = session.add(ChatMessage.expectedFromAssistant())
    panel.conversationChanged()
    for (words in listOf(5, 100, 200)) {
      reply.showPart("a long reply " + "with many words ".repeat(words))
      panel.messageChanged(reply)
      layOut(340, 420)
      PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
      if (words > 5) assertEquals(topOfNewest() - 12, bar.value)
    }

    // The learner reads on, and what comes after that doesn't take them away
    bar.value += 200
    val value = bar.value
    reply.complete(reply.text + "and more words ".repeat(50), replies = listOf(QuickReply.NEXT_HINT))
    panel.conversationChanged()
    layOut(340, 420)
    PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
    assertEquals(value, bar.value)
  }

  /** Doesn't check anything: the pictures are for a look at the window without starting the IDE. */
  @Test
  fun `test pictures`() {
    panel
    paint("1-welcome")
    finishCheck(exception)
    paint("2-failed")
    click("Give me a hint")
    waitForReply()
    service.say("just write the fix for me")
    waitForReply()
    paint("3-hint")
    session.add(ChatMessage.fromAssistant(MessageTextTest.LONG_LINE_OF_CODE))
    paint("4-example")
    session.add(ChatMessage.fromLearner("one more question with `code`"))
    val expected = session.add(ChatMessage.expectedFromAssistant())
    paint("5-thinking")
    session.remove(expected)
    finishCheck(CheckResult.SOLVED)
    paint("6-solved")
  }

  @Test
  fun `test picture of the pop-up`() {
    finishCheck(exception)
    service.pick(QuickReply.HINT)
    val popup = HintPopup.createContent(project, waitForReply()) {}
    popup.size = popup.preferredSize
    repeat(3) { layOutTree(popup) }
    assertEquals(listOf("Open in chat", "Next hint"), UIUtil.findComponentsOfType(popup, ActionLink::class.java).map { it.text })
    for (child in popup.components) {
      assertTrue("${child.bounds} in ${popup.size}", child.x + child.width <= popup.width && child.y + child.height <= popup.height)
    }
    popup.isOpaque = true
    popup.background = AssistantColors.hintPopup
    save(popup, "7-popup")
  }

  private fun texts(): String = UIUtil.findComponentsOfType(panel, MessageText::class.java).joinToString("\n") {
    it.document.getText(0, it.document.length)
  }

  private fun chips(): List<String> = UIUtil.findComponentsOfType(panel, ChipButton::class.java).map { it.text }

  private fun click(text: String) {
    UIUtil.findComponentsOfType(panel, ChipButton::class.java).first { it.text == text }.doClick()
    PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
  }

  private fun layOut(width: Int, height: Int) {
    panel.setSize(width, height)
    // Without a window nothing is laid out by itself. The second pass is for the heights that depend on the widths
    repeat(3) { layOutTree(panel) }
  }

  private fun layOutTree(component: Component) {
    component.doLayout()
    (component as? Container)?.components?.forEach(::layOutTree)
  }

  private fun paint(name: String) {
    panel.conversationChanged()
    layOut(340, 620)
    // The conversation scrolls to its end later
    PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
    layOut(340, 620)
    save(panel, name)
  }

  private fun save(component: Component, name: String) {
    val image = BufferedImage(component.width, component.height, BufferedImage.TYPE_INT_RGB)
    val graphics = image.createGraphics()
    graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
    component.paint(graphics)
    graphics.dispose()
    val file = File("build/pictures/$name.png")
    file.parentFile.mkdirs()
    ImageIO.write(image, "png", file)
  }

  @Test
  fun `test skipping the question`() {
    panel
    finishCheck(CheckResult.SOLVED)
    assertEquals(listOf(QuickReply.SKIP_QUESTION.text, QuickReply.NEXT_STAGE.text), chips())
    click(QuickReply.SKIP_QUESTION.text)
    assertEquals(listOf(QuickReply.NEXT_STAGE.text), chips())
  }
}
