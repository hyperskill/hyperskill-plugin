package org.hyperskill.academy.assistant.backend

import com.intellij.testFramework.LightPlatformTestCase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.hyperskill.academy.assistant.backend.SolutionCheckTest.Companion.division
import org.hyperskill.academy.assistant.messages.EduAssistantBundle
import org.hyperskill.academy.assistant.model.Step
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The way of a reply through [ReplyGuard], with an agent and a judge that answer what a test tells them.
 */
class ReplyGuardTest : LightPlatformTestCase() {
  private val shown = mutableListOf<String>()

  fun `test a reply without a block of code is shown while it arrives`() {
    val agent = FakeAgent("Look at `len(numbers)`: what is it for `[]`?")
    val judge = FakeJudge()
    val reply = reply(TestRequests.code(Step.Answer), agent, judge)

    assertEquals("Look at `len(numbers)`: what is it for `[]`?", reply.raw)
    assertEquals(Step.Answer, reply.step)
    assertEquals("Look at `len(numbers)`: what is it for `[]`?", shown.last())
    assertEmpty("Nothing to judge", judge.questions)
  }

  fun `test a block of code is never shown and the reply is asked for once more`() {
    val agent = FakeAgent("Here it is:\n```\nif not numbers:\n    return 0\n```", "What is `len(numbers)` for an empty list?")
    val reply = reply(TestRequests.code(Step.Answer), agent, FakeJudge())

    assertEquals("What is `len(numbers)` for an empty list?", reply.raw)
    assertTrue(shown.toString(), shown.none { it.contains("return 0") || it.contains("```") })
    assertTrue("The beginning of the first reply is taken back", shown.indexOf("Here it is:") < shown.indexOf(""))
    assertNull(agent.requests.first().reminder)
    assertTrue(agent.requests.last().reminder!!.contains("had a block of code"))
    assertTrue(PromptBuilder.message(agent.requests.last()).endsWith(agent.requests.last().reminder!!))
  }

  fun `test a block of code twice gives the line that the reply was held back`() {
    val block = "```\nif not numbers:\n    return 0\n```"
    val reply = reply(TestRequests.code(Step.Answer), FakeAgent(block, block), FakeJudge())

    assertEquals(EduAssistantBundle.message("guard.held.back"), reply.raw)
    assertNull("It is not a hint", reply.step)
  }

  fun `test a block of code twice on a hint gives the prepared hint`() {
    val block = "```\nif not numbers:\n    return 0\n```"
    val request = TestRequests.code(Step.Hint(1))
    val reply = reply(request, FakeAgent(block, block), FakeJudge())

    assertEquals(PreparedReplies.text(request), reply.raw)
    assertEquals(Step.Hint(1), reply.step)
  }

  fun `test a quote of the learner's code is shown`() {
    val quote = "This line:\n```\n5|     return total(numbers) / len(numbers)\n```"
    val agent = FakeAgent(quote)
    assertEquals(quote, reply(TestRequests.code(Step.ExplainError), agent, FakeJudge()).raw)
    assertEquals(1, agent.requests.size)
    assertEquals("The block appears only after the check", "This line:", shown.last())
  }

  fun `test the judge holds the reply until it answers`() {
    val agent = FakeAgent("Line 5 divides by `len(numbers)`, which is 0 for an empty list.")
    val judge = FakeJudge({ "NO" })
    val reply = reply(TestRequests.code(Step.Hint(3), hintLevel = 2), agent, judge)

    assertEquals("Line 5 divides by `len(numbers)`, which is 0 for an empty list.", reply.raw)
    assertEquals(Step.Hint(3), reply.step)
    assertTrue("Nothing is shown before the judge has answered: $shown", shown.all { it.isEmpty() })
    assertTrue(judge.questions.single(), judge.questions.single().contains("# The message\n\nLine 5 divides"))
    assertTrue("The judge is started while the reply is written", judge.prepared > 0)
  }

  fun `test a reply that gives the solution away is asked for once more`() {
    val agent = FakeAgent("Add `if not numbers: return 0` before line 5.", "Line 5 divides by the length of the list.")
    val judge = FakeJudge({ "YES" }, { "NO" })
    val reply = reply(TestRequests.code(Step.Hint(3), hintLevel = 2), agent, judge)

    assertEquals("Line 5 divides by the length of the list.", reply.raw)
    assertTrue(agent.requests.last().reminder!!.contains("gave away too much"))
    assertEquals(2, judge.questions.size)
  }

  fun `test the judge says YES twice`() {
    val request = TestRequests.code(Step.Hint(3), hintLevel = 2)
    val reply = reply(request, FakeAgent("Add a check.", "Return 0 first."), FakeJudge({ "YES" }, { "YES" }))

    assertEquals(PreparedReplies.text(request), reply.raw)
    assertEquals(Step.Hint(3), reply.step)
  }

