package org.hyperskill.academy.assistant.backend

import com.intellij.openapi.util.Disposer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.hyperskill.academy.assistant.AssistantTestCase
import org.hyperskill.academy.assistant.agent.AgentOptions
import org.hyperskill.academy.assistant.agent.AgentType
import org.hyperskill.academy.assistant.agent.AgentsOfThisMachine
import org.hyperskill.academy.assistant.context.CheckSnapshot
import org.hyperskill.academy.assistant.context.PathCleaner
import org.hyperskill.academy.assistant.context.QuestionContext
import org.hyperskill.academy.assistant.context.TaskContext
import org.hyperskill.academy.assistant.model.Step
import org.hyperskill.academy.assistant.model.TaskKind
import org.hyperskill.academy.learning.courseFormat.CheckResult
import org.hyperskill.academy.learning.courseFormat.CheckStatus
import org.junit.Assume
import org.junit.Test

/**
 * Conversations for the rules of a tutor that come from `teach` and `socratic-tutor`: an answer to a hint that was a question, strict
 * grading of an answer to the assistant's own question, the question at the end of a message, a claim to find the flaw in, the
 * problem before the idea, and an earlier mistake of the assistant. The replies go to the output of the test for a person to read:
 * nothing here is asserted.
 *
 * Off by default and not in CI, every case is a request under the account of the person who runs it:
 * ```
 * ./gradlew :intellij-plugin:hs-features:hs-ai-assistant:test --tests "*TutorRulesLiveTest*" -PassistantLive=claude
 * ```
 * `-PassistantLiveCases=<part of a name>;<part of a name>` runs only these cases. A hint, the question after a solved task and the
 * theory in simpler words are asked three times, since they vary the most.
 */
class TutorRulesLiveTest : AssistantTestCase() {
  @Test
  fun `test the rules of a tutor through a live agent`() {
    val agentId = System.getProperty(AGENT_PROPERTY)
    Assume.assumeTrue("Off by default: -PassistantLive=claude turns it on", !agentId.isNullOrBlank())
    val type = AgentType.byId(agentId) ?: error("No agent $agentId")
    val program = AgentsOfThisMachine.find(type, null) ?: error("${type.title} is not found on this machine")
    val agent = AgentBackend(type.createAgent(program, AgentOptions(PromptBuilder.rules, type.defaultModel, EFFORT)))
    Disposer.register(testRootDisposable, agent)

    val report = StringBuilder()
    val words = mutableListOf<Int>()
    @Suppress("RAW_RUN_BLOCKING")
    runBlocking(Dispatchers.IO) {
      val only = System.getProperty(CASES_PROPERTY)?.split(';')?.map { it.trim() }?.filter { it.isNotEmpty() }
      for ((name, request) in cases().filter { (name) -> only == null || only.any { it in name } }) {
        report.append("== $name: ${request.task.kind}, ${request.step}, ${request.hintLevel} hints before\n")
        request.conversation.forEach { report.append(if (it.isLearner) "learner: " else "assistant: ").append(it.text).append('\n') }
        repeat(if (request.step == Step.AskQuestion || request.step is Step.Hint || request.step == Step.ExplainTask) 3 else 1) {
          val reply = agent.reply(request) {}.trim()
          words += TestRequests.wordsOf(reply)
          report.append("reply (${words.last()} words): ").append(reply).append("\n")
        }
        report.append('\n')
      }
    }
    report.append("== Summary\n").append(TestRequests.lengthSummary(words)).append('\n')
    println(report)
  }

