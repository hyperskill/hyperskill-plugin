package org.hyperskill.academy.assistant.backend

import org.hyperskill.academy.assistant.AssistantTestCase
import org.hyperskill.academy.assistant.context.CheckSnapshot
import org.hyperskill.academy.assistant.context.PathCleaner
import org.hyperskill.academy.assistant.context.QuestionContext
import org.hyperskill.academy.assistant.context.TaskContext
import org.hyperskill.academy.assistant.model.Step
import org.hyperskill.academy.assistant.model.TaskKind
import org.hyperskill.academy.learning.courseFormat.CheckResult

/**
 * Requests about a task that exists only in a test: no project and no course behind it.
 */
internal object TestRequests {
  /** The longest reply that the rules allow, see `assistant/rules.md`. */
  const val WORD_LIMIT = 60

  private val CODE_BLOCK = Regex("```.*?```", RegexOption.DOT_MATCHES_ALL)
  private val WORD = Regex("""\S*[\p{L}\p{N}]\S*""")

  /** The words of a reply as the rules count them: without its commands and its blocks of code. */
  fun wordsOf(reply: String): Int = WORD.findAll(ReplyParser.parse(reply, isComplete = true).text.replace(CODE_BLOCK, " ")).count()

  /** How many of the replies are longer than the rules allow. */
  fun lengthSummary(words: List<Int>): String =
    "replies: ${words.size}, longer than $WORD_LIMIT words: ${words.count { it > WORD_LIMIT }}, the longest: ${words.maxOrNull() ?: "-"}"
  val AVERAGE = """
    Write the function `average(numbers)`. For an empty list return `0`.

    ```
    average([5, 7])  # 6.0
    average([])      # 0
    ```
  """.trimIndent()

  fun code(
    step: Step,
    statement: String = AVERAGE,
    files: Map<String, String> = mapOf("main.py" to AssistantTestCase.CODE),
    result: CheckResult? = AssistantTestCase.exception,
    hintLevel: Int = 0,
    isWalkthrough: Boolean = false,
    typed: List<String> = emptyList(),
    language: String = "Python"
  ): ReplyRequest {
    val task = context(TaskKind.CODE, statement, files, question = null, language = language)
    val check = result?.let { CheckSnapshot.of(it, files, PathCleaner(null, null)) }
    return ReplyRequest(task, check, step, turns(typed), hintLevel, isWalkthrough)
  }

  fun question(
    step: Step,
    statement: String,
    options: String?,
    answer: String?,
    result: CheckResult? = null,
    hintLevel: Int = 0,
    isWalkthrough: Boolean = false,
    typed: List<String> = emptyList(),
    language: String = "Python"
  ): ReplyRequest {
    val task = context(TaskKind.QUESTION, statement, emptyMap(), QuestionContext(options, answer), language)
    val check = result?.let { CheckSnapshot.ofQuestion(it, answer) }
    return ReplyRequest(task, check, step, turns(typed), hintLevel, isWalkthrough)
  }

  fun theory(step: Step, text: String): ReplyRequest =
    ReplyRequest(context(TaskKind.THEORY, text, emptyMap(), null, "Python"), null, step, emptyList(), hintLevel = 0, isWalkthrough = false)

  private fun context(kind: TaskKind, statement: String, files: Map<String, String>, question: QuestionContext?, language: String) =
    TaskContext(
      kind = kind,
      isSolved = false,
      program = "A test program",
      language = language,
      place = TaskContext.Place("Stage 1 of 3", "The task"),
      stages = emptyList(),
      topics = emptyList(),
      theory = null,
      statement = statement,
      question = question,
      files = files,
      openFile = files.keys.firstOrNull()
    )

  private fun turns(typed: List<String>): List<ReplyRequest.Turn> = typed.map { ReplyRequest.Turn(isLearner = true, it, null, null) }
}
