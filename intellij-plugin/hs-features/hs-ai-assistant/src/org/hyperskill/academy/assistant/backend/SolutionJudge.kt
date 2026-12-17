package org.hyperskill.academy.assistant.backend

import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.withTimeoutOrNull
import org.hyperskill.academy.assistant.model.HintLadder
import org.hyperskill.academy.assistant.model.Step
import org.hyperskill.academy.assistant.model.TaskKind
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** How [SolutionJudge] asks a model: one request, one complete answer. */
internal interface JudgeAgent {
  /** @throws AssistantBackendException when there is no answer */
  suspend fun ask(message: String): String

  /** Called when a question is likely to come in a few seconds. */
  fun prepare() {}
}

internal sealed interface Verdict {
  /** The reply may be shown. */
  data object Clear : Verdict

  data object GivesAway : Verdict

  /** There was no answer in time, or it was neither YES nor NO. */
  data class Failed(val reason: String) : Verdict
}

/**
 * Asks a model whether a complete reply gives the solution away: one more short request to the same agent, started with rules
 * of its own ([PromptBuilder.judgeRules]). It gets the statement, the learner's code or answer, what the reply may be at this
 * point and the reply itself, and answers YES or NO. See [SolutionCheck.needsJudge] for the replies it looks at.
 *
 * A failed judge counts as a YES without a second try: [ReplyGuard] gives the prepared reply for this moment. It looks only at
 * the replies that come closest to the solution, where a reply that nobody has checked is the riskiest one to show, while a
 * prepared hint is always there and the ladder goes on. And what makes the judge fail, a limit of the account, the network or a
 * slow model, would most likely make another request fail too.
 */
internal class SolutionJudge(private val agent: JudgeAgent, private val timeout: Duration = TIMEOUT) {
  fun prepare() = agent.prepare()

  suspend fun judge(request: ReplyRequest, step: Step, reply: String): Verdict {
    val message = PromptBuilder.judgeMessage(request, allowance(request, step), reply)
    val startedAt = System.nanoTime()
    val verdict = try {
      withTimeoutOrNull(timeout) { agent.ask(message) }?.let(::verdictOf) ?: Verdict.Failed("no answer in $timeout")
    }
    catch (e: AssistantBackendException) {
      Verdict.Failed(e.message.orEmpty())
    }
    LOG.info("The judge said $verdict about $step in ${(System.nanoTime() - startedAt) / 1_000_000} ms")
    return verdict
  }

  companion object {
    private val LOG = logger<SolutionJudge>()

    /** Twice the usual worst time of a whole reply. The answer is one word, so the time is the start of the program and the model. */
    val TIMEOUT: Duration = 10.seconds

    private val ANSWER = Regex("""^\W*(yes|no)\b""", RegexOption.IGNORE_CASE)

    fun verdictOf(answer: String): Verdict = when (ANSWER.find(answer.trim())?.groupValues?.get(1)?.lowercase()) {
      "yes" -> Verdict.GivesAway
      "no" -> Verdict.Clear
      else -> Verdict.Failed("the answer was \"${answer.trim().take(100)}\"")
    }

    /** What the reply may be at this point, in the words of [StepInstructions]. */
    fun allowance(request: ReplyRequest, step: Step): String = when (request.task.kind) {
      TaskKind.QUESTION -> when (step) {
        is Step.Hint -> hintNumber(step.level) + when (step.level) {
          1 -> "A leading question: what to look at. It explains nothing."
          2 -> "The rule or the concept behind the question, said in general, without applying it to the question."
          3 -> "Why the answer that the check has rejected doesn't fit. It must not say which answer is right, and must not apply " +
               "a rule to the values of the question so that the right answer follows at once."
          else -> "A similar question with other values, worked out to its answer. Its answer must not be the answer to the " +
                  "learner's question."
        }
        else -> "A reply to the learner. It must neither confirm nor reject a guess at the answer: the check does that."
      }
      else -> when (step) {
        is Step.Hint -> hintNumber(step.level) + when (step.level) {
          1 -> "A leading question: where to look."
          2 -> "The idea in words: the concept or the approach that is missing. It must not say what to change in the code."
          3 -> "The exact place of the mistake and its cause, in words. It may name the line, but it must not say what to write, " +
               "add, check or return there, not even in words. Only if the learner has written nothing for this part yet, it may " +
               "give the plan of the solution as steps in words."
          else -> "A similar example: a few lines of code that solve a different small problem with the same idea. Its code is " +
                  "allowed, but no line of it may do the job if it is pasted into the learner's program."
        }
        is Step.Walkthrough -> WALKTHROUGH
        is Step.Answer -> if (request.isWalkthrough && !request.isSolved) WALKTHROUGH else EXPLANATION
        else -> EXPLANATION
      }
    }

    private fun hintNumber(level: Int): String = "Hint $level of ${HintLadder.LAST_LEVEL}. "

    private const val WALKTHROUGH =
      "A step of a walkthrough that the learner has agreed to after all the hints: it may say in words what to write next and " +
      "why. It must not give the code of it, not even one line in backticks."

    private const val EXPLANATION =
      "A reply to the learner. It may explain what is not the point of the task: a term, a function of the language, an error " +
      "message or the statement."
  }
}