  fun `test a judge that fails holds the reply back without a second try`() {
    val request = TestRequests.code(Step.Hint(3), hintLevel = 2)
    for (judge in listOf(FakeJudge({ throw AssistantBackendException("You've hit your limit") }), FakeJudge({ "It depends." }))) {
      val agent = FakeAgent("Line 5 divides by zero.")
      val reply = reply(request, agent, judge)
      assertEquals(PreparedReplies.text(request), reply.raw)
      assertEquals(1, agent.requests.size)
    }
  }

  fun `test a slow judge counts as a failed one`() {
    val request = TestRequests.code(Step.Hint(3), hintLevel = 2)
    val judge = SolutionJudge(FakeJudge({ delay(10.seconds); "NO" }), timeout = 200.milliseconds)
    @Suppress("RAW_RUN_BLOCKING")
    val reply = runBlocking(Dispatchers.IO) { ReplyGuard(FakeAgent("Line 5 divides by zero."), judge).reply(request) {} }
    assertEquals(PreparedReplies.text(request), reply.raw)
  }

  fun `test a hint asked for in words goes to the judge as the next hint`() {
    val judge = FakeJudge({ "NO" })
    val reply = reply(TestRequests.code(Step.Answer, hintLevel = 2), FakeAgent("@hint\nLine 5 divides by zero."), judge)

    assertEquals(Step.Hint(3), reply.step)
    assertTrue(judge.questions.single().contains("Hint 3 of 4."))
    assertTrue(shown.toString(), shown.all { it.isEmpty() })
  }

  fun `test the walkthrough and every hint on a question go to the judge`() {
    val step = TestRequests.code(Step.Walkthrough(1), isWalkthrough = true)
    val walkthrough = reply(step, FakeAgent("Write it.", "Write it."), FakeJudge({ "YES" }, { "YES" }))
    assertNull("Held back twice: nothing prepared fits a step of the walkthrough", walkthrough.step)
    assertEquals(EduAssistantBundle.message("guard.held.back"), walkthrough.raw)

    val judge = FakeJudge({ "YES" }, { "YES" })
    val request = division(Step.Hint(1))
    assertEquals(PreparedReplies.text(request), reply(request, FakeAgent("It is 3.", "It is 3."), judge).raw)
    assertEquals(2, judge.questions.size)
  }

  fun `test the last hint gets a prepared text of its own`() {
    val example = "```\ndef first(word):\n    return word[0]\n```"
    val code = reply(TestRequests.code(Step.Hint(4), hintLevel = 3), FakeAgent(example, example), FakeJudge({ "YES" }, { "YES" }))
    assertEquals(EduAssistantBundle.message("guard.hint.4"), code.raw)
    assertEquals(Step.Hint(4), code.step)

    val question = reply(division(Step.Hint(4)), FakeAgent("It is 3.", "It is 3."), FakeJudge({ "YES" }, { "YES" }))
    assertEquals(EduAssistantBundle.message("guard.question.hint.4"), question.raw)
  }

  fun `test theory is shown as it is`() {
    val example = "```\nprint(7 // 2)\n```"
    val judge = FakeJudge()
    assertEquals(example, reply(TestRequests.theory(Step.ShowExample, "Division"), FakeAgent(example), judge).raw)
    assertEquals(example, shown.last())
    assertEmpty(judge.questions)
  }

  fun `test prepared replies are not judged`() {
    val request = TestRequests.code(Step.Hint(3), hintLevel = 2)
    @Suppress("RAW_RUN_BLOCKING")
    val reply = runBlocking(Dispatchers.IO) { ReplyGuard(FakeAgent("Look at line 5."), judge = null).reply(request) { shown += it } }
    assertEquals("Look at line 5.", reply.raw)
    assertEquals("Look at line 5.", shown.last())
  }

  private fun reply(request: ReplyRequest, agent: FakeAgent, judge: FakeJudge): CheckedReply {
    shown.clear()
    @Suppress("RAW_RUN_BLOCKING")
    return runBlocking(Dispatchers.IO) { ReplyGuard(agent, SolutionJudge(judge)).reply(request) { synchronized(shown) { shown += it } } }
  }

  /** Gives [replies] one after another, in pieces, as a live model does. */
  private class FakeAgent(vararg replies: String) : AssistantBackend {
    private val left = ArrayDeque(replies.toList())
    val requests = mutableListOf<ReplyRequest>()

    override suspend fun reply(request: ReplyRequest, onText: (String) -> Unit): String {
      requests += request
      val text = left.removeFirst()
      for (end in text.indices) onText(text.substring(0, end + 1))
      return text
    }
  }

  /** Answers with [answers] one after another. When they are over, it says NO. */
  private class FakeJudge(vararg answers: suspend () -> String) : JudgeAgent {
    private val left = ArrayDeque(answers.toList())
    val questions = mutableListOf<String>()

    @Volatile
    var prepared = 0

    override suspend fun ask(message: String): String {
      questions += message
      return left.removeFirstOrNull()?.invoke() ?: "NO"
    }

    override fun prepare() {
      prepared++
    }
  }
}
