package org.hyperskill.academy.assistant.backend

import com.intellij.openapi.application.runReadAction
import org.hyperskill.academy.assistant.AssistantTestCase
import org.hyperskill.academy.assistant.context.CheckSnapshot
import org.hyperskill.academy.assistant.context.PathCleaner
import org.hyperskill.academy.assistant.context.TaskContext
import org.hyperskill.academy.assistant.model.QuickReply
import org.hyperskill.academy.assistant.model.Step
import org.hyperskill.academy.learning.courseFormat.CheckResult
import org.junit.Test

class PromptBuilderTest : AssistantTestCase() {

  @Test
  fun `test request for a hint`() {
    val conversation = listOf(
      ReplyRequest.Turn(isLearner = false, "Your program stopped.", null, null),
      ReplyRequest.Turn(isLearner = true, "Give me a hint", QuickReply.HINT, null),
      ReplyRequest.Turn(isLearner = false, "Look at the length.", null, 1),
      ReplyRequest.Turn(isLearner = true, "is it about zero?", null, null)
    )
    val expected = """
      # The program

      Project or course: Statistics Calculator (Plain text)
      The learner is here: Stage 2 of 3 · Average
      All stages:
      1. Sum - solved
      2. Average - current
      3. Median - not reached yet
      Topics this stage relies on: Lists

      # The task statement

      ## Objective

      Write the function `average(numbers)`. For an empty list return `0`.

      ## Example

      ```
      average([5, 7])  # 6.0
      average([])      # 0
      ```

      [picture: A chart]

      # The learner's files

      ## main.py (open in the editor)

      ```
      1| def total(numbers):
      2|     return sum(numbers)
      3|
      4| def average(numbers):
      5|     return total(numbers) / len(numbers)
      ```

      # The last check

      Failed: the program works, but it gives a wrong result.

      Message:
      ```
      Wrong answer in test #1
      ```

      Expected:
      ```
      6.0
      ```

      Actual:
      ```
      6
      ```

      # The conversation so far

      You: Your program stopped.

      The learner pressed the button: Give me a hint

      You (hint 1): Look at the length.

      The learner typed: is it about zero?

      # What to write now
    """.trimIndent() + "\n\n"
    val message = PromptBuilder.message(request(Step.Hint(2), wrongAnswer, conversation))
    assertEquals(expected, message.substringBefore("Give hint 2 of 4."))
    val lastLine = "Don't name the line and don't use `@line`: at this point finding the place is a part of the task."
    assertTrue(message, message.endsWith(lastLine))
  }

  @Test
  fun `test hidden files don't get into the request`() {
    val message = PromptBuilder.message(request(Step.ExplainTask, null))
    assertFalse(message, message.contains("secret = 42") || message.contains("assert average"))
  }

  @Test
  fun `test when a reply may point at a line`() {
    for (level in 1..4) {
      assertEquals("hint $level, a wrong answer", level >= 3, mayPoint(Step.Hint(level), wrongAnswer))
      assertTrue("hint $level, an error with a line", mayPoint(Step.Hint(level), exception))
    }
    assertTrue(mayPoint(Step.ExplainFailure, syntaxError))
    assertFalse("The place of an error is a hint already", mayPoint(Step.ExplainFailure, exception))
    assertFalse(mayPoint(Step.ExplainFailure, wrongAnswer))
    assertTrue(mayPoint(Step.ExplainError, exception))
    assertFalse(mayPoint(Step.AskQuestion, CheckResult.SOLVED))
  }

  @Test
  fun `test a long file is cut`() {
    val files = mapOf("main.py" to "print(1)\n".repeat(10_000), "other.py" to "x = 1\n".repeat(10_000))
    val request = request(Step.Answer, null, files = files)
    val message = PromptBuilder.message(request)
    assertTrue("${message.length}", message.length < 80_000)
    assertTrue(message.contains("[the rest is left out]"))
  }

  @Test
  fun `test the rules are there`() {
    assertTrue(PromptBuilder.rules.contains("Never write the solution"))
  }

  private fun mayPoint(step: Step, result: CheckResult): Boolean {
    val request = request(step, result)
    val instruction = PromptBuilder.message(request).substringAfter("# What to write now")
    assertEquals(request.mayShowLine, instruction.contains("put the command `@line <file>:<number>` first"))
    return request.mayShowLine
  }

  private fun request(
    step: Step,
    result: CheckResult?,
    conversation: List<ReplyRequest.Turn> = emptyList(),
    files: Map<String, String>? = null
  ): ReplyRequest {
    val context = runReadAction { TaskContext.of(project, stage) }
    val task = if (files == null) context
    else with(context) { TaskContext(kind, isSolved, program, language, place, stages, topics, theory, statement, question, files, openFile) }
    val check = result?.let { CheckSnapshot.of(it, context.files, PathCleaner(null, null)) }
    return ReplyRequest(task, check, step, conversation, hintLevel = 1, isWalkthrough = false)
  }
}
