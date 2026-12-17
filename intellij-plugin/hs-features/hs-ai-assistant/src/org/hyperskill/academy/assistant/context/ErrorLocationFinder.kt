package org.hyperskill.academy.assistant.context

import org.hyperskill.academy.assistant.model.CodeLocation

/**
 * Finds the line of the learner's code that a stack trace or a compiler message points at.
 */
internal object ErrorLocationFinder {
  fun find(text: String, files: Map<String, String>): CodeLocation? {
    if (text.isBlank()) return null
    // With a chain of exceptions the last cause is the original problem
    for (part in text.split("Caused by:").asReversed()) {
      val found = findInPart(part, files)
      if (found != null) return found
    }
    return null
  }

  private fun findInPart(text: String, files: Map<String, String>): CodeLocation? {
    val candidates = files.flatMap { (path, code) ->
      // The server calls the file `main.kt` where the course has `Main.kt`
      val name = "(?i:${Regex.escape(path.substringAfterLast('/'))})"
      val lineCount = code.lineSequence().count()
      // `File "main.py", line 5`: Python prints the most recent call last
      val python = Regex("""File "(?:[^"\n]*[/\\])?$name", line (\d+)""").findAll(text).map { -it.range.first to it }
      // `at Main.average(Main.java:5)`, `main.go:5:2`: the most recent call comes first
      val others = Regex("""(?<![\w.])$name:(\d+)""").findAll(text).map { it.range.first to it }
      (python + others).mapNotNull { (order, match) ->
        val line = match.groupValues[1].toIntOrNull()?.takeIf { it in 1..lineCount } ?: return@mapNotNull null
        order to CodeLocation(path, line)
      }
    }
    return candidates.minByOrNull { it.first }?.second
  }
}
