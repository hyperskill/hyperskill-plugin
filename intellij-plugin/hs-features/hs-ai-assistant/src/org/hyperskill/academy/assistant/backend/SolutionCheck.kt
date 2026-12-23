package org.hyperskill.academy.assistant.backend

import org.hyperskill.academy.assistant.model.HintLadder
import org.hyperskill.academy.assistant.model.Step
import org.hyperskill.academy.assistant.model.TaskKind

/**
 * What the plugin checks in a reply of a model before the learner sees it, so that the reply doesn't give the solution away.
 * Nothing here knows a programming language: it looks at the shape of the reply, and [SolutionJudge] looks at its words.
 *
 * - **The shape.** On a code problem and on a question a reply has no block of code. Code in a line of text stays. The
 *   similar example of the last hint may be a block, and so may a quote: a block whose lines all come, in their order, from
 *   one of the texts in [Quotes].
 * - **The words.** The replies that come closest to the solution go to [SolutionJudge] when they are complete: on a code
 *   problem the exact place, the similar example and the steps of the walkthrough, on a question every hint.
 *
 * Theory has nothing to hold back, so nothing is checked there.
 */
internal object SolutionCheck {
  fun appliesTo(request: ReplyRequest): Boolean = request.task.kind != TaskKind.THEORY

  /** The example of the last hint is code by design. [SolutionJudge] looks at it instead. */
  fun allowsBlocks(step: Step): Boolean = step is Step.Hint && step.level >= HintLadder.LAST_LEVEL

  fun needsJudge(request: ReplyRequest, step: Step): Boolean = when (request.task.kind) {
    TaskKind.CODE -> when (step) {
      is Step.Hint -> step.level >= HintLadder.PLACE_LEVEL
      is Step.Walkthrough -> true
      // In the middle of the walkthrough a question is answered with the thing to write
      is Step.Answer -> request.isWalkthrough && !request.isSolved
      else -> false
    }
    TaskKind.QUESTION -> step is Step.Hint
    TaskKind.THEORY -> false
  }

  /** Whether the reply to [request] may need [SolutionJudge]: the learner may ask for the next hint in their own words. */
  fun mayNeedJudge(request: ReplyRequest): Boolean =
    needsJudge(request, request.step) || needsJudge(request, request.stepOf(Reply("", null, isHint = true)))

  /**
   * What the learner may see of a reply that is still arriving. A block of code is not shown before the whole reply is checked,
   * and a reply for [SolutionJudge] is not shown at all.
   *
   * @param isJudged whether [SolutionJudge] will look at the reply
   */
  fun visiblePart(request: ReplyRequest, raw: String, isJudged: Boolean): String {
    val reply = ReplyParser.parse(raw, isComplete = false)
    return when {
      !appliesTo(request) -> reply.text
      isJudged && needsJudge(request, request.stepOf(reply)) -> ""
      else -> CodeBlocks.textBefore(reply.text)
    }
  }

  /**
   * @param step what the reply is, see [ReplyRequest.stepOf]
   * @return the lines of the first block that the reply may not have, `null` if there is none
   */
  fun findBlock(request: ReplyRequest, step: Step, text: String): List<String>? {
    if (!appliesTo(request) || allowsBlocks(step)) return null
    val blocks = CodeBlocks.of(text)
    if (blocks.isEmpty()) return null
    val quotes = Quotes.of(request)
    return blocks.firstOrNull { !quotes.contain(it) }
  }
}

/**
 * Blocks of code in Markdown: lines between two fences of three backticks or three tildes. The chat shows the first ones as code,
 * see [org.hyperskill.academy.assistant.ui.MessageHtml]. It shows the second ones as text, but they are code all the same.
 */
internal object CodeBlocks {
  private val FENCES = listOf("```", "~~~")

  /** What a line that has only begun may turn out to be a fence. */
  private val FENCE_BEGINNING = Regex("""`{1,2}|~{1,2}""")

