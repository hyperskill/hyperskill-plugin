package org.hyperskill.academy.assistant

import com.intellij.openapi.command.WriteCommandAction
import org.hyperskill.academy.assistant.editor.LineHints
import org.hyperskill.academy.assistant.model.Author
import org.hyperskill.academy.assistant.model.CodeLocation
import org.hyperskill.academy.assistant.model.HintLadder
import org.hyperskill.academy.assistant.model.HintMark
import org.hyperskill.academy.assistant.model.QuickReply
import org.hyperskill.academy.learning.courseFormat.CheckResult
import org.hyperskill.academy.learning.courseFormat.CheckStatus
import org.hyperskill.academy.learning.courseFormat.ext.getDocument
import org.hyperskill.academy.learning.courseFormat.ext.getText
import org.hyperskill.academy.learning.navigation.NavigationUtils
import org.junit.Test

class AssistantServiceTest : AssistantTestCase() {

  @Test
  fun `test the assistant is quiet until something happens`() {
    assertSame(stage, session.task)
    assertEmpty(session.messages)
    assertEquals(
      listOf(QuickReply.TASK_IS_UNCLEAR, QuickReply.WHERE_TO_START, QuickReply.CODE_DOES_NOT_WORK),
      session.suggestions(hasNextStage = false)
    )
  }

  @Test
  fun `test failed check says what happened and offers a hint`() {
    val message = finishCheck(exception)

    assertEquals(Author.ASSISTANT, message.author)
    assertEquals("Your program stopped with `ZeroDivisionError: division by zero`.\n\nDo you want a hint?", message.text)
    assertEquals(listOf(QuickReply.HINT), message.replies)
    assertEquals("What happened is not a hint yet", 0, session.hintLevel)
    assertNull(LineHints.getInstance(project).highlightedLine)
  }

  @Test
  fun `test the ladder goes one step at a time and ends with a walkthrough`() {
    finishCheck(wrongAnswer)
    for (level in 1..HintLadder.LAST_LEVEL) {
      service.pick(session.hintReply())
      val message = waitForReply()
      assertEquals(HintMark(level, null), message.hint)
      assertEquals(level, session.hintLevel)
    }
    assertEquals(QuickReply.WALK_ME_THROUGH, session.hintReply())

    service.pick(QuickReply.WALK_ME_THROUGH)
    val consent = listOf(QuickReply.AGREE_TO_WALKTHROUGH, QuickReply.NOT_NOW)
    assertEquals("The walkthrough needs the learner's consent", consent, lastMessage.replies)
    assertFalse(session.isWalkthrough)

    service.pick(QuickReply.AGREE_TO_WALKTHROUGH)
    waitForReply()
    assertTrue(session.isWalkthrough)
    assertFalse(session.isSolvedWithHelp)

    finishCheck(CheckResult.SOLVED)
    assertTrue(session.isSolvedWithHelp)
  }

  @Test
  fun `test hint about an error is shown at the line the error points at`() {
    finishCheck(exception)
    service.pick(QuickReply.HINT)
    val message = waitForReply()

    assertEquals(HintMark(1, CodeLocation("main.py", 5)), message.hint)
    assertEquals(5, LineHints.getInstance(project).highlightedLine)
    assertEquals("The assistant must not touch the code", CODE.trim(), stage.taskFiles.getValue("main.py").getText(project)?.trim())
  }

  @Test
  fun `test syntax error is explained at once at its line`() {
    val message = finishCheck(syntaxError)

    assertEquals(HintMark(null, CodeLocation("main.py", 4)), message.hint)
    assertEquals(4, LineHints.getInstance(project).highlightedLine)
    assertEquals("It is not a hint", 0, session.hintLevel)
    assertEmpty(message.replies)
  }

  @Test
  fun `test the mark follows the code`() {
    finishCheck(exception)
    service.pick(QuickReply.HINT)
    waitForReply()

    val document = stage.taskFiles.getValue("main.py").getDocument(project)!!
    WriteCommandAction.runWriteCommandAction(project) { document.insertString(0, "# a comment\n") }
    assertEquals(6, LineHints.getInstance(project).highlightedLine)
  }

  @Test
  fun `test the next check removes the hint from the editor`() {
    finishCheck(exception)
    service.pick(QuickReply.HINT)
    waitForReply()
    assertEquals(5, LineHints.getInstance(project).highlightedLine)

    service.checkStarted(stage)
    assertNull(LineHints.getInstance(project).highlightedLine)
  }

  @Test
  fun `test another problem starts the ladder from the beginning`() {
    finishCheck(exception)
    service.pick(QuickReply.HINT)
    waitForReply()
    finishCheck(exception)
    assertEquals("The same problem goes on", 1, session.hintLevel)
    assertEquals(listOf(QuickReply.NEXT_HINT), lastMessage.replies)

    finishCheck(wrongAnswer)
    assertEquals(0, session.hintLevel)
    assertEquals(listOf(QuickReply.HINT), lastMessage.replies)
  }

  @Test
  fun `test solved task gets one question that can be skipped`() {
    val message = finishCheck(CheckResult.SOLVED)

    assertTrue(message.text, message.text.startsWith("Solved."))
    assertEquals(listOf(QuickReply.SKIP_QUESTION), message.replies)
    assertEquals(listOf(QuickReply.NEXT_STAGE), session.suggestions(service.hasNextStage))

    service.pick(QuickReply.SKIP_QUESTION)
    assertEquals("All right. Next comes **Median**.", lastMessage.text)
  }

  @Test
  fun `test going to the next stage starts another conversation`() {
    finishCheck(CheckResult.SOLVED)
    service.pick(QuickReply.NEXT_STAGE)

    assertEquals("Median", session.task.name)
    assertEmpty(session.messages)

    NavigationUtils.navigateToTask(project, stage, session.task)
    assertSame(stage, session.task)
    assertTrue("The conversation of a stage is kept", session.messages.isNotEmpty())
  }

  @Test
  fun `test a check that could not run is not the learner's fault`() {
    val message = finishCheck(CheckResult(CheckStatus.Unchecked, "No SDK specified"))

    assertEquals("The check could not run, and it isn't about your code. It says: No SDK specified", message.text)
    assertEmpty(message.replies)
    assertFalse(session.isFailed)
  }

  @Test
  fun `test canceled check changes nothing`() {
    service.checkStarted(stage)
    service.checkFinished(stage, CheckResult.CANCELED)
    assertFalse(service.isThinking)
    assertEmpty(session.messages)
  }

  @Test
  fun `test typed message is answered`() {
    service.say("  why does it fail?  ")
    waitForReply()

    val (question, reply) = session.messages
    assertEquals(Author.LEARNER, question.author)
    assertEquals("why does it fail?", question.text)
    assertEquals(Author.ASSISTANT, reply.author)
    assertTrue(reply.isComplete)
    assertNull(reply.hint)
  }

  @Test
  fun `test the plan is asked for without a model`() {
    service.pick(QuickReply.WHERE_TO_START)
    assertFalse(service.isThinking)
    assertTrue(lastMessage.text, lastMessage.text.startsWith("What is your plan?"))
    assertEquals(listOf(QuickReply.HINT), lastMessage.replies)
  }

  @Test
  fun `test stopped reply leaves no empty message`() {
    service.say("a question")
    assertEquals(2, session.messages.size)
    service.stop()
    assertEquals(listOf(Author.LEARNER), session.messages.map { it.author })
    assertFalse(service.isThinking)
  }
}
