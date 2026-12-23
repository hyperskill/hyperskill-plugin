package org.hyperskill.academy.assistant.ui

import com.intellij.openapi.util.registry.Registry
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.ui.UiInterceptors
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBRadioButton
import com.intellij.util.ui.UIUtil
import org.hyperskill.academy.assistant.AgentChoice
import org.hyperskill.academy.assistant.AgentSettings
import org.hyperskill.academy.assistant.AssistantTestCase
import org.hyperskill.academy.assistant.agent.AgentType
import org.hyperskill.academy.assistant.backend.BackendState
import org.junit.Test
import javax.swing.JComponent
import javax.swing.JEditorPane

/**
 * The window of the assistant says who answers. When there is a choice, the person makes it before the first reply.
 */
class ChooseAgentTest : AssistantTestCase() {
  private val settings: AgentSettings get() = AgentSettings.getInstance()
  private var dialogs = 0

  @Test
  fun `test the person is asked before the first reply`() {
    installTwo()
    onDialog { dialog, buttons ->
      assertEquals(listOf("Claude Code", "Codex"), buttons.map { it.text })
      // The first one can't answer now
      assertEquals("Codex", buttons.single { it.isSelected }.text)
      dialog.performOKAction()
    }
    val panel = openPanel { it is BackendState.NotChosen }
    assertEquals("A modal dialog would hold the import of the project", 0, dialogs)
    assertEquals(listOf("Choose an agent", "Prepared replies"), links(panel))
    Pictures.paint(panel, "10-several-agents", width = 340, height = 620)

    askQuestion()
    assertEquals(1, dialogs)
    assertEquals(AgentChoice.Chosen(AgentType.CODEX), settings.choice)
    assertTrue(lastMessage.text, lastMessage.text.contains(FAKE_REPLY))
    assertEquals(listOf("Codex"), links(panel))

    askQuestion()
    assertEquals(1, dialogs)
  }

  @Test
  fun `test the choice is offered when the project opens`() {
    installTwo()
    onDialog { dialog, _ ->
      assertFalse("A modal dialog would hold the import of the project", dialog.isModal)
      dialog.performOKAction()
    }
    val panel = openPanel { it is BackendState.NotChosen }
    service.offerAgentChoice()
    waitForState { it is BackendState.Live }
    assertEquals(1, dialogs)
    assertEquals(AgentChoice.Chosen(AgentType.CODEX), settings.choice)
    assertEquals(listOf("Codex"), links(panel))

    askQuestion()
    assertEquals(1, dialogs)
    assertTrue(lastMessage.text, lastMessage.text.contains(FAKE_REPLY))
  }

  @Test
  fun `test the choice put off when the project opens isn't asked for again`() {
    installTwo()
    onDialog { dialog, _ -> dialog.doCancelAction() }
    val panel = openPanel { it is BackendState.NotChosen }
    service.offerAgentChoice()
    PlatformTestUtil.waitWithEventsDispatching({ "No dialog" }, { dialogs == 1 }, 10)
    askQuestion()
    assertEquals(1, dialogs)
    assertEquals(AgentChoice.Undecided, settings.choice)
    assertEquals(listOf("Choose an agent", "Prepared replies"), links(panel))
  }

  @Test
  fun `test choosing another one in the dialog`() {
    installTwo()
    onDialog { dialog, buttons ->
      buttons.first { it.text == "Claude Code" }.isSelected = true
      dialog.performOKAction()
    }
    val panel = openPanel { it is BackendState.NotChosen }
    askQuestion()
    assertEquals(AgentChoice.Chosen(AgentType.CLAUDE), settings.choice)
    assertFalse(lastMessage.text, lastMessage.text.contains(FAKE_REPLY))
    assertEquals(listOf("Check again", "Settings", "Prepared replies"), links(panel))
    assertTrue(texts(panel), texts(panel).contains("Claude Code is not signed in"))
    assertTrue(texts(panel), texts(panel).contains("claude auth login"))
  }

