package org.hyperskill.academy.learning.stepik.hyperskill.checker

import com.intellij.openapi.application.runWriteAction
import com.intellij.openapi.vfs.VfsUtil
import org.hyperskill.academy.learning.MockResponseFactory
import org.hyperskill.academy.learning.actions.CheckAction
import org.hyperskill.academy.learning.configuration.PlainTextTaskCheckerProvider.Companion.CHECK_RESULT_FILE
import org.hyperskill.academy.learning.courseDir
import org.hyperskill.academy.learning.courseFormat.CheckStatus
import org.hyperskill.academy.learning.courseFormat.ext.getDir
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillProject
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillStage
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.navigation.NavigationUtils
import org.hyperskill.academy.learning.pathWithoutPrams
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillFrontendEvent
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillFrontendEventType
import org.hyperskill.academy.learning.stepik.hyperskill.metrics.HyperskillMetricsService
import org.hyperskill.academy.learning.testAction
import org.hyperskill.academy.learning.ui.getUICheckLabel
import org.intellij.lang.annotations.Language
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A check that didn't run says nothing about the learner's solution.
 * Hyperskill must not get it as a wrong submission, which could also spend the learner's daily attempts,
 * but has to learn why the check didn't run.
 */
class HyperskillUncheckedEduTaskTest : HyperskillActionTestBase() {
  private val requestedPaths = CopyOnWriteArrayList<String>()

  override fun setUp() {
    super.setUp()
    mockConnector.withResponseHandler(testRootDisposable) { request, _ ->
      val path = request.pathWithoutPrams
      requestedPaths += path
      when (path) {
        "/api/attempts" -> MockResponseFactory.fromString(attempt)
        "/api/submissions" -> MockResponseFactory.fromString(wrongSubmission)
        else -> null
      }
    }
  }

  override fun createCourse() {
    val course = courseWithFiles(courseProducer = ::HyperskillCourse) {
      frameworkLesson {
        eduTask(stepId = 1) {
          checkResultFile(CheckStatus.Unchecked, "Failed to launch checking")
        }
      }
    } as HyperskillCourse
    course.stages = listOf(HyperskillStage(1, "", 1))
    course.hyperskillProject = HyperskillProject().apply { id = 1 }
  }

  @Test
  fun `test check that did not run is not sent as a submission`() {
    checkTask(projectTask)

    assertEquals(CheckStatus.Unchecked, projectTask.status)
    assertFalse("No submission is expected, but requests were: $requestedPaths", "/api/submissions" in requestedPaths)
    val event = checkEvents().single()
    assertEquals("unchecked", event.target)
    // The plain text checker of the tests doesn't tell why the check didn't run
    assertEquals(HyperskillMetricsService.UNKNOWN_REASON, event.context.reason)
    assertNotNull(event.context.durationMs)
  }

  @Test
  fun `test failed check is sent as a submission and recorded`() {
    setCheckResult(CheckStatus.Failed, "Wrong answer")

    checkTask(projectTask)

    assertEquals(CheckStatus.Failed, projectTask.status)
    assertTrue("A submission is expected, but requests were: $requestedPaths", "/api/submissions" in requestedPaths)
    val event = checkEvents().single()
    assertEquals("failed", event.target)
    assertNull(event.context.reason)
    assertNotNull(event.context.durationMs)
  }

  private fun checkEvents(): List<HyperskillFrontendEvent> =
    HyperskillMetricsService.getInstance().allFrontendEvents(emptyQueue = false).filter { it.action == HyperskillFrontendEventType.CHECK }

  private fun setCheckResult(status: CheckStatus, message: String) {
    val taskDir = projectTask.getDir(project.courseDir) ?: error("No directory for the task")
    val checkResultFile = taskDir.findChild(CHECK_RESULT_FILE) ?: error("No $CHECK_RESULT_FILE in the task")
    runWriteAction { VfsUtil.saveText(checkResultFile, "$status $message") }
  }

  private fun checkTask(task: Task) {
    NavigationUtils.navigateToTask(project, task)
    testAction(CheckAction(task.getUICheckLabel()))
  }

  private val projectTask: Task get() = (getCourse() as HyperskillCourse).getProjectLesson()!!.taskList.single()

  @Language("JSON")
  private val attempt = """
    {
      "meta": {
        "page": 1,
        "has_next": false,
        "has_previous": false
      },
      "attempts": [
        {
          "dataset": "",
          "id": 7565800,
          "status": "active",
          "step": 1,
          "time": "2020-04-29T11:44:20.422Z",
          "user": 6242591
        }
      ]
    }
  """

  @Language("JSON")
  private val wrongSubmission = """
    {
      "meta": {
        "page": 1,
        "has_next": false,
        "has_previous": false
      },
      "submissions": [
        {
          "attempt": "7565800",
          "id": "7565003",
          "status": "wrong",
          "hint": "Wrong answer",
          "step": 1,
          "time": "2020-04-29T11:44:20.422Z",
          "user": 6242591
        }
      ]
    }
  """
}
