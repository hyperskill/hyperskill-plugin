package org.hyperskill.academy.assistant.backend

import com.intellij.openapi.application.PathManager
import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.util.Disposer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.hyperskill.academy.assistant.AssistantTestCase
import org.hyperskill.academy.assistant.context.TaskContext
import org.hyperskill.academy.assistant.model.Step
import org.junit.Test
import java.nio.file.Path
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class ClaudeCliBackendTest : AssistantTestCase() {

  @Test
  fun `test reply comes in pieces`() {
    val parts = mutableListOf<String>()
    val reply = reply("reply", onText = { synchronized(parts) { parts += it } })

    assertEquals("@line main.py:5\nπ ≈ 3.14, \"→\"", reply.substringBefore(" ["))
    assertEquals(listOf("@line main.py:5\n", "@line main.py:5\nπ ≈ 3.14, ", "@line main.py:5\nπ ≈ 3.14, \"→\""), parts.take(3))
    assertEquals(reply, parts.last())
  }

  @Test
  fun `test the program gets no tools, no settings and the whole request`() {
    val reply = reply("reply")
    // An empty argument is easy to lose on Windows, and `--tools` without it would take the next option as its value
    assertTrue(reply, reply.contains("--tools, , --strict-mcp-config, --setting-sources, , --safe-mode, --disable-slash-commands"))
    assertTrue(reply, reply.contains("--model, sonnet, --effort, low]"))
    assertTrue(reply, reply.contains("\"role\":\"user\"") && reply.contains("return total(numbers) / len(numbers)"))
  }

  @Test
  fun `test process started in advance is used once`() {
    val backend = backend("reply")
    backend.prepare()
    assertTrue(reply(backend).contains("π ≈ 3.14"))
    assertTrue(reply(backend).contains("π ≈ 3.14"))
  }

  @Test
  fun `test errors`() {
    assertEquals("Not logged in", error("error"))
    assertEquals("error: unknown option '--tools'", error("refuse"))
    assertEquals("the program ended without a reply", error("die"))
    assertEquals("no reply in time", error("hang", timeout = 300.milliseconds))
    val missing = ClaudeCliBackend(ClaudeCli(listOf("no-such-program"), null, null))
    val message = assertThrowsBackendError { reply(missing) }
    assertTrue(message, message.startsWith("the program didn't start: "))
  }

  @Test
  fun `test signing in`() {
    assertTrue(cli("reply").isSignedIn())
    assertFalse(cli("error").isSignedIn())
    assertFalse(ClaudeCli(listOf("no-such-program"), null, null).isSignedIn())
  }

  private fun error(mode: String, timeout: Duration = 30.seconds): String = assertThrowsBackendError { reply(backend(mode, timeout)) }

  private fun assertThrowsBackendError(action: () -> Unit): String {
    try {
      action()
    }
    catch (e: AssistantBackendException) {
      return e.message.orEmpty()
    }
    throw AssertionError("The backend has to fail")
  }

  private fun reply(mode: String, onText: (String) -> Unit = {}): String = reply(backend(mode), onText)

  private fun reply(backend: ClaudeCliBackend, onText: (String) -> Unit = {}): String {
    val context = runReadAction { TaskContext.of(project, stage) }
    val request = ReplyRequest(context, null, Step.Answer, emptyList(), hintLevel = 0, isWalkthrough = false)
    @Suppress("RAW_RUN_BLOCKING")
    return runBlocking(Dispatchers.IO) { backend.reply(request, onText) }
  }

  private fun backend(mode: String, timeout: Duration = 30.seconds): ClaudeCliBackend =
    ClaudeCliBackend(cli(mode), timeout).also { Disposer.register(testRootDisposable, it) }

  private fun cli(mode: String): ClaudeCli {
    val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
    val classes = PathManager.getJarPathForClass(FakeClaude::class.java) ?: error("Cannot find the fake program")
    return ClaudeCli(listOf(java, "-cp", classes, FakeClaude::class.java.name, mode), "sonnet", "low")
  }
}
