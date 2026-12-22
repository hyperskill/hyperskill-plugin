package org.hyperskill.academy.assistant

import com.intellij.openapi.diagnostic.logger
import org.hyperskill.academy.assistant.backend.HoldReason
import org.hyperskill.academy.assistant.model.Step
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.stepik.hyperskill.metrics.HyperskillMetricsService
import org.jetbrains.annotations.NonNls

/**
 * What happened in the assistant, the target of the event `assistant`, see `documentation/PluginMetrics.md`.
 */
internal enum class AssistantEvent(@NonNls val code: String) {
  /** The window of the assistant has been shown. */
  OPENED("opened"),

  /** The learner has typed a message. An answer to the assistant's question is a message too. */
  MESSAGE("message"),

  /** A reply of the assistant has been shown. */
  REPLY("reply"),

  /** The check of a reply for code has held it back, see [org.hyperskill.academy.assistant.backend.ReplyGuard]. */
  HELD_BACK("held_back"),

  /** The agent has given no reply. */
  FAILED("failed"),

  /** The learner has agreed to go through the solution, so the task will be marked as solved with help. */
  WALKTHROUGH_STARTED("walkthrough_started"),

  /** The check has passed after a walkthrough. */
  SOLVED_WITH_HELP("solved_with_help"),

  /** The learner has typed an answer to the question that the assistant asked after a solved task or on theory. */
  QUESTION_ANSWERED("question_answered"),

  /** The learner has skipped that question. */
  QUESTION_SKIPPED("question_skipped")
}

/**
 * Reports what the learner does in the assistant and how it replies, as the events of Hyperskill. Only what happened and how
 * long it took: never the text of a message or of a reply, and never the learner's code. The events wait in the queue until
 * the learner is logged in to Hyperskill.
 */
internal object AssistantMetrics {
  private val LOG = logger<AssistantMetrics>()

  /** The agent of the replies that are written by hand. */
  @NonNls
  const val PREPARED: String = "prepared"

  /** The plugin has shown the window by itself, once, when the learner first opened a project with the assistant. */
  @NonNls
  const val FIRST_START: String = "first_start"

  /** The reply of the agent was held back, and the learner got a prepared reply or a line that says so. */
  @NonNls
  const val HELD_BACK_REASON: String = "held_back"

  /** The live agent has failed, and the learner got a prepared reply instead. */
  @NonNls
  const val PREPARED_INSTEAD: String = "prepared_instead"

  /** The learner got no reply at all. */
  @NonNls
  const val NO_REPLY: String = "no_reply"

  fun opened(task: Task?, isFirstStart: Boolean) {
    record(task, AssistantEvent.OPENED, source = FIRST_START.takeIf { isFirstStart })
  }

  fun record(task: Task?, event: AssistantEvent) {
    record(task, event, source = null)
  }

  /**
   * @param step what the reply is. `null` for the line that says that the reply was held back
   * @param asked what the plugin asked for, the kind of the reply when it was held back
   * @param isHeldBack the learner got a text of the plugin instead of the reply of the agent
   * @param durationMs from the request to the whole reply, the check of the reply included
   */
  fun replyShown(task: Task, step: Step?, asked: Step, agent: String?, isHeldBack: Boolean, durationMs: Long) {
    val shown = step ?: asked
    record(
      task, AssistantEvent.REPLY, reply = codeOf(shown), hintLevel = (shown as? Step.Hint)?.level, agent = agent,
      reason = HELD_BACK_REASON.takeIf { isHeldBack }, durationMs = durationMs
    )
  }

  fun heldBack(task: Task, step: Step, agent: String?, reason: HoldReason) {
    val hintLevel = (step as? Step.Hint)?.level
    record(task, AssistantEvent.HELD_BACK, reply = codeOf(step), hintLevel = hintLevel, agent = agent, reason = reason.code)
  }

  /** @param reason [PREPARED_INSTEAD] or [NO_REPLY] */
  fun failed(task: Task, agent: String?, reason: String) {
    record(task, AssistantEvent.FAILED, agent = agent, reason = reason)
  }

  @NonNls
  fun codeOf(step: Step): String = when (step) {
    Step.ExplainFailure -> "explain_failure"
    Step.ExplainError -> "explain_error"
    Step.ExplainTask -> "explain_task"
    Step.ShowExample -> "show_example"
    is Step.Hint -> "hint"
    Step.Answer -> "answer"
    Step.AskQuestion -> "question"
    is Step.Walkthrough -> "walkthrough"
  }

  private fun record(
    task: Task?,
    event: AssistantEvent,
    reply: String? = null,
    hintLevel: Int? = null,
    agent: String? = null,
    reason: String? = null,
    durationMs: Long? = null,
    source: String? = null
  ) {
    // Statistics must never break the assistant
    try {
      HyperskillMetricsService.getInstance().assistantUsed(task, event.code, reply, hintLevel, agent, reason, durationMs, source)
    }
    catch (e: Exception) {
      LOG.warn("Failed to record ${event.code}", e)
    }
  }
}
