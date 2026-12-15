package org.hyperskill.academy.assistant.backend

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/**
 * Reads what `claude -p --output-format stream-json --include-partial-messages` prints: one JSON object per line.
 *
 * The text of the reply comes in `stream_event` lines piece by piece, then once more as a whole in an `assistant` line,
 * and the last line is `result`. An error is a `result` with `is_error`, its `subtype` is still `success`.
 */
internal class ClaudeStreamParser {
  private val streamed = StringBuilder()
  private val otherOutput = ArrayDeque<String>()
  private var whole: String = ""

  var result: Result? = null
    private set

  val text: String get() = if (streamed.isNotEmpty()) streamed.toString() else whole

  /** What the program printed besides JSON: that is how it reports, for example, an unknown option. */
  val plainOutput: String get() = otherOutput.joinToString("\n")

  class Result(val text: String, val isError: Boolean)

  /** @return whether [text] has changed */
  fun accept(line: String): Boolean {
    if (line.isBlank()) return false
    val json = try {
      Json.parseToJsonElement(line) as? JsonObject
    }
    catch (_: SerializationException) {
      null
    }
    if (json == null) {
      otherOutput.addLast(line.trim())
      if (otherOutput.size > MAX_PLAIN_LINES) otherOutput.removeFirst()
      return false
    }
    return when (json.string("type")) {
      "stream_event" -> acceptEvent(json["event"] as? JsonObject)
      "assistant" -> {
        val content = (json["message"] as? JsonObject)?.get("content") as? JsonArray ?: return false
        whole = content.mapNotNull { (it as? JsonObject)?.takeIf { part -> part.string("type") == "text" }?.string("text") }
          .joinToString("")
        streamed.isEmpty()
      }
      "result" -> {
        result = Result(json.string("result").orEmpty(), json["is_error"].boolean())
        false
      }
      else -> false
    }
  }

  private fun acceptEvent(event: JsonObject?): Boolean {
    if (event?.string("type") != "content_block_delta") return false
    val delta = event["delta"] as? JsonObject ?: return false
    if (delta.string("type") != "text_delta") return false
    streamed.append(delta.string("text").orEmpty())
    return true
  }

  private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
  private fun JsonElement?.boolean(): Boolean = (this as? JsonPrimitive)?.booleanOrNull == true

  companion object {
    private const val MAX_PLAIN_LINES = 5
  }
}
