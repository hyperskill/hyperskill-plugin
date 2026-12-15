package org.hyperskill.academy.assistant.backend

import kotlinx.coroutines.delay
import org.hyperskill.academy.assistant.context.CheckSnapshot
import org.hyperskill.academy.assistant.context.FailureKind
import org.hyperskill.academy.assistant.messages.EduAssistantBundle.message
import org.hyperskill.academy.assistant.model.Step
import org.hyperskill.academy.learning.isUnitTestMode

/**
 * Replies without a model. They are made of the result of the check, so they fit any task, but they know nothing about
 * the code. This is what the assistant falls back to, and what the tests run on.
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
  fun text(request: ReplyRequest): String = when (val step = request.step) {
    is Step.ExplainFailure -> explainFailure(request)
    is Step.ExplainError -> explainError(request.check)
    is Step.Hint -> hint(request, step.level)
    is Step.ExplainTask -> message("prepared.task")
    is Step.AskAboutSolution -> message("prepared.solved")
    is Step.Answer -> message("prepared.answer")
    is Step.Walkthrough -> message("prepared.walkthrough")
  }

  private fun explainFailure(request: ReplyRequest): String {
    val check = request.check ?: return message("prepared.answer")
    val happened = when (check.failure) {
      FailureKind.ENVIRONMENT -> return message("prepared.failed.environment", check.title.ifEmpty { "-" })
      FailureKind.COMPILATION -> {
        val location = check.errorLocation ?: return message("prepared.failed.compilation")
        return "@line ${location.file}:${location.line}\n" + message("prepared.failed.compilation.at", location.line)
      }
      FailureKind.EXCEPTION -> message("prepared.failed.exception", check.errorName ?: check.title)
      FailureKind.TIMEOUT -> message("prepared.failed.timeout")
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
