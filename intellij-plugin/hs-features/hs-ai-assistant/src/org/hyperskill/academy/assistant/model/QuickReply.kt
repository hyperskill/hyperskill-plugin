package org.hyperskill.academy.assistant.model

import org.hyperskill.academy.assistant.messages.EduAssistantBundle

/**
 * What the learner can say with one click.
 */
internal enum class QuickReply(private val textKey: String) {
  TASK_IS_UNCLEAR("reply.task.is.unclear"),
  WHERE_TO_START("reply.where.to.start"),
  CODE_DOES_NOT_WORK("reply.code.does.not.work"),
  HINT("reply.hint"),
  NEXT_HINT("reply.next.hint"),
  EXPLAIN_ERROR("reply.explain.error"),
  WALK_ME_THROUGH("reply.walk.me.through"),
  AGREE_TO_WALKTHROUGH("reply.agree.to.walkthrough"),
  NOT_NOW("reply.not.now"),
  NEXT_STEP("reply.next.step"),
  SKIP_QUESTION("reply.skip.question"),
  NEXT_STAGE("reply.next.stage");

  val text: String get() = EduAssistantBundle.message(textKey)
}
