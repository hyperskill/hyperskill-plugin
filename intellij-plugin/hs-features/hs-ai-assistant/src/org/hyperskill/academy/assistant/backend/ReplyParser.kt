package org.hyperskill.academy.assistant.backend

import org.hyperskill.academy.assistant.model.CodeLocation

/**
 * @param location the line that the message is about, as the model named it: the file and the line may not exist
 * @param isHint the model answered the learner with the next hint
 */
internal data class Reply(val text: String, val location: CodeLocation?, val isHint: Boolean)

/**
 * The format of a reply: optional commands at the beginning, each on its own line, then the message in Markdown.
 *
 * ```
 * @hint
 * @line main.py:5
 * Look at this line. What is `len(numbers)` when the list is empty?
 * ```
 *
 * It is plain text and not JSON, so that the message can be shown while it arrives.
 */
internal object ReplyParser {
  private val LINE = Regex("""@line\s+`?([^`:\n]+):(\d+)`?[ \t]*(.*)""")
  private val HINT = Regex("""@hint\b[ \t]*(.*)""")

  /** Once in a few hundred replies the model makes up a command. It isn't for the learner either */
  private val UNKNOWN = Regex("""@[a-z]+""")

  /**
   * @param isComplete `false` while the reply arrives: an unfinished first line may turn out to be a command, so it isn't shown
   */
  fun parse(raw: String, isComplete: Boolean): Reply {
    var rest = raw.trimStart()
    var location: CodeLocation? = null
    var isHint = false
    while (rest.startsWith("@")) {
      val end = rest.indexOf('\n')
      if (end < 0 && !isComplete) {
        rest = ""
        break
      }
      val line = (if (end < 0) rest else rest.substring(0, end)).trimEnd()
      val tail = if (end < 0) "" else rest.substring(end + 1)
      val afterCommand = LINE.matchEntire(line)?.let { match ->
        location = match.groupValues[2].toIntOrNull()?.let { CodeLocation(match.groupValues[1].trim(), it) }
        match.groupValues[3]
      } ?: HINT.matchEntire(line)?.let { match ->
        isHint = true
        match.groupValues[1]
      } ?: if (UNKNOWN.matches(line)) "" else break
      rest = (if (afterCommand.isEmpty()) tail else "$afterCommand\n$tail").trimStart()
    }
    return Reply(rest.trimEnd(), location, isHint)
  }
}
