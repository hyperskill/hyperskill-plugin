package org.hyperskill.academy.assistant.agent

import com.intellij.openapi.util.text.StringUtil
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Reads what a program prints while it replies.
 */
internal abstract class AgentOutput {
  /** The part of the reply that has arrived so far. */
  abstract val text: String

  /** Not `null` as soon as the program has said that the reply is over. */
  var result: Result? = null
    protected set

  /** @return whether [text] has changed */
  abstract fun accept(line: String): Boolean

  /** The program has ended without saying that the reply is over. */
  abstract fun endedWith(exitCode: Int): Result

  /** @param text the whole reply, or the reason why there is none. It is empty if the program gave no reason */
  class Result(val text: String, val isError: Boolean)
}

/**
 * The output of a program that prints one JSON object per line.
 */
internal abstract class JsonLinesOutput : AgentOutput() {
  private val otherLines = LastLines()

  final override fun accept(line: String): Boolean {
    if (line.isBlank()) return false
    val event = try {
      Json.parseToJsonElement(line) as? JsonObject
    }
    catch (_: SerializationException) {
      null
    }
    if (event == null) {
      otherLines.add(line)
      return false
    }
    return accept(event)
  }

  protected abstract fun accept(event: JsonObject): Boolean

  override fun endedWith(exitCode: Int): Result = Result(otherLines.toString(), isError = true)

  protected fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
  protected fun JsonObject.child(key: String): JsonObject? = this[key] as? JsonObject
  protected fun JsonObject.children(key: String): List<JsonObject> = (this[key] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
}

/**
 * The output of a program that prints the reply itself and nothing else.
 */
internal class PlainOutput : AgentOutput() {
  private val received = StringBuilder()

  override val text: String get() = received.trim().toString()

  override fun accept(line: String): Boolean {
    received.append(line).append('\n')
    return line.isNotBlank()
  }

  override fun endedWith(exitCode: Int): Result = Result(text, isError = exitCode != 0)
}

/**
 * The end of an output that nobody needs as a whole: that is where a program says why it has failed.
 */
internal class LastLines {
  private val lines = ArrayDeque<String>()

  fun add(line: String) {
    if (line.isBlank()) return
    // Node.js shows the line of the source where a program has failed, and all the code of a program may be in one line
    lines.addLast(StringUtil.shortenTextWithEllipsis(line.trim(), LINE_LENGTH, 0))
    if (lines.size > LIMIT) lines.removeFirst()
  }

  override fun toString(): String = lines.joinToString("\n")

  companion object {
    private const val LIMIT = 5
    private const val LINE_LENGTH = 200
  }
}