  private fun cases(): List<Pair<String, ReplyRequest>> = listOf(
    "a wrong answer to the leading question" to code(
      Step.Answer, hintLevel = 1,
      turns = listOf("What does `average` return when the list is empty?" to false, "It returns 0" to true)
    ),
    "a right answer to the leading question" to code(
      Step.Answer, hintLevel = 1,
      turns = listOf(
        "What does `average` return when the list is empty?" to false,
        "It divides by len(numbers), and that is 0, so it fails" to true
      )
    ),
    "a wrong answer to the leading question on a question" to question(
      Step.Answer, hintLevel = 1,
      turns = listOf("Which type do `7` and `2` have in this code?" to false, "float" to true)
    ),
    "the idea in words" to code(Step.Hint(2), hintLevel = 1),
    "a vague answer to the question after a solved task" to code(
      Step.Answer, solved = true,
      turns = listOf("Check passed. Why does `average` check `if not numbers` before it divides?" to false, "to avoid errors" to true)
    ),
    "a full answer to the question after a solved task" to code(
      Step.Answer, solved = true,
      turns = listOf(
        "Check passed. Why does `average` check `if not numbers` before it divides?" to false,
        "len([]) is 0 and dividing by zero raises ZeroDivisionError, so for an empty list it returns 0 before the division" to true
      )
    ),
    "the question after a solved task" to code(Step.AskQuestion, solved = true),
    "theory in simpler words" to theory(Step.ExplainTask),
    "an earlier mistake of the assistant" to theory(
      Step.Answer,
      turns = listOf("In Python `7 // 2` gives `3.5`." to false, "But I ran it and got 3. Why?" to true)
    )
  )

  private fun code(
    step: Step, hintLevel: Int = 0, solved: Boolean = false, turns: List<Pair<String, Boolean>> = emptyList()
  ): ReplyRequest {
    val files = mapOf("main.py" to if (solved) SOLVED else UNSOLVED)
    val task = context(TaskKind.CODE, solved, AVERAGE, files, question = null)
    val check = if (solved) null else CheckSnapshot.of(AssistantTestCase.exception, files, PathCleaner(null, null))
    return ReplyRequest(task, check, step, turnsOf(turns, hintLevel), hintLevel, isWalkthrough = false)
  }

  private fun question(step: Step, hintLevel: Int, turns: List<Pair<String, Boolean>>): ReplyRequest {
    val task = context(TaskKind.QUESTION, false, "What does `print(7 // 2)` print?", emptyMap(), QuestionContext(OPTIONS, "3.5"))
    val check = CheckSnapshot.ofQuestion(CheckResult(CheckStatus.Failed, "Wrong answer"), "3.5")
    return ReplyRequest(task, check, step, turnsOf(turns, hintLevel), hintLevel, isWalkthrough = false)
  }

  private fun theory(step: Step, turns: List<Pair<String, Boolean>> = emptyList()): ReplyRequest =
    ReplyRequest(context(TaskKind.THEORY, false, DIVISION, emptyMap(), null), null, step, turnsOf(turns, 0), 0, isWalkthrough = false)

  /** The assistant's turn before the learner's one is the hint [hintLevel], when there is one. */
  private fun turnsOf(turns: List<Pair<String, Boolean>>, hintLevel: Int): List<ReplyRequest.Turn> = turns.map { (text, isLearner) ->
    ReplyRequest.Turn(isLearner, text, null, if (!isLearner && hintLevel > 0) hintLevel else null)
  }

  private fun context(kind: TaskKind, solved: Boolean, statement: String, files: Map<String, String>, question: QuestionContext?) =
    TaskContext(
      kind = kind,
      isSolved = solved,
      program = "Python Core",
      language = "Python",
      place = TaskContext.Place("Stage 1 of 3", "Average"),
      stages = emptyList(),
      topics = emptyList(),
      theory = null,
      statement = statement,
      question = question,
      files = files,
      openFile = files.keys.firstOrNull()
    )

  companion object {
    private const val AGENT_PROPERTY = "hyperskill.assistant.live"
    private const val CASES_PROPERTY = "hyperskill.assistant.live.cases"
    private const val EFFORT = "low"

    private val AVERAGE = TestRequests.AVERAGE

    private val UNSOLVED = AssistantTestCase.CODE

    private val SOLVED = """
      def average(numbers):
          if not numbers:
              return 0
          return sum(numbers) / len(numbers)
    """.trimIndent()

    private const val OPTIONS = "3.5\n3\n4\n3.0"

    private val DIVISION = """
      ## Integer division

      The operator `//` divides two numbers and drops the fractional part: `7 // 2` is `3`. The operator `%` gives what is left
      after the division: `7 % 2` is `1`. Together they answer "how many whole times" and "how much is left".
    """.trimIndent()
  }
}
