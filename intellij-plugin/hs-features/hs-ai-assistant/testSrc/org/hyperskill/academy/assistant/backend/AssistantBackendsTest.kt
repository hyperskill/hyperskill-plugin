package org.hyperskill.academy.assistant.backend

import com.intellij.openapi.util.registry.Registry
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.util.xmlb.XmlSerializer
import org.hyperskill.academy.assistant.AgentChoice
import org.hyperskill.academy.assistant.AgentSettings
import org.hyperskill.academy.assistant.AssistantTestCase
import org.hyperskill.academy.assistant.agent.AgentProblem
import org.hyperskill.academy.assistant.agent.AgentType
import org.hyperskill.academy.assistant.agent.AgentsInFolders
import org.hyperskill.academy.assistant.agent.FakeAgents
import org.junit.Test
import java.nio.file.Files
import kotlin.io.path.deleteExisting

class AssistantBackendsTest : AssistantTestCase() {
  private val settings: AgentSettings get() = AgentSettings.getInstance()

  @Test
  fun `test no agent`() {
    useAgents()
    assertEquals(BackendState.NoAgent, refreshBackend())
    assertSame(backends.fallback, backends.current)
  }

  @Test
  fun `test the only agent doesn't answer until the person lets it`() {
    useAgents().install(AgentType.CODEX)
    val state = refreshBackend() as BackendState.NotChosen
    assertEquals(listOf(AgentType.CODEX), state.agents.map { it.type })
    assertSame(backends.fallback, backends.current)

    settings.choice = AgentChoice.Chosen(AgentType.CODEX)
    assertEquals(BackendState.Live(AgentType.CODEX), refreshBackend())
    assertNotSame(backends.fallback, backends.current)

    // The agent doesn't go on when the choice is taken back
    settings.choice = AgentChoice.Undecided
    assertTrue(refreshBackend() is BackendState.NotChosen)
    assertSame(backends.fallback, backends.current)
  }

  @Test
  fun `test the only agent can't answer`() {
    val agents = useAgents()
    agents.install(AgentType.CODEX, "signed-out")
    assertEquals(BackendState.Broken(AgentType.CODEX, AgentProblem.NOT_SIGNED_IN), refreshBackend())
    assertSame(backends.fallback, backends.current)

    agents.install(AgentType.CODEX)
    assertTrue(refreshBackend() is BackendState.NotChosen)

    agents.uninstall(AgentType.CODEX)
    agents.install(AgentType.COPILOT, "old")
    backends.forget()
    assertEquals(BackendState.Broken(AgentType.COPILOT, AgentProblem.TOO_OLD), refreshBackend())
  }

  @Test
  fun `test the person chooses among several agents`() {
    val agents = useAgents()
    agents.install(AgentType.CLAUDE)
    agents.install(AgentType.CODEX, "signed-out")
    agents.install(AgentType.COPILOT)

    val state = refreshBackend() as BackendState.NotChosen
    assertEquals(listOf(AgentType.CLAUDE, AgentType.CODEX, AgentType.COPILOT), state.agents.map { it.type })
    assertEquals(listOf(null, AgentProblem.NOT_SIGNED_IN, null), state.agents.map { it.problem })
    assertSame(backends.fallback, backends.current)

    settings.choice = AgentChoice.Chosen(AgentType.COPILOT)
    assertEquals(BackendState.Live(AgentType.COPILOT), refreshBackend())
    settings.choice = AgentChoice.Chosen(AgentType.CODEX)
    assertEquals(BackendState.Broken(AgentType.CODEX, AgentProblem.NOT_SIGNED_IN), refreshBackend())
    settings.choice = AgentChoice.Prepared
    assertEquals(BackendState.PreparedByChoice, refreshBackend())
    assertSame(backends.fallback, backends.current)
  }

  @Test
  fun `test the chosen agent disappears`() {
    val folder = Files.createTempDirectory("agents")
    try {
      val program = FakeAgents.createScript(folder, AgentType.CLAUDE)
      FakeAgents.createScript(folder, AgentType.CODEX)
      backends.withSearch(AgentsInFolders { listOf(folder) }, testRootDisposable)
      settings.choice = AgentChoice.Chosen(AgentType.CLAUDE)
      assertEquals(BackendState.Live(AgentType.CLAUDE), refreshBackend())

      program.deleteExisting()
      // The other one doesn't take its place: the person has not chosen it
      assertEquals(BackendState.Broken(AgentType.CLAUDE, AgentProblem.NOT_FOUND), refreshBackend())
      assertSame(backends.fallback, backends.current)
    }
    finally {
      folder.toFile().deleteRecursively()
    }
  }

