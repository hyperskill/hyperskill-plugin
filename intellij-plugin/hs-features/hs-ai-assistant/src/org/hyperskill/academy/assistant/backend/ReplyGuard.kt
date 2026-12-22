package org.hyperskill.academy.assistant.backend

import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.hyperskill.academy.assistant.messages.EduAssistantBundle.message
import org.hyperskill.academy.assistant.model.Step
import org.jetbrains.annotations.NonNls

/**
 * A reply that may be shown.
 *
 * @param raw the reply with its commands, see [ReplyParser]
 * @param step what the reply is, see [ReplyRequest.stepOf]. `null` for the line that says that the reply was held back: it is
 * neither a hint nor a step of the walkthrough, so the learner can ask for the same once more
 * @param holds why the replies of the agent were held back, one reason for each of them
 * @param isHeldBack whether this is a text of the plugin instead of the last reply of the agent: a prepared reply or the line
 */
internal class CheckedReply(val raw: String, val step: Step?, val holds: List<Hold> = emptyList(), val isHeldBack: Boolean = false)

/** A reply that the learner didn't see: what it was, see [ReplyRequest.stepOf], and why it was held back. */
internal data class Hold(val step: Step, val reason: HoldReason)

internal enum class HoldReason(@NonNls val code: String) {
  /** The reply had a block of code that it may not have. */
  CODE_BLOCK("code_block"),

  /** The judge said that the reply gives the solution away. */
  GIVES_AWAY("gives_away"),

  /** The judge gave no verdict, so the reply couldn't be let through. */
  JUDGE_FAILED("judge_failed")
}

/**
 * Lets a reply through to the learner only after [SolutionCheck]. A reply that breaks a rule is not shown, and the model is asked
 * once more with a short reminder. When the second reply breaks a rule too, or the judge has failed, the learner gets the prepared
 * reply for this moment, or a line that says that the reply was held back.
 *
 * While a reply arrives, the learner sees it up to its first block of code, and nothing of a reply that goes to the judge: they
 * see that the assistant is thinking.
 *
 * @param judge `null` when there is nothing to judge: prepared replies are written by hand
 */
internal class ReplyGuard(private val backend: AssistantBackend, private val judge: SolutionJudge?) {
  /**
   * @param show gets what the learner may see of the reply so far. An empty text takes back what a held back reply has shown
   * @throws AssistantBackendException when there is no reply
   */
  suspend fun reply(request: ReplyRequest, show: (String) -> Unit): CheckedReply = coroutineScope {
    prepareJudge(request)
    var asked = request
    var step = request.step
    val holds = mutableListOf<Hold>()
    for (attempt in 1..ATTEMPTS) {
      if (attempt > 1) show("")
      val raw = backend.reply(asked) { show(SolutionCheck.visiblePart(request, it, isJudged = judge != null)) }
      val reply = ReplyParser.parse(raw, isComplete = true)
      step = request.stepOf(reply)
      val block = SolutionCheck.findBlock(request, step, reply.text)
      if (block != null) {
        LOG.info("A reply to $step was held back, it has a block of code: ${block.joinToString("\\n").take(200)}")
        holds += Hold(step, HoldReason.CODE_BLOCK)
        asked = request.withReminder(BLOCK_REMINDER)
        continue
      }
      if (judge == null || !SolutionCheck.needsJudge(request, step)) return@coroutineScope CheckedReply(raw, step, holds)
      when (val verdict = judge.judge(request, step, reply.text)) {
        Verdict.Clear -> return@coroutineScope CheckedReply(raw, step, holds)
        Verdict.GivesAway -> {
          LOG.info("A reply to $step was held back, it gives the solution away")
          holds += Hold(step, HoldReason.GIVES_AWAY)
          asked = request.withReminder(JUDGE_REMINDER)
          prepareJudge(request)
        }
        is Verdict.Failed -> {
          LOG.warn("A reply to $step was held back, the judge has failed: ${verdict.reason}")
          holds += Hold(step, HoldReason.JUDGE_FAILED)
          return@coroutineScope heldBack(request, step, holds)
        }
      }
    }
    heldBack(request, step, holds)
  }

  /** The judge is started while the reply is written, so it only has to answer. */
  private fun CoroutineScope.prepareJudge(request: ReplyRequest) {
    val judge = judge ?: return
    if (SolutionCheck.mayNeedJudge(request)) launch(Dispatchers.IO) { judge.prepare() }
  }

  private fun heldBack(request: ReplyRequest, step: Step, holds: List<Hold>): CheckedReply {
    val prepared = PreparedReplies.insteadOfHeldBack(request, step)
                   ?: return CheckedReply(message("guard.held.back"), null, holds, isHeldBack = true)
    return CheckedReply(prepared, step, holds, isHeldBack = true)
  }

  companion object {
    private val LOG = logger<ReplyGuard>()

    /** The first reply and one more. */
    private const val ATTEMPTS = 2

    private const val BLOCK_REMINDER =
      "Your first reply to this request had a block of code, so the learner didn't see it. Write the reply again without any block " +
      "of code. Don't mention the first reply."

    private const val JUDGE_REMINDER =
      "Your first reply to this request gave away too much of the solution, so the learner didn't see it. Write the reply again and " +
      "leave more of the work to the learner. Don't mention the first reply."
  }
}
