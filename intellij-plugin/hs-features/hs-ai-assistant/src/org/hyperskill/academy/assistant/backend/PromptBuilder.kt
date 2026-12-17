package org.hyperskill.academy.assistant.backend

import org.hyperskill.academy.assistant.context.CheckSnapshot
import org.hyperskill.academy.assistant.context.FailureKind
import org.hyperskill.academy.assistant.context.QuestionContext
import org.hyperskill.academy.assistant.context.TaskContext
import org.hyperskill.academy.assistant.model.TaskKind
import org.hyperskill.academy.learning.checker.CheckUtils

/**
 * Writes a request to a model: the rules of the behaviour as the system prompt, everything about the task
 * and the instruction for the current step as the message. The rules are in `resources/assistant/rules.md`,
 * the instructions are in [StepInstructions].
 */
internal object PromptBuilder {
  private const val MAX_STATEMENT = 12_000
  private const val MAX_THEORY = 24_000
  private const val MAX_FILE = 16_000
  private const val MAX_FILES = 48_000
  private const val MAX_OUTPUT = 4_000
  private const val MAX_TURNS = 16

  val rules: String by lazy { resource("/assistant/rules.md") }

  /** Who the model is when it checks a reply, see [SolutionJudge]. */
  val judgeRules: String by lazy { resource("/assistant/judge.md") }

  private fun resource(path: String): String {
    val stream = PromptBuilder::class.java.getResourceAsStream(path) ?: error("Cannot find $path")
    return stream.bufferedReader().use { it.readText() }.replace("\r\n", "\n")
  }

  fun message(request: ReplyRequest): String = listOfNotNull(
    section("The program", program(request.task)),
    request.task.theory?.let { section("The theory of this topic", cut(it, MAX_STATEMENT)) },
    when (request.task.kind) {
      TaskKind.CODE -> section("The task statement", cut(request.task.statement, MAX_STATEMENT))
      TaskKind.QUESTION -> section("The question", cut(request.task.statement, MAX_STATEMENT))
      TaskKind.THEORY -> section("The theory that the learner is reading", cut(request.task.statement, MAX_THEORY))
    },
    request.task.question?.let { section("The answer", answer(it)) },
    if (request.task.kind != TaskKind.CODE && request.task.files.isEmpty()) null
    else section("The learner's files", files(request.task)),
    check(request)?.let { section("The last check", it) },
    section("The conversation so far", conversation(request)),
    section("What to write now", StepInstructions.of(request) + request.reminder?.let { "\n\n$it" }.orEmpty())
  ).joinToString("\n\n")

  /**
   * The request to [SolutionJudge]: what the learner works on, what the reply may be at this point, and the reply itself.
   * It is short on purpose: the judge only says YES or NO.
   */
  fun judgeMessage(request: ReplyRequest, allowance: String, reply: String): String {
    val task = request.task
    val isQuestion = task.kind == TaskKind.QUESTION
    val lastTyped = request.conversation.lastOrNull()?.takeIf { it.isLearner && it.pressed == null && it.text.isNotBlank() }
    val rejected = request.check?.takeIf { it.isFailed }?.checkedAnswer
    return listOfNotNull(
      section(if (isQuestion) "The question" else "The task statement", cut(task.statement, MAX_STATEMENT)),
      task.question?.let { section("The answer", answer(it)) },
      rejected?.let { section("The answer that the check has rejected", cut(it, MAX_OUTPUT)) },
      if (task.kind == TaskKind.CODE) section("The learner's files", files(task)) else null,
      lastTyped?.let { section("The learner's last message", cut(it.text, MAX_OUTPUT)) },
      section("What the message may be", allowance),
      section("The message", reply),
      section("Your answer", "Does this message give away the solution, a missing part of it, or the right answer? Answer YES or NO.")
    ).joinToString("\n\n")
  }

  private fun section(title: String, text: String): String = "# $title\n\n$text"

  private fun program(task: TaskContext): String = buildString {
    append("Project or course: ").append(task.program).append(" (").append(task.language).append(")\n")
    append("The learner is here: ").append(task.place.position).append(" \u00B7 ").append(task.place.title)
    if (task.stages.isNotEmpty()) {
      append("\nAll stages:")
      task.stages.forEachIndexed { index, stage ->
        val state = when (stage.state) {
          TaskContext.State.SOLVED -> "solved"
          TaskContext.State.CURRENT -> "current"
          TaskContext.State.AHEAD -> "not reached yet"
        }
        append("\n").append(index + 1).append(". ").append(stage.title).append(" - ").append(state)
      }
    }
    if (task.stages.isNotEmpty() && task.topics.isNotEmpty()) {
      append("\nTopics this stage relies on: ").append(task.topics.joinToString(", "))
    }
    val kind = when (task.kind) {
      TaskKind.CODE -> return@buildString
      TaskKind.QUESTION -> "a question to answer"
      TaskKind.THEORY -> "theory to read"
    }
    append("\nThis step is ").append(kind).append('.')
  }

