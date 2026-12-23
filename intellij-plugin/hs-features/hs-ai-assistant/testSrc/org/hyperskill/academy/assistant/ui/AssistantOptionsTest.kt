package org.hyperskill.academy.assistant.ui

import com.intellij.openapi.options.ex.ConfigurableWrapper
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.util.registry.Registry
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.UIUtil
import org.hyperskill.academy.assistant.AgentChoice
import org.hyperskill.academy.assistant.AgentSettings
import org.hyperskill.academy.assistant.AssistantTestCase
import org.hyperskill.academy.assistant.agent.AgentType
import org.hyperskill.academy.assistant.agent.FakeAgents
import org.hyperskill.academy.assistant.backend.BackendState
import org.hyperskill.academy.learning.settings.OptionsProvider
import org.junit.Test
import javax.swing.JComponent
import javax.swing.JEditorPane

class AssistantOptionsTest : AssistantTestCase() {
  private val settings: AgentSettings get() = AgentSettings.getInstance()
  private lateinit var options: AssistantOptions
  private lateinit var component: JComponent

  private val agentBox: ComboBox<*> get() = UIUtil.findComponentsOfType(component, ComboBox::class.java).single()
  private val pathField: JBTextField
    get() = UIUtil.findComponentOfType(component, TextFieldWithBrowseButton::class.java)!!.textField as JBTextField
  private val modelField: JBTextField get() = UIUtil.findComponentsOfType(component, JBTextField::class.java).single { it !== pathField }
  private val texts: String
    get() = UIUtil.findComponentsOfType(component, JEditorPane::class.java)
      .joinToString("\n") { it.document.getText(0, it.document.length) }

  override fun tearDown() {
    try {
      if (::options.isInitialized) options.disposeUIResources()
    }
    catch (e: Throwable) {
      addSuppressedException(e)
    }
    finally {
      super.tearDown()
    }
  }

  @Test
  fun `test the page is in the settings of the plugin while the assistant is on`() {
    fun pages() = ConfigurableWrapper.createConfigurables(OptionsProvider.EP_NAME).filter { it.isAvailable() }.map { it.displayName }
    assertTrue(pages().toString(), "AI Assistant" in pages())
    Registry.get("hyperskill.assistant.enabled").setValue(false, testRootDisposable)
    assertFalse(pages().toString(), "AI Assistant" in pages())
  }

  @Test
  fun `test the only agent has to be chosen too`() {
    useAgents().install(AgentType.CODEX)
    open()
    assertNull(agentBox.selectedItem)
    assertFalse(options.isModified)
    assertTrue(texts, texts.contains("Codex is on this machine. Choose it here to let it answer."))

    agentBox.selectedItem = AgentChoice.Chosen(AgentType.CODEX)
    assertTrue(texts, texts.contains("Version 0.178.0-alpha.5, signed in."))
    assertTrue(pathField.emptyText.text, pathField.emptyText.text.contains("java"))
    assertEquals("Default model of the agent", modelField.emptyText.text)
    assertTrue(options.isModified)

    modelField.text = "gpt-6"
    apply()
    assertEquals("gpt-6", settings.modelOf(AgentType.CODEX))
    assertEquals(AgentChoice.Chosen(AgentType.CODEX), settings.choice)
    assertEquals(BackendState.Live(AgentType.CODEX), backends.state)
  }

