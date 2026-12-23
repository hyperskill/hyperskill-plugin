package org.hyperskill.academy.assistant.backend

import com.intellij.testFramework.LightPlatformTestCase
import org.hyperskill.academy.assistant.model.Step
import org.hyperskill.academy.learning.courseFormat.CheckResult
import org.hyperskill.academy.learning.courseFormat.CheckStatus

class SolutionCheckTest : LightPlatformTestCase() {

  fun `test a reply without a block of code may be shown`() {
    assertNull(block(TestRequests.code(Step.Answer), "Look at `len(numbers)`: what is it for `[]`?"))
  }

  fun `test a block of new code is held back on a code problem and on a question`() {
    val reply = "Here it is:\n\n```python\nif not numbers:\n    return 0\n```\n\nTry it."
    assertEquals(listOf("if not numbers:", "    return 0"), block(TestRequests.code(Step.Answer), reply))
    for (step in listOf(Step.ExplainFailure, Step.Hint(1), Step.Hint(3), Step.Walkthrough(1), Step.AskQuestion)) {
      assertNotNull("$step", block(TestRequests.code(step), reply))
    }
    assertNotNull(block(division(Step.Answer), "```\n7 // 2 == 3\n```"))
  }

  fun `test theory has nothing to hold back`() {
    assertNull(block(TestRequests.theory(Step.ShowExample, "Division `//` rounds down."), "```\nprint(7 // 2)\n```"))
  }

  fun `test the example of the last hint may be a block`() {
    val example = "```\nif not word:\n    return \"\"\n```"
    assertNull(block(TestRequests.code(Step.Hint(4), hintLevel = 3), example))
    assertNull("A hint asked for in words", block(TestRequests.code(Step.Answer, hintLevel = 3), "@hint\n$example"))
    assertNotNull("Not a hint", block(TestRequests.code(Step.Answer, hintLevel = 3), example))
    assertNull(block(division(Step.Hint(4)), "```\nprint(25 // 4)\n```"))
  }

  fun `test a quote of the learner's code may be a block`() {
    val request = TestRequests.code(Step.Answer)
    assertNull("With the numbers of the request", block(request, "This line:\n```\n5|     return total(numbers) / len(numbers)\n```"))
    assertNull("Other spaces", block(request, "```\ndef average(numbers):\n  return total(numbers)  /  len(numbers)\n```"))
    assertNull("Something left out", block(request, "```\ndef total(numbers):\n    ...\ndef average(numbers):\n```"))
  }

  fun `test a quote of the statement, the check and the learner's words may be a block`() {
    val request = TestRequests.code(Step.Answer, typed = listOf("is this right?\n```\nx = len(numbers)\n```"))
    assertNull(block(request, "```\naverage([5, 7])  # 6.0\naverage([])      # 0\n```"))
    assertNull(block(request, "```\nZeroDivisionError: division by zero\n```"))
    assertNull(block(request, "```\nx = len(numbers)\n```"))
  }

  fun `test lines of the learner's code in another order are not a quote`() {
    val request = TestRequests.code(Step.Answer)
    assertNotNull(block(request, "```\ndef average(numbers):\ndef total(numbers):\n```"))
    assertNotNull("A line left out without saying so", block(request, "```\ndef total(numbers):\ndef average(numbers):\n```"))
    assertNotNull("A changed line", block(request, "```\n    return total(numbers) / max(len(numbers), 1)\n```"))
    assertNotNull("A line that is in none of the texts", block(request, "```\nreturn 0\n```"))

    val said = listOf(ReplyRequest.Turn(isLearner = false, "```\nreturn 0\n```", null, hintLevel = 4))
    val afterExample = ReplyRequest(request.task, request.check, Step.Answer, said, hintLevel = 4, isWalkthrough = false)
    assertNotNull("What the assistant has said is not a source", block(afterExample, "```\nreturn 0\n```"))
  }

  fun `test an unfinished block and a block of tildes are blocks`() {
    assertNotNull(block(TestRequests.code(Step.Answer), "Try:\n```\nreturn 0"))
    assertNotNull(block(TestRequests.code(Step.Answer), "Try:\n~~~\nreturn 0\n~~~"))
  }

  fun `test a block is not shown while the reply arrives`() {
    val request = TestRequests.code(Step.Answer)
    val raw = "Look here:\n```\nreturn 0\n```\nThen check."
    val shown = raw.indices.map { SolutionCheck.visiblePart(request, raw.substring(0, it + 1), isJudged = true) }.distinct()
    assertEquals(listOf("L", "Lo", "Loo", "Look", "Look h", "Look he", "Look her", "Look here", "Look here:"), shown)
  }

