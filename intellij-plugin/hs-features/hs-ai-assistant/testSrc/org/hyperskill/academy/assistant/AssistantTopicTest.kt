package org.hyperskill.academy.assistant

import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.fileTypes.PlainTextLanguage
import com.intellij.util.ui.UIUtil
import org.hyperskill.academy.assistant.backend.PromptBuilder
import org.hyperskill.academy.assistant.backend.ReplyRequest
import org.hyperskill.academy.assistant.context.TaskContext
import org.hyperskill.academy.assistant.model.HintLadder
import org.hyperskill.academy.assistant.model.HintMark
import org.hyperskill.academy.assistant.model.QuickReply
import org.hyperskill.academy.assistant.model.Step
import org.hyperskill.academy.assistant.ui.AssistantPanel
import org.hyperskill.academy.assistant.ui.MessageText
import org.hyperskill.academy.learning.courseFormat.CheckResult
import org.hyperskill.academy.learning.courseFormat.CheckStatus
import org.hyperskill.academy.learning.courseFormat.DescriptionFormat
import org.hyperskill.academy.learning.courseFormat.EduFormatNames.HYPERSKILL_TOPICS
import org.hyperskill.academy.learning.courseFormat.attempts.Attempt
import org.hyperskill.academy.learning.courseFormat.attempts.Dataset
import org.hyperskill.academy.learning.courseFormat.tasks.QuizTask
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.navigation.NavigationUtils
import org.hyperskill.academy.learning.stepik.hyperskill.hyperskillCourseWithFiles
import org.junit.Test

/**
 * The steps of a topic, which is where a newcomer starts: theory, then a question, then a problem with code.
 */
class AssistantTopicTest : AssistantTestCase() {
  private val topic: List<Task> get() = stage.lesson.taskList
  private val question: QuizTask get() = topic[1] as QuizTask
  private val problem: Task get() = topic[2]

  override fun createProject(): Task {
    val course = hyperskillCourseWithFiles(name = "Python Problems", language = PlainTextLanguage.INSTANCE) {
      section(HYPERSKILL_TOPICS) {
        lesson("Integer arithmetic") {
          theoryTask("Integer arithmetic", stepId = 1, taskDescription = THEORY, taskDescriptionFormat = DescriptionFormat.HTML)
          quizTask("Division", stepId = 2, taskDescription = "<p>What does <code>print(7 // 2)</code> print?</p>")
          codeTask("Last digit", stepId = 3, taskDescription = "Print the last digit of a number.") {
            taskFile("main.py", "print(int(input()))")
          }
        }
      }
    }
    // A project of problems has no Hyperskill project behind it
    course.hyperskillProject = null
    val task = course.getTopicsSection()!!.lessons.single().taskList
    (task[1] as QuizTask).attempt = Attempt(2).apply {
      dataset = Dataset().apply { options = listOf("<code>3.5</code>", "<code>3</code>", "<code>4</code>") }
    }
    return task.first()
  }

  @Test
  fun `test theory is explained, shown and asked about`() {
    assertEquals(
      listOf(QuickReply.THEORY_IS_UNCLEAR, QuickReply.SHOW_EXAMPLE, QuickReply.CHECK_ME, QuickReply.NEXT_TASK),
      session.suggestions(service.canGoOn)
    )
    assertTrue(greeting(), greeting().startsWith("Read at your own pace."))
    assertEquals("Theory", TaskContext.placeOf(stage).title)
    assertEquals("Division", TaskContext.placeOf(question).title)

    service.pick(QuickReply.CHECK_ME)
    assertEquals(listOf(QuickReply.SKIP_QUESTION), waitForReply().replies)
    service.pick(QuickReply.SKIP_QUESTION)
    assertEquals("The learner goes on reading", "All right.", lastMessage.text)

    service.pick(QuickReply.NEXT_TASK)
    assertSame(question, session.task)
  }

  @Test
  fun `test wrong answers to a question go down one ladder`() {
    open(question)
    assertTrue(greeting(), greeting().contains("I don't name the answer"))
    assertEquals(listOf(QuickReply.QUESTION_IS_UNCLEAR, QuickReply.HINT), session.suggestions(service.canGoOn))

    answer(0)
    val message = finishCheck(CheckResult(CheckStatus.Failed, "Wrong solution"), question)
    assertEquals("This answer isn't right.\n\nDo you want a hint?", message.text)
    assertEquals(listOf(QuickReply.HINT), message.replies)
    assertEquals("There is no error to explain", listOf(QuickReply.HINT, QuickReply.QUESTION_IS_UNCLEAR), session.suggestions(true))

    service.pick(QuickReply.HINT)
    assertEquals(HintMark(1, null), waitForReply().hint)

    answer(2)
    finishCheck(CheckResult(CheckStatus.Failed, "The result is rounded down."), question)
    assertEquals("This answer isn't right. The check says: The result is rounded down.\n\nDo you want a hint?", lastMessage.text)
    assertEquals("Another wrong answer is the same problem", listOf(QuickReply.NEXT_HINT), lastMessage.replies)

    repeat(HintLadder.LAST_LEVEL - 1) {
      service.pick(QuickReply.NEXT_HINT)
      waitForReply()
    }
    service.pick(session.hintReply())
    assertTrue(lastMessage.text, lastMessage.text.contains("you give the answer"))
  }

