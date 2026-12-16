package org.hyperskill.academy.assistant.agent

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.OutputStream

/**
 * Antigravity CLI, which has replaced Gemini CLI, in its headless mode. Written by its
 * [documentation](https://antigravity.google/docs/cli/headless/) and never started.
 *
 * Its system prompt can't be replaced, so the rules go before the request. No option takes away the tools, so each of them
 * is denied.
 */
internal class AntigravityAgent(program: AgentProgram, options: AgentOptions) : Agent(program, options) {
  override fun start(): Process {
    val arguments = buildList {
      add("--input-format"); add("stream-json")
      add("--output-format"); add("stream-json")
      add("--settings"); add(NOTHING_IS_ALLOWED)
      add("--disable-slash-commands")
      options.model?.let { add("--model"); add(it) }
      options.effort?.let { add("--effort"); add(it) }
    }
    return program.commandLine(arguments).withEnvironment("AGY_CLI_DISABLE_AUTO_UPDATE", "true").createProcess()
  }

  override fun send(request: String, input: OutputStream) {
    val message = buildJsonObject {
      put("event", "user")
      putJsonObject("message") { put("content", withRules(request)) }
    }
    // The program waits for the next message until its input is closed
    input.use { it.write("$message\n".toByteArray()) }
  }

  override fun newOutput(): AgentOutput = Output()

  /** The text comes in `step_update` lines piece by piece and once more as a whole in the last line, `result`. */
  private class Output : JsonLinesOutput() {
    private val streamed = StringBuilder()

    override val text: String get() = streamed.toString()

    override fun accept(event: JsonObject): Boolean {
      when (event.string("event")) {
        "step_update" -> {
          val update = event.child("step_update")?.takeIf { it.string("step_type") == "agent_response" } ?: return false
          val part = update.string("text_delta").orEmpty()
          streamed.append(part)
          return part.isNotEmpty()
        }
        "result" -> {
          val end = event.child("result") ?: return false
          result = if (end.string("status") == "SUCCESS") Result(text.ifBlank { end.string("response").orEmpty() }, isError = false)
          else Result(end.string("error").orEmpty(), isError = true)
        }
      }
      return false
    }
  }

  companion object {
    private val NOTHING_IS_ALLOWED: String = buildJsonObject {
      putJsonObject("permissions") {
        putJsonArray("deny") {
          for (action in listOf("command", "read_file", "write_file", "read_url", "execute_url", "download_url", "mcp")) add("$action(*)")
        }
      }
    }.toString()
  }
}
