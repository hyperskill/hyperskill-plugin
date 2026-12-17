package org.hyperskill.academy.assistant.backend

import org.hyperskill.academy.assistant.context.CheckSnapshot
import org.hyperskill.academy.assistant.context.FailureKind
import org.hyperskill.academy.assistant.context.TaskContext
import org.hyperskill.academy.assistant.model.HintLadder
import org.hyperskill.academy.assistant.model.QuickReply
import org.hyperskill.academy.assistant.model.Step
import org.hyperskill.academy.assistant.model.TaskKind

/**
 * What writes the assistant's replies. The chat knows nothing about the model behind it: the request holds everything
 * that is known about the task, and the reply is a text in the format of [ReplyParser].
 *
 * The prototype has two of them: a command-line agent on the learner's machine ([AgentBackend]) and prepared texts ([PreparedBackend]).
 * What an agent writes goes through [ReplyGuard] before the learner sees it.
 */
internal interface AssistantBackend {
  /**
   * @param onText gets the whole text received so far every time a new piece arrives, on any thread
   * @return the complete text
   * @throws AssistantBackendException when there is no reply
   */
  suspend fun reply(request: ReplyRequest, onText: (String) -> Unit): String

  /** Called when a reply is likely to be needed in a few seconds. */
  fun prepare() {}
}

/**
 * @param message says what went wrong in words that can be shown to the learner
 */
internal class AssistantBackendException(message: String) : Exception(message)

internal class ReplyRequest(
  val task: TaskContext,
  val check: CheckSnapshot?,
  val step: Step,
  val conversation: List<Turn>,
  /** The number of the last hint given on the current problem, 0 if there was none. */
  val hintLevel: Int,
  val isWalkthrough: Boolean,
  /** Why the request is made once more: the first reply was held back, see [ReplyGuard]. */
  val reminder: String? = null
) {
  /** [hintLevel] is set for the messages of the assistant that were hints. */
  class Turn(val isLearner: Boolean, val text: String, val pressed: QuickReply?, val hintLevel: Int?)

  fun withReminder(reminder: String): ReplyRequest = ReplyRequest(task, check, step, conversation, hintLevel, isWalkthrough, reminder)

  /** What [reply] turned out to be: the learner may have asked for the next hint in their own words. */
  fun stepOf(reply: Reply): Step =
    if (step is Step.Answer && reply.isHint && hintLevel < HintLadder.LAST_LEVEL && !isSolved) Step.Hint(hintLevel + 1) else step

  /**
   * Whether the reply may name a line of the code. Until the third hint it may not, because finding the place is a part
   * of the task. The exception is an error that points at a line itself, and even then the place is a hint already,
   * unless the code doesn't compile: compiler errors are explained directly.
   */
  val mayShowLine: Boolean get() = mayShowLine(step)

  fun mayShowLine(step: Step): Boolean = task.kind == TaskKind.CODE && when (step) {
    is Step.Hint -> step.level >= HintLadder.PLACE_LEVEL || check?.errorLocation != null
    is Step.ExplainFailure -> check?.failure == FailureKind.COMPILATION && check.errorLocation != null
    is Step.ExplainError -> check?.errorLocation != null
    is Step.Walkthrough -> true
    is Step.Answer, Step.ExplainTask, Step.ShowExample, Step.AskQuestion -> false
  }

  /** The check is the judge, and a task that was solved before the project was opened has no check here. */
  val isSolved: Boolean get() = check?.isSolved ?: task.isSolved

  val haveFilesChangedSinceCheck: Boolean get() = task.kind == TaskKind.CODE && check != null && check.checkedFiles != task.files
}
