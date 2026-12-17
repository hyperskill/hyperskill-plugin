package org.hyperskill.academy.assistant.backend

import kotlinx.coroutines.delay
import org.hyperskill.academy.assistant.context.CheckSnapshot
import org.hyperskill.academy.assistant.context.FailureKind
import org.hyperskill.academy.assistant.messages.EduAssistantBundle.message
import org.hyperskill.academy.assistant.model.HintLadder
import org.hyperskill.academy.assistant.model.Step
import org.hyperskill.academy.assistant.model.TaskKind
import org.hyperskill.academy.learning.checker.CheckUtils
import org.hyperskill.academy.learning.isUnitTestMode

/**
 * Replies without a model. They are made of the result of the check, so they fit any task, but they know nothing about
 * the code, the question or the theory. This is what the assistant falls back to, and what the tests run on.
 */
internal class PreparedBackend : AssistantBackend {
  override suspend fun reply(request: ReplyRequest, onText: (String) -> Unit): String {
    val text = PreparedReplies.text(request)
    if (!isUnitTestMode) {
      // The text comes in pieces, as from a live model
      delay(500)
      for (match in WORD.findAll(text)) {
        onText(text.substring(0, match.range.last + 1))
        delay(25)
      }
    }
    return text
  }

  companion object {
    private val WORD = Regex("""\S+\s*""")
  }
}

internal object PreparedReplies {
  fun text(request: ReplyRequest): String = when (request.task.kind) {
    TaskKind.CODE -> code(request)
    TaskKind.QUESTION -> question(request)
    TaskKind.THEORY -> theory(request.step)
  }

  private fun code(request: ReplyRequest): String = when (val step = request.step) {
    is Step.ExplainFailure -> explainFailure(request)
    is Step.ExplainError -> explainError(request.check)
    is Step.Hint -> hint(request, step.level)
    is Step.ExplainTask -> message("prepared.task")
    is Step.AskQuestion -> message("prepared.solved")
    is Step.Answer, Step.ShowExample -> message("prepared.answer")
    is Step.Walkthrough -> message("prepared.walkthrough")
  }

  /**
   * What the learner gets when a reply of the model was held back twice, see [ReplyGuard]. The step is the one the reply turned
   * out to be. `null` where a prepared text would claim that there is no model, or would say nothing of what was asked: then the
   * learner is told that the reply was held back.
   */
  fun insteadOfHeldBack(request: ReplyRequest, step: Step): String? = when (step) {
    is Step.Hint -> when {
      request.task.kind == TaskKind.THEORY -> null
      step.level >= HintLadder.LAST_LEVEL ->
        if (request.task.kind == TaskKind.QUESTION) message("guard.question.hint.4") else message("guard.hint.4")
      request.task.kind == TaskKind.QUESTION -> questionHint(step.level)
      else -> hint(request, step.level)
    }
    is Step.ExplainFailure, Step.ExplainError, Step.ExplainTask, Step.AskQuestion -> text(request)
    is Step.Answer, Step.ShowExample, is Step.Walkthrough -> null
  }

  private fun question(request: ReplyRequest): String = when (val step = request.step) {
    is Step.ExplainFailure, Step.ExplainError -> questionFailure(request)
    is Step.ExplainTask -> message("prepared.question")
    is Step.Hint -> questionHint(step.level)
    is Step.AskQuestion -> message("prepared.question.solved")
    is Step.Answer, Step.ShowExample -> message("prepared.answer")
    is Step.Walkthrough -> message("prepared.walkthrough")
  }

  private fun questionHint(level: Int): String = when (level) {
    1 -> message("prepared.question.hint.1")
    2 -> message("prepared.question.hint.2")
    3 -> message("prepared.question.hint.3")
    else -> message("prepared.question.hint.4")
  }