  @Test
  fun `test the person isn't asked twice`() {
    installTwo()
    onDialog { dialog, _ -> dialog.doCancelAction() }
    val panel = openPanel { it is BackendState.NotChosen }
    askQuestion()
    askQuestion()
    assertEquals(1, dialogs)
    assertFalse(lastMessage.text, lastMessage.text.contains(FAKE_REPLY))
    assertEquals(AgentChoice.Undecided, settings.choice)
    assertEquals(listOf("Choose an agent", "Prepared replies"), links(panel))
  }

  @Test
  fun `test the question can be answered before it is asked`() {
    installTwo()
    onDialog { dialog, _ -> dialog.performOKAction() }
    val panel = openPanel { it is BackendState.NotChosen }
    UIUtil.findComponentsOfType(panel, ActionLink::class.java).first { it.text == "Choose an agent" }.doClick()
    waitForState { it is BackendState.Live }
    assertEquals(listOf("Codex"), links(panel))
    Pictures.paint(panel, "11-agent-is-chosen", width = 340, height = 620)
    Pictures.paint(panel, "12-agent-is-chosen-narrow", width = 260, height = 620)

    askQuestion()
    assertEquals(1, dialogs)
    assertTrue(lastMessage.text, lastMessage.text.contains(FAKE_REPLY))
  }

  @Test
  fun `test the notice isn't cut off`() {
    installTwo()
    val panel = openPanel { it is BackendState.NotChosen }
    for (width in listOf(340, 260, 500)) {
      panel.setSize(width, 620)
      Pictures.layOutOnce(panel)
      val link = UIUtil.findComponentsOfType(panel, ActionLink::class.java).first { it.text == "Choose an agent" }
      assertTrue("$width: ${link.bounds}", link.height > 0)
      assertEquals("$width: the link isn't visible as a whole", link.height, link.visibleRect.height)
    }
  }

  @Test
  fun `test the only agent gets nothing until the person lets it`() {
    useAgents().install(AgentType.CLAUDE)
    onDialog { dialog, buttons ->
      assertEquals(emptyList<JBRadioButton>(), buttons)
      assertTrue(texts(dialog.panel), texts(dialog.panel).contains("Claude Code is on this machine. May it answer in the assistant?"))
      assertTrue(texts(dialog.panel), texts(dialog.panel).contains("The agent gets the task, your code in it and the result of the check"))
      Pictures.paint(dialog.panel, "14-let-the-only-agent")
      dialog.doCancelAction()
    }
    val panel = openPanel { it is BackendState.NotChosen }
    assertEquals(listOf("Use Claude Code", "Prepared replies"), links(panel))
    Pictures.paint(panel, "15-only-agent", width = 340, height = 620)
    service.offerAgentChoice()
    PlatformTestUtil.waitWithEventsDispatching({ "No dialog" }, { dialogs == 1 }, 10)

    finishCheck(wrongAnswer)
    assertFalse(lastMessage.text, lastMessage.text.contains(FAKE_REPLY))
    askQuestion()
    assertFalse(lastMessage.text, lastMessage.text.contains(FAKE_REPLY))
    assertEquals(1, dialogs)
  }

  @Test
  fun `test the only agent answers after the person lets it`() {
    useAgents().install(AgentType.CLAUDE)
    onDialog { dialog, _ -> dialog.performOKAction() }
    val panel = openPanel { it is BackendState.NotChosen }
    service.offerAgentChoice()
    waitForState { it == BackendState.Live(AgentType.CLAUDE) }
    assertEquals(AgentChoice.Chosen(AgentType.CLAUDE), settings.choice)
    askQuestion()
    assertTrue(lastMessage.text, lastMessage.text.contains(FAKE_REPLY))
    assertEquals(listOf("Claude Code"), links(panel))
    assertEquals(1, dialogs)
  }

  @Test
  fun `test after a refusal only a new agent is a reason to ask again`() {
    val agents = useAgents()
    agents.install(AgentType.CLAUDE)
    onDialog { dialog, _ -> dialog.doCancelAction() }
    openPanel { it is BackendState.NotChosen }
    askQuestion()
    assertEquals(1, dialogs)

    // The next start of the IDE
    backends.forgetTheQuestion()
    askQuestion()
    assertEquals(1, dialogs)

    agents.install(AgentType.CODEX)
    askQuestion()
    assertEquals(2, dialogs)
  }

