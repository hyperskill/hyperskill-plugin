package org.hyperskill.academy.assistant.backend

import com.intellij.execution.ExecutionException
import com.intellij.openapi.Disposable
import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import org.hyperskill.academy.assistant.messages.EduAssistantBundle
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Asks Claude through its command-line program: one process for one reply.
 *
 * The program needs a second or two to start, so [prepare] starts the next process in advance. It waits for a message
 * and costs nothing until it gets one.
 */
internal class ClaudeCliBackend(private val cli: ClaudeCli, private val timeout: Duration = 90.seconds) : AssistantBackend, Disposable {
  private val spare = AtomicReference<Process?>()

  override suspend fun reply(request: ReplyRequest, onText: (String) -> Unit): String = coroutineScope {
    val startedAt = System.nanoTime()
    val process = takeProcess()
    try {
      // The reader blocks on the output of the process. Killing the process ends it, also when the coroutine is cancelled
      val reader = async(Dispatchers.IO) { exchange(process, PromptBuilder.message(request), onText) }
      val reply = withTimeoutOrNull(timeout) { reader.await() } ?: throw AssistantBackendException(message("claude.error.timeout"))
      LOG.info("Claude replied in ${(System.nanoTime() - startedAt) / 1_000_000} ms, ${reply.length} characters")
      reply
    }
    finally {
      ClaudeCli.kill(process)
    }
  }

  private fun exchange(process: Process, message: String, onText: (String) -> Unit): String {
    val parser = ClaudeStreamParser()
    try {
      val input = process.outputStream.bufferedWriter(Charsets.UTF_8)
      input.write(ClaudeCli.userMessage(message))
      input.write("\n")
      input.flush()
      process.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
        for (line in lines) {
          if (parser.accept(line)) onText(parser.text)
          if (parser.result != null) break
        }
      }
    }
    catch (e: IOException) {
      LOG.info("The exchange with Claude Code was interrupted: ${e.message}")
    }
    val result = parser.result
    return when {
      result == null -> throw AssistantBackendException(parser.plainOutput.ifEmpty { message("claude.error.no.reply") })
      result.isError -> throw AssistantBackendException(result.text.ifEmpty { message("claude.error.no.reply") })
      else -> parser.text.ifEmpty { result.text }.ifBlank { throw AssistantBackendException(message("claude.error.no.reply")) }
    }
  }

  override fun prepare() {
    if (spare.get()?.isAlive == true) return
    val process = try {
      startProcess()
    }
    catch (e: AssistantBackendException) {
      LOG.info("Failed to start Claude Code in advance: ${e.message}")
      return
    }
    spare.getAndSet(process)?.let(ClaudeCli::kill)
  }

  private fun takeProcess(): Process = spare.getAndSet(null)?.takeIf { it.isAlive } ?: startProcess()

  private fun startProcess(): Process = try {
    cli.start(ClaudeCli.writeRules(PromptBuilder.rules))
  }
  catch (e: ExecutionException) {
    throw AssistantBackendException(message("claude.error.start", e.message.orEmpty()))
  }
  catch (e: IOException) {
    throw AssistantBackendException(message("claude.error.start", e.message.orEmpty()))
  }

  override fun dispose() {
    spare.getAndSet(null)?.let(ClaudeCli::kill)
  }

  private fun message(key: String, vararg params: Any): String = EduAssistantBundle.message(key, *params)

  companion object {
    private val LOG = logger<ClaudeCliBackend>()
  }
}
