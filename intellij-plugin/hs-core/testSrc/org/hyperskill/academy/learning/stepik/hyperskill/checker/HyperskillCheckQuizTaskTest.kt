package org.hyperskill.academy.learning.stepik.hyperskill.checker

import com.fasterxml.jackson.databind.ObjectMapper
import okhttp3.mockwebserver.MockResponse
import org.hyperskill.academy.learning.MockResponseFactory
import org.hyperskill.academy.learning.Ok
import org.hyperskill.academy.learning.courseFormat.CheckStatus
import org.hyperskill.academy.learning.courseFormat.attempts.Attempt
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.courseFormat.tasks.QuizTask
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.hyperskill.academy.learning.pathWithoutPrams
import org.hyperskill.academy.learning.stepik.api.StepikBasedSubmission
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillSolutionLoader
import org.hyperskill.academy.learning.stepik.hyperskill.quiz.QuizForm
import org.hyperskill.academy.learning.stepik.hyperskill.quiz.QuizFormService
import org.hyperskill.academy.learning.submissions.SubmissionsManager
import org.junit.Test
import java.util.*

class HyperskillCheckQuizTaskTest : HyperskillCheckActionTestBase() {
  private val postedSubmissions = mutableListOf<String>()

  override fun createCourse() {
    courseWithFiles(courseProducer = ::HyperskillCourse) {
      lesson("Problems") {
        quizTask("quiz", stepId = STEP_ID) {
          taskFile("Task.txt", "")
        }
        quizTask("sql", blockName = "sql", stepId = STEP_ID) {
          taskFile(QuizTask.SQL_FILE_NAME, "SELECT 1;")
        }
        quizTask("empty sql", blockName = "sql", stepId = STEP_ID) {
          taskFile(QuizTask.SQL_FILE_NAME, "  \n")
        }
        quizTask("html", blockName = "html", stepId = STEP_ID) {
          taskFile(QuizTask.HTML_FILE_NAME, "<p>Hi</p>")
          taskFile(QuizTask.CSS_FILE_NAME, "p {}")
        }
        quizTask("dataset", blockName = "dataset", stepId = STEP_ID) {
          taskFile("Task.txt", "")
        }
      }
    }
  }

  override fun tearDown() {
    try {
      QuizFormService.getInstance(project).form = null
    }
    catch (e: Throwable) {
      addSuppressedException(e)
    }
    finally {
      super.tearDown()
    }
  }

  @Test
  fun `test sql query is sent from its file`() {
    configureResponses(submissions(status = "correct"))
    val task = findTask(0, 1) as QuizTask

    checkCheckAction(task, CheckStatus.Solved)

    val submission = ObjectMapper().readTree(postedSubmissions.single())
    // There is no form to request the attempt, so it is requested by the check
    assertEquals(NEW_ATTEMPT_ID, submission["attempt"].asInt())
    assertEquals("""{"solve_sql":"SELECT 1;\n"}""", submission["reply"].toString())
  }

  @Test
  fun `test empty sql query is not sent`() {
    configureResponses(submissions(status = "correct"))

    checkCheckAction(findTask(0, 2), CheckStatus.Unchecked, EduCoreBundle.message("hyperskill.quiz.no.answer"))

    assertEmpty(postedSubmissions)
  }

  @Test
  fun `test html page is sent with the score of its checklist`() {
    configureResponses(submissions(status = "correct"))
    val task = findTask(0, 3) as QuizTask
    val checkedTask = task
    QuizFormService.getInstance(project).form = object : QuizForm {
      override fun score(task: QuizTask, sources: Map<String, String>): Any {
        assertSame(checkedTask, task)
        assertEquals(mapOf("html" to "<p>Hi</p>", "css" to "p {}"), sources)
        return 1
      }

      override fun focus(task: QuizTask) {}
    }

    checkCheckAction(task, CheckStatus.Solved)

    val submission = ObjectMapper().readTree(postedSubmissions.single())
    // Like on the website, the sources end with a new line
    assertEquals("""{"html":"<p>Hi</p>\n","css":"p {}\n","score":1}""", submission["reply"].toString())
  }

  @Test
  fun `test html page without the form is synced with the website`() {
    configureResponses(submissions(status = "correct"))

    checkCheckAction(findTask(0, 3), CheckStatus.Solved)

    assertEmpty(postedSubmissions)
  }

  @Test
  fun `test dataset is not checked before it is downloaded`() {
    configureResponses(submissions(status = "correct"))

    checkCheckAction(findTask(0, 4), CheckStatus.Unchecked, EduCoreBundle.message("hyperskill.dataset.download.first"))

    assertEmpty(postedSubmissions)
  }