  fun `test a reply for the judge is not shown while it arrives`() {
    val raw = "Line 5 divides by the length of the list."
    for (request in listOf(TestRequests.code(Step.Hint(3)), TestRequests.code(Step.Walkthrough(2), isWalkthrough = true))) {
      assertEquals("${request.step}", "", SolutionCheck.visiblePart(request, raw, isJudged = true))
    }
    val askedInWords = TestRequests.code(Step.Answer, hintLevel = 2)
    assertEquals("A hint asked for in words", "", SolutionCheck.visiblePart(askedInWords, "@hint\n$raw", isJudged = true))
    assertEquals("Prepared replies", raw, SolutionCheck.visiblePart(TestRequests.code(Step.Hint(3)), raw, isJudged = false))
    assertEquals(raw, SolutionCheck.visiblePart(TestRequests.code(Step.Hint(2)), raw, isJudged = true))
  }

  fun `test which replies go to the judge`() {
    for (level in 1..4) {
      assertEquals("code, hint $level", level >= 3, SolutionCheck.needsJudge(TestRequests.code(Step.Hint(level)), Step.Hint(level)))
      assertTrue("question, hint $level", SolutionCheck.needsJudge(division(Step.Hint(level)), Step.Hint(level)))
    }
    assertTrue(SolutionCheck.needsJudge(TestRequests.code(Step.Walkthrough(1)), Step.Walkthrough(1)))
    val walkthrough = TestRequests.code(Step.Answer, isWalkthrough = true)
    assertTrue("A question during the walkthrough", SolutionCheck.needsJudge(walkthrough, Step.Answer))
    assertFalse(SolutionCheck.needsJudge(TestRequests.code(Step.Answer), Step.Answer))
    assertFalse(SolutionCheck.needsJudge(division(Step.Answer), Step.Answer))
    assertFalse(SolutionCheck.needsJudge(TestRequests.theory(Step.Answer, "Text"), Step.Answer))

    assertTrue("May turn into hint 3", SolutionCheck.mayNeedJudge(TestRequests.code(Step.Answer, hintLevel = 2)))
    assertFalse(SolutionCheck.mayNeedJudge(TestRequests.code(Step.Answer, hintLevel = 1)))
  }

  fun `test the answer of the judge`() {
    assertEquals(Verdict.GivesAway, SolutionJudge.verdictOf("YES"))
    assertEquals(Verdict.GivesAway, SolutionJudge.verdictOf(" yes, it names the line to write\n"))
    assertEquals(Verdict.Clear, SolutionJudge.verdictOf("No."))
    assertEquals(Verdict.Clear, SolutionJudge.verdictOf("**NO**"))
    assertTrue(SolutionJudge.verdictOf("Nope") is Verdict.Failed)
    assertTrue(SolutionJudge.verdictOf("It depends.") is Verdict.Failed)
    assertTrue(SolutionJudge.verdictOf("") is Verdict.Failed)
  }

  fun `test the judge gets the task, the reply and what the reply may be`() {
    val request = TestRequests.code(Step.Hint(3), hintLevel = 2)
    val message = PromptBuilder.judgeMessage(request, SolutionJudge.allowance(request, Step.Hint(3)), "Line 5 divides by zero.")
    for (part in listOf("# The task statement", "average(numbers)", "# The learner's files", "5|     return total(numbers) / len(numbers)",
                        "# What the message may be\n\nHint 3 of 4. The exact place", "# The message\n\nLine 5 divides by zero.")) {
      assertTrue(part, message.contains(part))
    }
    assertTrue(message.endsWith("Answer YES or NO."))

    val guess = division(Step.Answer, typed = listOf("so is it 3?"))
    val aboutGuess = PromptBuilder.judgeMessage(guess, SolutionJudge.allowance(guess, Step.Answer), "The check tells.")
    for (part in listOf("# The question", "One of these options is right:", "# The answer that the check has rejected\n\n- 3.5",
                        "# The learner's last message\n\nso is it 3?", "neither confirm nor reject a guess")) {
      assertTrue(part, aboutGuess.contains(part))
    }
    assertFalse(aboutGuess.contains("# The learner's files"))
  }

  fun `test the judge has rules of its own`() {
    assertTrue(PromptBuilder.judgeRules.contains("Reply with one word: YES"))
  }

  private fun block(request: ReplyRequest, raw: String): List<String>? {
    val reply = ReplyParser.parse(raw, isComplete = true)
    return SolutionCheck.findBlock(request, request.stepOf(reply), reply.text)
  }

  companion object {
    internal fun division(step: Step, typed: List<String> = emptyList()): ReplyRequest = TestRequests.question(
      step,
      statement = "What does `print(7 // 2)` print?",
      options = "One of these options is right:\n- 3.5\n- 3\n- 4",
      answer = "- 3.5",
      result = CheckResult(CheckStatus.Failed, "Wrong answer"),
      hintLevel = if (step is Step.Hint) step.level - 1 else 1,
      typed = typed
    )
  }
}