  @Test
  fun `test the registry is stronger than the settings`() {
    val agents = useAgents()
    agents.install(AgentType.CLAUDE)
    agents.install(AgentType.CODEX, "signed-out")
    settings.choice = AgentChoice.Chosen(AgentType.CLAUDE)

    val key = Registry.get("hyperskill.assistant.backend")
    key.setValue("[auto|antigravity|claude|codex*|copilot|prepared]", testRootDisposable)
    assertEquals(BackendState.Live(AgentType.CODEX), refreshBackend())
    key.setValue("[auto|antigravity|claude|codex|copilot|prepared*]", testRootDisposable)
    assertEquals(BackendState.PreparedByChoice, refreshBackend())
    key.setValue("[auto*|antigravity|claude|codex|copilot|prepared]", testRootDisposable)
    assertEquals(BackendState.Live(AgentType.CLAUDE), refreshBackend())
  }

  @Test
  fun `test every agent is in the registry`() {
    val value = Registry.get("hyperskill.assistant.backend").asString()
    val options = value.removeSurrounding("[", "]").split("|").map { it.removeSuffix("*") }
    assertEquals(listOf("auto") + AgentType.entries.map { it.id } + "prepared", options)
  }

  @Test
  fun `test the chosen model answers the next question`() {
    useAgent(AgentType.CLAUDE)
    service.say("a question")
    assertTrue(waitForReply().text, lastMessage.text.contains("--model, sonnet, --effort, low]"))

    settings.set(AgentType.CLAUDE, path = null, model = " opus ")
    service.say("one more question")
    assertTrue(waitForReply().text, lastMessage.text.contains("--model, opus, --effort, low]"))

    settings.set(AgentType.CLAUDE, path = FakeAgents.WRONG_PATH, model = null)
    service.say("and one more")
    assertFalse(waitForReply().text, lastMessage.text.contains("--model"))
    assertEquals(BackendState.Broken(AgentType.CLAUDE, AgentProblem.NOT_FOUND), backends.state)
  }

  @Test
  fun `test a failure of the agent is named, and the next question goes to it again`() {
    val agents = useAgent(AgentType.CODEX, "error")
    service.say("a question")
    assertEquals("Codex didn't answer, so this is a prepared reply. The reason: You've hit your limit", waitForReply().text)

    agents.install(AgentType.CODEX)
    service.say("one more question")
    assertTrue(waitForReply().text, lastMessage.text.contains("π ≈ 3.14"))
  }

  @Test
  fun `test listeners hear about a change of the settings`() {
    useAgent(AgentType.CLAUDE)
    val states = mutableListOf<BackendState>()
    backends.addListener({ states += it }, testRootDisposable)
    backends.settingsChanged()
    PlatformTestUtil.waitWithEventsDispatching("Nobody told about the agent", { BackendState.Live(AgentType.CLAUDE) in states }, 10)

    settings.choice = AgentChoice.Prepared
    backends.settingsChanged()
    PlatformTestUtil.waitWithEventsDispatching("Nobody told about the choice", { BackendState.PreparedByChoice in states }, 10)
  }

  @Test
  fun `test the choice is stored`() {
    val before = settings.stateModificationCount
    settings.choice = AgentChoice.Chosen(AgentType.CODEX)
    settings.set(AgentType.CODEX, "C:\\Programs\\codex.exe", "")
    settings.set(AgentType.CLAUDE, " ", "opus")
    settings.putOff(listOf(AgentType.CLAUDE))
    assertTrue(settings.stateModificationCount > before)

    val stored = XmlSerializer.serialize(settings.state)
    settings.loadState(AgentSettings.AgentState())
    assertEquals(AgentChoice.Undecided, settings.choice)
    assertNull(settings.modelOf(AgentType.CLAUDE))
    assertFalse(settings.isPutOff(listOf(AgentType.CLAUDE)))

    settings.loadState(XmlSerializer.deserialize(stored, AgentSettings.AgentState::class.java))
    assertEquals(AgentChoice.Chosen(AgentType.CODEX), settings.choice)
    assertEquals("C:\\Programs\\codex.exe", settings.pathOf(AgentType.CODEX))
    assertNull(settings.modelOf(AgentType.CODEX))
    assertNull(settings.pathOf(AgentType.CLAUDE))
    assertEquals("opus", settings.modelOf(AgentType.CLAUDE))
    assertTrue(settings.isPutOff(listOf(AgentType.CLAUDE)))
    assertFalse(settings.isPutOff(listOf(AgentType.CLAUDE, AgentType.CODEX)))

    settings.choice = AgentChoice.Prepared
    assertEquals(AgentChoice.Prepared, settings.choice)
    settings.choice = AgentChoice.Undecided
    assertEquals(AgentChoice.Undecided, settings.choice)
  }
}
