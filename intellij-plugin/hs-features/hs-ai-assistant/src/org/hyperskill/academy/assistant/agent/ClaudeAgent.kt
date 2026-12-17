package org.hyperskill.academy.assistant.agent

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.OutputStream

/**
 * Claude Code in its print mode. It gets our rules instead of its system prompt, no tools, no MCP servers and none of the person's
 * settings, plugins, hooks and instructions.
 */
internal class ClaudeAgent(program: AgentProgram, options: AgentOptions) : Agent(program, options) {
  /** The program needs a second or two to start, and it costs nothing until it gets a message. */
  override val canWait: Boolean get() = true

  override fun start(): Process {
    val rules = AgentProgram.writeRules(type, options.role, options.rules)
    val arguments = buildList {
      add("-p")
      add("--input-format"); add("stream-json")
      add("--output-format"); add("stream-json")
      add("--verbose")
      add("--include-partial-messages")
      add("--system-prompt-file"); add(rules.toString())
      add("--tools"); add("")
      add("--strict-mcp-config")
      add("--setting-sources"); add("")
      add("--safe-mode")
      add("--disable-slash-commands")
      add("--no-session-persistence")
      options.model?.let { add("--model"); add(it) }
      options.effort?.let { add("--effort"); add(it) }
    }
    return program.commandLine(arguments).createProcess()
  }

  override fun send(request: String, input: OutputStream) {
    val message = buildJsonObject {
      put("type", "user")
      putJsonObject("message") {
        put("role", "user")
        put("content", request)
      }
    }
    input.write("$message\n".toByteArray())
    input.flush()
  }

  override fun newOutput(): AgentOutput = Output()

  /**
   * The text of the reply comes in `stream_event` lines piece by piece, then once more as a whole in an `assistant` line,
   * and the last line is `result`. An error is a `result` with `is_error`, its `subtype` is still `success`.
   */
  private class Output : JsonLinesOutput() {
    private val streamed = StringBuilder()
    private var whole: String = ""

    override val text: String get() = if (streamed.isNotEmpty()) streamed.toString() else whole

    override fun accept(event: JsonObject): Boolean {
      when (event.string("type")) {
        "stream_event" -> return acceptPart(event.child("event"))
        "assistant" -> {
          val content = event.child("message")?.children("content").orEmpty()
          whole = content.filter { it.string("type") == "text" }.joinToString("") { it.string("text").orEmpty() }
          return streamed.isEmpty()
        }
        "result" -> {
          val isError = event.string("is_error") == "true"
          val message = event.string("result").orEmpty()
          result = Result(if (isError) message else text.ifEmpty { message }, isError)
        }
      }
      return false
    }

    private fun acceptPart(event: JsonObject?): Boolean {
      if (event?.string("type") != "content_block_delta") return false
      val delta = event.child("delta")?.takeIf { it.string("type") == "text_delta" } ?: return false
      streamed.append(delta.string("text").orEmpty())
      return true
    }
  }
}