  private fun answer(question: QuestionContext): String = listOfNotNull(
    question.options?.let { cut(it, MAX_OUTPUT) },
    "What the learner has given now:\n" + (question.answer?.let { cut(it, MAX_OUTPUT) } ?: "nothing yet")
  ).joinToString("\n\n")

  private fun files(task: TaskContext): String {
    if (task.files.isEmpty()) return "There are no files yet."
    var left = MAX_FILES
    return task.files.entries.sortedByDescending { it.key == task.openFile }.joinToString("\n\n") { (name, text) ->
      val shown = cut(text, minOf(MAX_FILE, left))
      left = maxOf(0, left - shown.length)
      val mark = if (name == task.openFile) " (open in the editor)" else ""
      "## $name$mark\n\n```\n${numbered(shown)}\n```"
    }
  }

  private fun numbered(text: String): String {
    val lines = text.trimEnd().lines()
    val width = lines.size.toString().length
    return lines.withIndex().joinToString("\n") { (index, line) -> "${(index + 1).toString().padStart(width)}| $line".trimEnd() }
  }

  private fun check(request: ReplyRequest): String? {
    val check = request.check
    return when {
      check == null -> if (request.isSolved && request.task.kind != TaskKind.THEORY) "Passed some time ago: the task is solved." else null
      request.task.kind == TaskKind.CODE -> codeCheck(check, request)
      else -> questionCheck(check)
    }
  }

  private fun questionCheck(check: CheckSnapshot): String = buildString {
    val result = when (check.failure) {
      null -> "Passed: the answer is right, the task is solved."
      FailureKind.ENVIRONMENT -> "The check could not run. The learner's answer was not judged."
      else -> "Failed: the answer is wrong."
    }
    append(result)
    if (check.checkedAnswer != null) append("\n\nThe answer that was checked:\n").append(cut(check.checkedAnswer, MAX_OUTPUT))
    // For example `Wrong solution`: it says no more than the line above
    val comment = check.message.takeIf { it.isNotBlank() && !CheckUtils.isResultWithoutComment(it) } ?: return@buildString
    append("\n\nThe comment of the check:\n").append(cut(comment, MAX_OUTPUT))
  }

  private fun codeCheck(check: CheckSnapshot, request: ReplyRequest): String = buildString {
    val result = when (check.failure) {
      null -> "Passed: the task is solved."
      FailureKind.COMPILATION -> "Failed: the code does not compile, or it has a syntax error."
      FailureKind.EXCEPTION -> "Failed: the program stopped with an error."
      FailureKind.WRONG_ANSWER -> "Failed: the program works, but it gives a wrong result."
      FailureKind.TIMEOUT -> "Failed: the program ran for too long."
      FailureKind.MEMORY -> "Failed: the program took too much memory."
      FailureKind.ENVIRONMENT -> "The check could not run. The learner's code was not judged."
    }
    append(result)
    if (request.haveFilesChangedSinceCheck) append(" The learner has changed the code since then.")
    if (check.failure == null) return@buildString
    if (check.message.isNotBlank()) append("\n\nMessage:\n```\n").append(cut(check.message, MAX_OUTPUT)).append("\n```")
    if (check.expected != null && check.actual != null) {
      append("\n\nExpected:\n```\n").append(cut(check.expected, MAX_OUTPUT)).append("\n```")
      if (check.actual.isBlank()) append("\n\nActual: the program printed nothing.")
      else append("\n\nActual:\n```\n").append(cut(check.actual, MAX_OUTPUT)).append("\n```")
    }
    if (check.details.isNotBlank() && check.details != check.message) {
      append("\n\nDetails:\n```\n").append(cut(check.details, MAX_OUTPUT)).append("\n```")
    }
    check.errorLocation?.let { append("\n\nThe error points at `").append(it.file).append(":").append(it.line).append("`.") }
  }

  private fun conversation(request: ReplyRequest): String {
    val turns = request.conversation.filter { it.text.isNotBlank() }.takeLast(MAX_TURNS)
    if (turns.isEmpty()) return "Nothing has been said yet."
    return turns.joinToString("\n\n") { turn ->
      val author = when {
        turn.isLearner && turn.pressed != null -> "The learner pressed the button"
        turn.isLearner -> "The learner typed"
        turn.hintLevel != null -> "You (hint ${turn.hintLevel})"
        else -> "You"
      }
      "$author: ${turn.text}"
    }
  }

  private fun cut(text: String, limit: Int): String =
    if (text.length <= limit) text else text.take(limit).substringBeforeLast('\n') + "\n[the rest is left out]"
}