  @Test
  fun `test correct answer is sent to the server and solves the task`() {
    configureResponses(submissions(status = "correct"))
    val task = answeredTask()

    checkCheckAction(task, CheckStatus.Solved, "<html>Correct solution</html>")

    assertEquals(CheckStatus.Solved, task.status)
    val submission = ObjectMapper().readTree(postedSubmissions.single())
    assertEquals(ATTEMPT_ID, submission["attempt"].asInt())
    // The server validates the reply against the block type, so nothing but the answer has to be there
    assertEquals("""{"choices":[true,false]}""", submission["reply"].toString())
  }

  @Test
  fun `test wrong answer fails the task with the hint from the server`() {
    configureResponses(submissions(status = "wrong", hint = "Think again"))
    val task = answeredTask()

    checkCheckAction(task, CheckStatus.Failed, "Think again")

    assertEquals(CheckStatus.Failed, task.status)
  }

  @Test
  fun `test rejected answer is not a wrong one`() {
    configureResponses(submissions(status = "rejected", hint = "The limit of submissions is reached"))
    val task = answeredTask()

    checkCheckAction(task, CheckStatus.Unchecked, "The limit of submissions is reached")

    assertEquals(CheckStatus.Unchecked, task.status)
  }

  @Test
  fun `test nothing is sent without an answer`() {
    configureResponses(submissions(status = "correct"))
    val task = findTask(0, 0) as QuizTask
    task.attempt = attempt()

    checkCheckAction(task, CheckStatus.Unchecked, EduCoreBundle.message("hyperskill.quiz.no.answer"))

    assertEmpty(postedSubmissions)
  }

  @Test
  fun `test without the form the check finds a solution from the website`() {
    configureResponses(submissions(status = "correct"))
    val task = findTask(0, 0) as QuizTask

    checkCheckAction(task, CheckStatus.Solved)

    assertEmpty(postedSubmissions)
    assertEquals(CheckStatus.Solved, task.status)
  }

  @Test
  fun `test solved task stays solved when the solutions are loaded again`() {
    val task = answeredTask()
    rememberWrongSubmission(task)
    configureResponses(submissions(status = "correct"))

    checkCheckAction(task, CheckStatus.Solved)
    // It happens when the next step of the topic is opened
    HyperskillSolutionLoader.getInstance(project).loadAndApplySolutions(getCourse())

    assertEquals(CheckStatus.Solved, task.status)
  }

  @Test
  fun `test task solved on the website stays solved when the solutions are loaded again`() {
    val task = findTask(0, 0) as QuizTask
    rememberWrongSubmission(task)
    configureResponses(submissions(status = "correct"))

    checkCheckAction(task, CheckStatus.Solved)
    HyperskillSolutionLoader.getInstance(project).loadAndApplySolutions(getCourse())

    assertEquals(CheckStatus.Solved, task.status)
  }

  @Test
  fun `test retry starts a new attempt and forgets the answer`() {
    configureResponses(submissions(status = "wrong"))
    val task = answeredTask()

    val result = HyperskillRemoteTaskChecker().retry(task)

    assertEquals(Ok(true), result)
    assertEquals(NEW_ATTEMPT_ID, task.attempt?.id)
    assertNull(task.reply)
  }

  private fun answeredTask(): QuizTask {
    val task = findTask(0, 0) as QuizTask
    task.attempt = attempt()
    task.reply = mapOf("choices" to listOf(true, false))
    return task
  }

  private fun attempt(): Attempt = Attempt(STEP_ID).apply { id = ATTEMPT_ID }

  /** The wrong answer was given before the project was opened, so it came with the submissions loaded then. */
  private fun rememberWrongSubmission(task: QuizTask) {
    task.status = CheckStatus.Failed
    val submission = StepikBasedSubmission().apply {
      id = 30
      status = "wrong"
      time = Date(0)
      taskId = task.id
    }
    SubmissionsManager.getInstance(project).addToSubmissions(task.id, submission)
  }

  private fun configureResponses(submissionsResponse: String) {
    mockConnector.withResponseHandler(testRootDisposable) { request, _ ->
      when (request.pathWithoutPrams) {
        "/api/submissions" -> {
          if (request.method == "POST") {
            postedSubmissions += request.body.readUtf8()
          }
          response(submissionsResponse)
        }

        "/api/attempts" -> response(
          """{"meta": {"page": 1, "has_next": false, "has_previous": false}, "attempts": [{"id": $NEW_ATTEMPT_ID, "status": "active", "step": $STEP_ID}]}"""
        )

        else -> response("{}")
      }
    }
  }

  private fun response(text: String): MockResponse = MockResponseFactory.fromString(text)

  private fun submissions(status: String, hint: String = ""): String = """
    {
      "meta": {"page": 1, "has_next": false, "has_previous": false},
      "submissions": [
        {"id": 31, "attempt": $ATTEMPT_ID, "status": "$status", "hint": "$hint", "step": $STEP_ID, "time": "2026-01-01T00:00:00Z"}
      ]
    }
  """

  companion object {
    private const val STEP_ID = 4
    private const val ATTEMPT_ID = 21
    private const val NEW_ATTEMPT_ID = 22
  }
}