  @Test
  fun `test no question when there is nothing to choose`() {
    onDialog { _, _ -> fail("There is nothing to choose") }
    val agents = useAgents()
    var panel = openPanel { it == BackendState.NoAgent }
    askQuestion()
    assertEquals(listOf("Check again", "Settings", "Prepared replies"), links(panel))
    assertTrue(texts(panel), texts(panel).contains("There is no AI agent on this machine"))
    Pictures.paint(panel, "13-no-agent", width = 340, height = 620)

    agents.install(AgentType.CLAUDE)
    settings.choice = AgentChoice.Chosen(AgentType.CLAUDE)
    UIUtil.findComponentsOfType(panel, ActionLink::class.java).first { it.text == "Check again" }.doClick()
    waitForState { it is BackendState.Live }
    askQuestion()
    assertEquals(listOf("Claude Code"), links(panel))

    agents.install(AgentType.CODEX)
    Registry.get("hyperskill.assistant.backend").setValue("[auto|antigravity|claude|codex*|copilot|prepared]", testRootDisposable)
    panel = openPanel { it == BackendState.Live(AgentType.CODEX) }
    askQuestion()
    assertEquals(listOf("Codex"), links(panel))

    Registry.get("hyperskill.assistant.backend").setValue("[auto*|antigravity|claude|codex|copilot|prepared]", testRootDisposable)
    settings.choice = AgentChoice.Prepared
    panel = openPanel { it == BackendState.PreparedByChoice }
    askQuestion()
    assertEquals(listOf("Prepared replies"), links(panel))
    assertEquals(0, dialogs)
  }

  /** Doesn't check anything: the picture is for a look at the dialog without starting the IDE. */
  @Test
  fun `test picture of the dialog`() {
    val agents = useAgents()
    agents.install(AgentType.CLAUDE)
    agents.install(AgentType.CODEX, "signed-out")
    agents.install(AgentType.COPILOT)
    onDialog { dialog, _ ->
      Pictures.paint(dialog.panel, "9-choose-agent")
      dialog.doCancelAction()
    }
    askQuestion()
    assertEquals(1, dialogs)
  }

  /** One of them can't answer until the person signs in. */
  private fun installTwo() {
    val agents = useAgents()
    agents.install(AgentType.CLAUDE, "signed-out")
    agents.install(AgentType.CODEX)
  }

  private fun onDialog(action: (ChooseAgentDialog, List<JBRadioButton>) -> Unit) {
    val interceptor = object : UiInterceptors.UiInterceptor<ChooseAgentDialog>(ChooseAgentDialog::class.java) {
      override fun doIntercept(component: ChooseAgentDialog) {
        dialogs++
        // An interceptor works once, and a second dialog has to be counted too
        onDialog(action)
        action(component, UIUtil.findComponentsOfType(component.panel, JBRadioButton::class.java))
      }
    }
    UiInterceptors.registerPossible(testRootDisposable, interceptor)
  }

  private fun askQuestion() {
    service.say("a question")
    waitForReply()
    letTheWindowKnow()
  }

  private fun openPanel(isExpected: (BackendState?) -> Boolean): AssistantPanel {
    backends.forget()
    val panel = AssistantPanel(project, testRootDisposable)
    waitForState(isExpected)
    return panel
  }

  private fun waitForState(isExpected: (BackendState?) -> Boolean) {
    PlatformTestUtil.waitWithEventsDispatching({ "Another state is expected, not ${backends.state}" }, { isExpected(backends.state) }, 10)
    letTheWindowKnow()
  }

  /** It hears about the state a little later. */
  private fun letTheWindowKnow() {
    PlatformTestUtil.waitForAllBackgroundActivityToCalmDown()
    PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
  }

  private fun links(panel: AssistantPanel): List<String> =
    UIUtil.findComponentsOfType(panel, ActionLink::class.java).filter { it.isVisible }.map { it.text }

  private fun texts(panel: JComponent): String = UIUtil.findComponentsOfType(panel, JEditorPane::class.java).joinToString("\n") {
    it.document.getText(0, it.document.length).trim()
  }

  companion object {
    /** A part of what [org.hyperskill.academy.assistant.agent.FakeAgent] replies. */
    private const val FAKE_REPLY = "π ≈ 3.14"
  }
}