  @Test
  fun `test a question without an answer is not a wrong one`() {
    open(question)
    val message = finishCheck(CheckResult(CheckStatus.Unchecked, "Give an answer first"), question)
    assertEquals("The check could not run, and it isn't about your answer. It says: Give an answer first", message.text)
    assertFalse(session.isFailed)
  }

  @Test
  fun `test the right answer gets a question about the reason`() {
    open(question)
    answer(1)
    val message = finishCheck(CheckResult(CheckStatus.Solved, "<html>Correct solution</html>"), question)
    assertTrue(message.text, message.text.contains("why is this the answer?"))
    assertEquals(listOf(QuickReply.NEXT_TASK), session.suggestions(service.canGoOn))
    service.pick(QuickReply.SKIP_QUESTION)
    assertEquals("All right. Next comes **Last digit**.", lastMessage.text)
  }

  @Test
  fun `test the last problem of a topic is followed by the study plan`() {
    open(problem)
    assertEquals(
      listOf(QuickReply.TASK_IS_UNCLEAR, QuickReply.WHERE_TO_START, QuickReply.CODE_DOES_NOT_WORK),
      session.suggestions(service.canGoOn)
    )
    finishCheck(CheckResult.SOLVED, problem)
    assertNull(NavigationUtils.nextTask(problem))
    assertEquals(listOf(QuickReply.NEXT_TASK), session.suggestions(service.canGoOn))
    service.pick(QuickReply.SKIP_QUESTION)
    assertEquals("All right.", lastMessage.text)
  }

  @Test
  fun `test a task that was solved earlier`() {
    question.status = CheckStatus.Solved
    open(question)
    assertEquals(listOf(QuickReply.NEXT_TASK), session.suggestions(service.canGoOn))
    assertTrue(message(Step.Answer), message(Step.Answer).contains("# The last check\n\nPassed some time ago: the task is solved."))
  }

  @Test
  fun `test request about theory`() {
    val message = message(Step.ExplainTask)
    assertTrue(message, message.startsWith("""
      # The program

      Project or course: Python Problems (Plain text)
      The learner is here: Integer arithmetic · Theory
      This step is theory to read.

      # The theory that the learner is reading

      Division `//` rounds the result down.

      # The conversation so far
    """.trimIndent()))
  }

  @Test
  fun `test request about a question`() {
    open(question)
    answer(0)
    finishCheck(CheckResult(CheckStatus.Failed, "Wrong solution"), question)
    val message = message(Step.Hint(2))
    assertTrue(message, message.startsWith("""
      # The program

      Project or course: Python Problems (Plain text)
      The learner is here: Integer arithmetic · Division
      This step is a question to answer.

      # The theory of this topic

      Division `//` rounds the result down.

      # The question

      What does `print(7 // 2)` print?

      # The answer

      One of these options is right:
      - `3.5`
      - `3`
      - `4`

      What the learner has given now:
      - `3.5`

      # The last check

      Failed: the answer is wrong.

      The answer that was checked:
      - `3.5`

      # The conversation so far
    """.trimIndent()))
    assertFalse("There is no code to point at", message.contains("@line"))
  }

  @Test
  fun `test request about a problem with code has the theory of the topic`() {
    open(problem)
    val message = message(Step.Hint(2))
    assertTrue(message, message.contains("# The theory of this topic\n\nDivision `//` rounds the result down."))
    assertTrue(message, message.contains("## main.py (open in the editor)"))
    assertTrue(message, message.contains("If the theory of this topic covers it, say in which part of the theory to look."))
  }

  private fun open(task: Task) = NavigationUtils.navigateToTask(project, task, session.task)

  private fun answer(option: Int) {
    question.reply = mapOf("choices" to List(3) { it == option })
  }

  private fun message(step: Step): String {
    val context = runReadAction { TaskContext.of(project, session.task) }
    return PromptBuilder.message(ReplyRequest(context, session.lastCheck, step, emptyList(), session.hintLevel, session.isWalkthrough))
  }

  private fun greeting(): String {
    val panel = AssistantPanel(project, testRootDisposable)
    return UIUtil.findComponentOfType(panel, MessageText::class.java)!!.let { it.document.getText(0, it.document.length) }.trim()
  }

  companion object {
    private const val THEORY = "<p>Division <code>//</code> rounds the result down.</p>"
  }
}