  private fun fenceOf(line: String): String? = line.trimStart().let { start -> FENCES.find { start.startsWith(it) } }

  /** The lines of every block, an unfinished block at the end included: the chat shows it as code too. */
  fun of(text: String): List<List<String>> {
    val blocks = mutableListOf<List<String>>()
    var fence: String? = null
    var lines = mutableListOf<String>()
    for (line in text.lines()) {
      val open = fence
      when {
        open == null -> fence = fenceOf(line)?.also { lines = mutableListOf() }
        line.trimStart().startsWith(open) -> {
          blocks += lines
          fence = null
        }
        else -> lines += line
      }
    }
    if (fence != null) blocks += lines
    return blocks
  }

  /** The text before the first block. The last line of a text that is still arriving may be a fence that hasn't come whole yet. */
  fun textBefore(text: String): String {
    val lines = text.lines()
    val fence = lines.indexOfFirst { fenceOf(it) != null }
    val shown = when {
      fence >= 0 -> lines.subList(0, fence)
      FENCE_BEGINNING.matches(lines.last().trim()) -> lines.dropLast(1)
      else -> lines
    }
    return shown.joinToString("\n").trimEnd()
  }
}

/**
 * The texts that a block in a reply may quote: the learner's files, now and at the last check, the statement and the theory,
 * the options of a question and the learner's answer, the output of the check and what the learner has typed. The learner has
 * all of them already. The earlier replies of the assistant are not here: a block that was let through once is not a reason to
 * let it through again.
 *
 * A block is a quote when its lines come from one of the texts, one after another and in the same order. A line that says that
 * something is left out, such as `...` or `// ...`, may stand for any number of lines. Spaces, blank lines and the numbers that
 * the request puts before the lines of the files don't count.
 */
internal class Quotes private constructor(private val texts: List<List<String>>) {
  fun contain(block: List<String>): Boolean {
    val parts = partsOf(block)
    return parts.isEmpty() || texts.any { isQuote(parts, it) }
  }

  private fun isQuote(parts: List<List<String>>, text: List<String>): Boolean {
    var from = 0
    for (part in parts) {
      val at = (from..text.size - part.size).firstOrNull { start -> part.indices.all { text[start + it] == part[it] } } ?: return false
      from = at + part.size
    }
    return true
  }

  companion object {
    /** How [PromptBuilder] numbers the lines of the files, for example ` 5| return x`. */
    private val LINE_NUMBER = Regex("""^\s*\d+\s*\|""")
    private val SPACES = Regex("""\s+""")
    private val LEFT_OUT = Regex("""^[\W_]*(?:\.\.\.|…)[\W_]*$""")

    fun of(request: ReplyRequest): Quotes {
      val task = request.task
      val check = request.check
      val texts = buildList {
        addAll(task.files.values)
        add(task.statement)
        task.theory?.let(::add)
        task.question?.options?.let(::add)
        task.question?.answer?.let(::add)
        if (check != null) {
          addAll(check.checkedFiles.values)
          add(check.message)
          add(check.details)
          check.expected?.let(::add)
          check.actual?.let(::add)
          check.checkedAnswer?.let(::add)
        }
        request.conversation.filter { it.isLearner }.mapTo(this) { it.text }
      }
      return Quotes(texts.map { text -> text.lines().map(::normalize).filter { it.isNotEmpty() } })
    }

    private fun normalize(line: String): String = SPACES.replace(LINE_NUMBER.replace(line, ""), " ").trim()

    /** The lines of the block between the lines that say that something is left out. */
    private fun partsOf(block: List<String>): List<List<String>> {
      val parts = mutableListOf<List<String>>()
      var part = mutableListOf<String>()
      for (line in block) {
        when {
          LEFT_OUT.matches(line) -> {
            if (part.isNotEmpty()) parts += part
            part = mutableListOf()
          }
          else -> normalize(line).takeIf { it.isNotEmpty() }?.let { part += it }
        }
      }
      if (part.isNotEmpty()) parts += part
      return parts
    }
  }
}