  @Test
  fun `test choosing one of several agents`() {
    val agents = useAgents()
    agents.install(AgentType.CLAUDE)
    agents.install(AgentType.CODEX, "signed-out")
    open()
    assertNull(agentBox.selectedItem)
    assertFalse(options.isModified)
    assertFalse(pathField.isEnabled)
    assertTrue(texts, texts.contains("There are several agents on this machine"))

    agentBox.selectedItem = AgentChoice.Chosen(AgentType.CODEX)
    assertTrue(options.isModified)
    assertTrue(texts, texts.contains("not signed in: run codex login in a terminal"))
    agentBox.selectedItem = AgentChoice.Chosen(AgentType.ANTIGRAVITY)
    assertTrue(texts, texts.contains("Not found on this machine."))
    agentBox.selectedItem = AgentChoice.Chosen(AgentType.CLAUDE)
    assertTrue(texts, texts.contains("Version 2.1.302, signed in."))
    assertEquals("sonnet", modelField.emptyText.text)

    apply()
    assertEquals(AgentChoice.Chosen(AgentType.CLAUDE), settings.choice)
    assertEquals(BackendState.Live(AgentType.CLAUDE), backends.state)
  }

  @Test
  fun `test no agent`() {
    useAgents()
    open()
    assertNull(agentBox.selectedItem)
    assertTrue(texts, texts.contains("There is no agent on this machine."))

    agentBox.selectedItem = AgentChoice.Prepared
    assertTrue(texts, texts.contains("The assistant doesn't see your code"))
    assertFalse(pathField.isEnabled || modelField.isEnabled)
    apply()
    assertEquals(AgentChoice.Prepared, settings.choice)
  }

  @Test
  fun `test a typed path is checked at once`() {
    useAgent(AgentType.CLAUDE)
    open()
    pathField.text = FakeAgents.WRONG_PATH
    assertTrue(texts, texts.contains("Looking for the agents"))
    waitForSearch()
    assertEquals(AgentChoice.Chosen(AgentType.CLAUDE), agentBox.selectedItem)
    assertTrue(texts, texts.contains("Not found on this machine."))
    assertTrue(options.isModified)

    options.reset()
    assertFalse(options.isModified)
    waitForSearch()
    assertEquals(AgentChoice.Chosen(AgentType.CLAUDE), agentBox.selectedItem)
    assertTrue(texts, texts.contains("Version 2.1.302, signed in."))
    assertEquals("", pathField.text)
    assertNull(settings.pathOf(AgentType.CLAUDE))

    pathField.text = FakeAgents.WRONG_PATH
    apply()
    assertEquals(FakeAgents.WRONG_PATH, settings.pathOf(AgentType.CLAUDE))
  }

  @Test
  fun `test what was typed for one agent stays while another one is looked at`() {
    val agents = useAgents()
    agents.install(AgentType.CLAUDE)
    agents.install(AgentType.CODEX)
    settings.choice = AgentChoice.Chosen(AgentType.CLAUDE)
    settings.set(AgentType.CODEX, null, "gpt-6")
    open()
    modelField.text = "opus"
    agentBox.selectedItem = AgentChoice.Chosen(AgentType.CODEX)
    assertEquals("gpt-6", modelField.text)
    agentBox.selectedItem = AgentChoice.Chosen(AgentType.CLAUDE)
    assertEquals("opus", modelField.text)

    apply()
    assertEquals("opus", settings.modelOf(AgentType.CLAUDE))
    assertEquals("gpt-6", settings.modelOf(AgentType.CODEX))
  }

  /** Doesn't check anything: the picture is for a look at the page without starting the IDE. */
  @Test
  fun `test picture`() {
    val agents = useAgents()
    agents.install(AgentType.CLAUDE)
    agents.install(AgentType.CODEX)
    settings.choice = AgentChoice.Chosen(AgentType.CLAUDE)
    open()
    Pictures.paint(component, "8-settings", width = 720)
  }

  private fun open() {
    options = AssistantOptions()
    component = options.createComponent()
    assertFalse(options.isModified)
    waitForSearch()
  }

  private fun apply() {
    backends.forget()
    options.apply()
    assertFalse(options.isModified)
    PlatformTestUtil.waitWithEventsDispatching("The settings aren't used", { backends.state != null }, 10)
  }

  private fun waitForSearch() {
    PlatformTestUtil.waitWithEventsDispatching("The search doesn't end", { !options.isSearching }, 10)
  }
}
