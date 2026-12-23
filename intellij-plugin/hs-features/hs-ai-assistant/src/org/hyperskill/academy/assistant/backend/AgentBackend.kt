package org.hyperskill.academy.assistant.backend

import com.intellij.execution.ExecutionException
import com.intellij.openapi.Disposable
import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.hyperskill.academy.assistant.agent.Agent
import org.hyperskill.academy.assistant.agent.AgentOutput
import org.hyperskill.academy.assistant.agent.AgentProgram
import org.hyperskill.academy.assistant.agent.LastLines
import org.hyperskill.academy.assistant.messages.EduAssistantBundle.message
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Asks one of the command-line agents of this machine: one process of its program for one reply.
 *
 * If the program is slow to start, [prepare] starts the next process in advance.
 *
 * The same class asks the judge of the replies, see [SolutionJudge]: an agent started with other rules.
 */
internal class AgentBackend(
  private val agent: Agent,
  private val timeout: Duration = 90.seconds
) : AssistantBackend, JudgeAgent, Disposable {
  private val spare = AtomicReference<Process?>()

  @Volatile
  private var isDisposed = false

  override suspend fun reply(request: ReplyRequest, onText: (String) -> Unit): String = request(PromptBuilder.message(request), onText)

  override suspend fun ask(message: String): String = request(message) {}

  private suspend fun request(message: String, onText: (String) -> Unit): String = withContext(Dispatchers.IO) {
    val startedAt = System.nanoTime()
    val process = takeProcess()
    // Both readers block on the output of the process, and nothing but its end can stop them. A program that the agent has started
    // may outlive it and hold the output open, so the reply never waits for the readers longer than it has to
    val readers = CoroutineScope(Dispatchers.IO)
    try {
      val complaints = readers.async { lastLines(process.errorStream) }
      val reader = readers.async { exchange(process, message, onText) }
      val result = withTimeoutOrNull(timeout) { reader.await() } ?: throw AssistantBackendException(message("agent.error.timeout"))
      if (result.isError || result.text.isBlank()) {
        AgentProgram.kill(process)
        val reason = if (result.isError) result.text else ""
        val complaint = withTimeoutOrNull(COMPLAINT_TIMEOUT) { complaints.await() }.orEmpty()
        throw AssistantBackendException(reason.ifBlank { complaint }.ifBlank { message("agent.error.no.reply") })
      }
      LOG.info("${agent.type.title} replied in ${(System.nanoTime() - startedAt) / 1_000_000} ms, ${result.text.length} characters")
      result.text
    }
    finally {
      AgentProgram.kill(process)
      readers.cancel()
    }
  }

  private fun exchange(process: Process, request: String, onText: (String) -> Unit): AgentOutput.Result {
    val output = agent.newOutput()
    try {
      agent.send(request, process.outputStream)
    }
    catch (e: IOException) {
      // The program has ended before it read the request. What it has printed says why
      LOG.info("${agent.type.title} didn't take the request: ${e.message}")
    }
    try {
      process.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
        for (line in lines) {
          if (output.accept(line)) onText(output.text)
          if (output.result != null) break
        }
      }
    }
    catch (e: IOException) {
      LOG.info("The exchange with ${agent.type.title} was interrupted: ${e.message}")
    }
    return output.result ?: output.endedWith(process.waitFor())
  }

  private fun lastLines(stream: InputStream): String {
    val lines = LastLines()
    try {
      stream.bufferedReader(Charsets.UTF_8).useLines { it.forEach(lines::add) }
    }
    catch (_: IOException) {
      // The process was killed
    }
    return lines.toString()
  }

  override fun prepare() {
    agent.prepare()
    if (!agent.canWait || spare.get()?.isAlive == true) return
    val process = try {
      startProcess()
    }
    catch (e: AssistantBackendException) {
      LOG.info("Failed to start ${agent.type.title} in advance: ${e.message}")
      return
    }
    spare.getAndSet(process)?.let(AgentProgram::kill)
    // The person may have chosen another agent while the process was starting
    if (isDisposed) dispose()
  }

  private fun takeProcess(): Process = spare.getAndSet(null)?.takeIf { it.isAlive } ?: startProcess()

  private fun startProcess(): Process = try {
    agent.start()
  }
  catch (e: ExecutionException) {
    throw AssistantBackendException(message("agent.error.start", e.message.orEmpty()))
  }
  catch (e: IOException) {
    throw AssistantBackendException(message("agent.error.start", e.message.orEmpty()))
  }

  override fun dispose() {
    isDisposed = true
    spare.getAndSet(null)?.let(AgentProgram::kill)
  }

  companion object {
    private val LOG = logger<AgentBackend>()
    private val COMPLAINT_TIMEOUT = 2.seconds
  }
}