  private fun questionFailure(request: ReplyRequest): String {
    val check = request.check ?: return message("prepared.answer")
    if (check.failure == FailureKind.ENVIRONMENT) return message("prepared.question.failed.environment", check.title.ifEmpty { "-" })
    val comment = check.message.takeIf { it.isNotBlank() && !CheckUtils.isResultWithoutComment(it) }
    val happened = if (comment == null) message("prepared.question.failed") else message("prepared.question.failed.comment", comment)
    return if (request.isWalkthrough) happened else "$happened\n\n${message("prepared.offer")}"
  }

  private fun theory(step: Step): String = when (step) {
    is Step.ShowExample -> message("prepared.theory.example")
    is Step.AskQuestion -> message("prepared.theory.question")
    is Step.Answer -> message("prepared.answer.theory")
    else -> message("prepared.theory")
  }

  private fun explainFailure(request: ReplyRequest): String {
    val check = request.check ?: return message("prepared.answer")
    val happened = when (check.failure) {
      FailureKind.ENVIRONMENT -> return message("prepared.failed.environment", check.title.ifEmpty { "-" })
      FailureKind.COMPILATION -> {
        val location = check.errorLocation ?: return message("prepared.failed.compilation")
        return "@line ${location.file}:${location.line}\n" + message("prepared.failed.compilation.at", location.line)
      }
      FailureKind.EXCEPTION -> {
        val errorName = check.errorName
        if (errorName == null) message("prepared.failed.feedback", check.title) else message("prepared.failed.exception", errorName)
      }
      FailureKind.TIMEOUT -> message("prepared.failed.timeout")
      FailureKind.MEMORY -> message("prepared.failed.memory")
      else -> wrongAnswer(check)
    }
    return if (request.isWalkthrough) happened else "$happened\n\n${message("prepared.offer")}"
  }

  private fun wrongAnswer(check: CheckSnapshot): String {
    val expected = check.expected?.trimEnd()?.lines()
    val actual = check.actual?.trimEnd()?.lines()
    if (expected == null || actual == null) {
      val feedback = feedback(check)
      return if (feedback.isEmpty()) message("prepared.failed.wrong.answer") else message("prepared.failed.feedback", feedback)
    }
    if (check.actual.isBlank()) return message("prepared.failed.no.output")
    if (expected.size == 1 && actual.size == 1) return message("prepared.failed.diff", expected.single(), actual.single())
    val line = expected.indices.firstOrNull { expected[it] != actual.getOrNull(it) } ?: return message("prepared.failed.extra.output")
    return message("prepared.failed.diff.line", line + 1, expected[line], actual.getOrNull(line).orEmpty())
  }

  /** The tests of a project stage say what is wrong in a paragraph of its own, after `Wrong answer in test #1`. */
  private fun feedback(check: CheckSnapshot): String = check.message.substringBefore("Please find below")
    .split(Regex("""\n\s*\n"""))
    .map { it.trim().replace('\n', ' ') }
    .firstOrNull { it.isNotEmpty() && !it.startsWith("Wrong answer in test") }
    .orEmpty()

  private fun explainError(check: CheckSnapshot?): String {
    val errorName = check?.errorName
    return if (errorName != null) message("prepared.error.exception", errorName) else message("prepared.error", check?.title.orEmpty())
  }

  private fun hint(request: ReplyRequest, level: Int): String {
    val location = request.check?.errorLocation
    val hasOutput = request.check?.expected != null
    val text = when (level) {
      1 -> when {
        location != null -> message("prepared.hint.1.at", location.line)
        hasOutput -> message("prepared.hint.1.output")
        else -> message("prepared.hint.1")
      }
      2 -> {
        val topics = request.task.topics
        if (topics.isEmpty()) message("prepared.hint.2") else message("prepared.hint.2.topics", topics.joinToString(", "))
      }
      3 -> if (location != null) message("prepared.hint.3.at", location.line) else message("prepared.hint.3")
      else -> message("prepared.hint.4")
    }
    return if (location != null && level != 2 && level != 4) "@line ${location.file}:${location.line}\n$text" else text
  }
}
