package org.hyperskill.academy.assistant.backend

import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.util.Disposer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.hyperskill.academy.assistant.AssistantTestCase
import org.hyperskill.academy.assistant.agent.AgentOptions
import org.hyperskill.academy.assistant.agent.AgentProblem
import org.hyperskill.academy.assistant.agent.AgentProgram
import org.hyperskill.academy.assistant.agent.AgentType
import org.hyperskill.academy.assistant.agent.AgentsInFolders
import org.hyperskill.academy.assistant.agent.FakeAgents
import org.hyperskill.academy.assistant.agent.FakeAgents.Companion.program
import org.hyperskill.academy.assistant.context.TaskContext
import org.hyperskill.academy.assistant.model.Step
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class AgentBackendTest : AssistantTestCase() {

  @Test
  fun `test every agent gets the request and replies`() {
    for (type in AgentType.entries) {
      val parts = mutableListOf<String>()
      val reply = reply(backend(type)) { synchronized(parts) { parts += it } }

      assertTrue("$type: $reply", reply.startsWith("@line main.py:5\nπ ≈ 3.14, \"→\" ["))
      assertTrue("$type: $reply", reply.contains("return total(numbers) / len(numbers)"))
      assertEquals(type.title, reply, parts.last())
    }
  }

  @Test
  fun `test reply comes in pieces`() {
    for (type in listOf(AgentType.CLAUDE, AgentType.ANTIGRAVITY)) {
      val parts = mutableListOf<String>()
      reply(backend(type)) { synchronized(parts) { parts += it } }
      val expected = listOf("@line main.py:5\n", "@line main.py:5\nπ ≈ 3.14, ", "@line main.py:5\nπ ≈ 3.14, \"→\"")
      assertEquals(type.title, expected, parts.take(3))
    }
  }

  @Test
  fun `test Claude Code gets no tools and no settings`() {
    val reply = reply(backend(AgentType.CLAUDE))
    // An empty argument is easy to lose on Windows, and `--tools` without it would take the next option as its value
    assertTrue(reply, reply.contains("--tools, , --strict-mcp-config, --setting-sources, , --safe-mode, --disable-slash-commands"))
    assertTrue(reply, reply.contains("--model, some-model, --effort, low]"))
    assertTrue(reply, reply.contains("\"role\":\"user\""))
    assertEquals(PromptBuilder.rules, rulesFrom(reply, "--system-prompt-file, ").readText())
  }

  @Test
  fun `test Codex gets no tools and no settings`() {
    val reply = reply(backend(AgentType.CODEX))
    assertTrue(reply, reply.contains("[exec, --json, --ephemeral, --ignore-user-config, --ignore-rules, "))
    assertTrue(reply, reply.contains("--sandbox, read-only, "))
    for (setting in listOf("approval_policy=never", "project_doc_max_bytes=0", "agents.enabled=false", "features.shell_tool=false")) {
      assertTrue("$setting: $reply", reply.contains("-c, $setting, "))
    }
    assertTrue(reply, reply.contains("--model, some-model, -c, model_reasoning_effort=low, -]"))

    val rules = rulesFrom(reply, "model_instructions_file=").readText()
    assertTrue(rules, rules.startsWith(PromptBuilder.rules.trimEnd()))
    // The notes of the learner for the agents that work on their projects come together with every request
    assertTrue(rules, rules.contains("# AGENTS.md instructions"))
  }

  @Test
  fun `test settings that the installed Codex doesn't know are left out`() {
    val reply = reply(backend(AgentType.CODEX, "old"))
    assertFalse(reply, reply.contains("agents.enabled") || reply.contains("features.sleep_tool"))
    assertTrue(reply, reply.contains("-c, features.shell_tool=false, ") && reply.contains("-c, approval_policy=never, "))
  }

  @Test
  fun `test the others get no tools and the rules before the request`() {
    val copilot = reply(backend(AgentType.COPILOT))
    val noTools = "[--silent, --available-tools=, --disable-builtin-mcps, --no-custom-instructions, --no-ask-user, "
    assertTrue(copilot, copilot.contains(noTools))
    assertTrue(copilot, copilot.contains("--model=some-model, --effort=low] " + PromptBuilder.rules.lines().first()))

    val antigravity = reply(backend(AgentType.ANTIGRAVITY))
    assertTrue(antigravity, antigravity.contains("""{"permissions":{"deny":["command(*)","read_file(*)","write_file(*)","""))
    assertTrue(antigravity, antigravity.contains("--model, some-model, --effort, low] {\"event\":\"user\""))
    assertTrue(antigravity, antigravity.contains(PromptBuilder.rules.lines().first()))
  }

  /** On Windows npm installs a program as a batch file, and the arguments go through the command processor twice. */
  @Test
  fun `test arguments survive a script between the plugin and the program`() {
    val folder = Files.createTempDirectory("agent with a space")
    try {
      for (type in AgentType.entries) {
        FakeAgents.createScript(folder, type)
        val program = AgentsInFolders { listOf(folder) }.find(type, null) ?: error("$type is not found")
        val direct = reply(backend(type)).replace("\r", "")
        assertEquals(type.title, direct, reply(backend(program)).replace("\r", ""))
      }
    }
    finally {
      folder.toFile().deleteRecursively()
    }
  }

  @Test
  fun `test process started in advance is used once`() {
    val backend = backend(AgentType.CLAUDE)
    backend.prepare()
    assertTrue(reply(backend).contains("π ≈ 3.14"))
    assertTrue(reply(backend).contains("π ≈ 3.14"))
  }

  @Test
  fun `test a program that stays after the reply keeps nobody waiting`() {
    val startedAt = System.nanoTime()
    for (type in AgentType.entries - AgentType.COPILOT) {
      assertTrue(reply(backend(type, "stay")).contains("π ≈ 3.14"))
    }
    val seconds = (System.nanoTime() - startedAt) / 1_000_000_000
    assertTrue("$seconds s", seconds < 30)
  }

  @Test
  fun `test errors`() {
    for (type in AgentType.entries) {
      assertEquals(type.title, "You've hit your limit", error(backend(type, "error")))
      assertEquals(type.title, "error: unknown option '--tools'", error(backend(type, "refuse")))
      assertEquals(type.title, "the program ended without a reply", error(backend(type, "die")))
      val crash = error(backend(type, "crash"))
      assertTrue("$type: $crash", crash.startsWith("6 minified code") && crash.length < 1100)
      assertEquals(type.title, "no reply in time", error(backend(type, "hang", timeout = 300.milliseconds)))
      val message = error(backend(AgentProgram(type, listOf("no-such-program"))))
      assertTrue("$type: $message", message.startsWith("the program didn't start: "))
    }
  }

  @Test
  fun `test what is known about an installed program`() {
    for (type in AgentType.entries) {
      val agent = program(type).inspect()
      assertNotNull(type.title, agent.version)
      assertNull(type.title, agent.problem)
    }
    assertEquals("2.1.302", program(AgentType.CLAUDE).inspect().version)
    assertEquals("0.178.0-alpha.5", program(AgentType.CODEX).inspect().version)
    assertEquals("1.0.120", program(AgentType.COPILOT).inspect().version)

    for (type in AgentType.entries - AgentType.COPILOT) {
      assertEquals(type.title, AgentProblem.NOT_SIGNED_IN, program(type, "signed-out").inspect().problem)
    }
    assertEquals(AgentProblem.TOO_OLD, program(AgentType.COPILOT, "old").inspect().problem)
  }

  private fun rulesFrom(reply: String, before: String): Path = Path.of(reply.substringAfter(before).substringBefore(", "))

  private fun error(backend: AgentBackend): String {
    try {
      reply(backend)
    }
    catch (e: AssistantBackendException) {
      return e.message.orEmpty()
    }
    throw AssertionError("The backend has to fail")
  }

  private fun reply(backend: AgentBackend, onText: (String) -> Unit = {}): String {
    val context = runReadAction { TaskContext.of(project, stage) }
    val request = ReplyRequest(context, null, Step.Answer, emptyList(), hintLevel = 0, isWalkthrough = false)
    @Suppress("RAW_RUN_BLOCKING")
    return runBlocking(Dispatchers.IO) { backend.reply(request, onText) }
  }

  private fun backend(type: AgentType, mode: String = "reply", timeout: Duration = 30.seconds): AgentBackend =
    backend(program(type, mode), timeout)

  private fun backend(program: AgentProgram, timeout: Duration = 30.seconds): AgentBackend {
    val agent = program.type.createAgent(program, AgentOptions(PromptBuilder.rules, "some-model", "low"))
    return AgentBackend(agent, timeout).also { Disposer.register(testRootDisposable, it) }
  }
}
