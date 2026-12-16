package org.hyperskill.academy.mcp

import com.intellij.openapi.fileTypes.PlainTextLanguage
import com.intellij.testFramework.PlatformTestUtil
import org.hyperskill.academy.learning.EduTestCase
import org.hyperskill.academy.learning.courseFormat.CheckResult
import org.hyperskill.academy.learning.courseFormat.CheckResultDiff
import org.hyperskill.academy.learning.courseFormat.CheckStatus
import org.hyperskill.academy.learning.courseFormat.EduTestInfo
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.findTask
import org.hyperskill.academy.learning.stepik.hyperskill.hyperskillCourseWithFiles
import org.hyperskill.academy.learning.taskToolWindow.ui.TaskToolWindowView
import org.junit.Test

class TaskCheckRunnerTest : EduTestCase() {
  @Test
  fun `test the check of the button reaches the agent`() {
    val task = createProblem(checkResult = "Failed Wrong answer")

    val result = runCheck()

    assertEquals(CheckStatus.Failed, result.status)
    assertEquals("Wrong answer", result.message)
    assertEquals(CheckStatus.Failed, task.status)
  }

  @Test
  fun `test a solved task`() {
    createProblem(checkResult = "Solved Well done")

    assertEquals(CheckStatus.Solved, runCheck().status)
  }

  @Test
  fun `test no task in the tool window`() {
    createProblem(checkResult = "Solved")
    TaskToolWindowView.getInstance(project).currentTask = null

    val start = TaskCheckRunner.getInstance(project).start()

    assertEquals("No task is open in the Task tool window of the IDE", (start as TaskCheckRunner.Start.Refused).reason)
  }

  @Test
  fun `test the outcome of a failed test`() {
    val task = createProblem(checkResult = "Solved")
    val result = CheckResult(
      CheckStatus.Failed,
      executedTestsInfo = listOf(
        EduTestInfo("test passes", EduTestInfo.PresentableStatus.COMPLETED.value, ""),
        EduTestInfo(
          "test sum", EduTestInfo.PresentableStatus.FAILED.value, "Wrong sum", details = "at Tests.kt:3",
          checkResultDiff = CheckResultDiff(expected = "3", actual = "4")
        ),
      )
    )

    assertEquals(
      CheckOutcome(
        task = "Problem", status = "failed", message = "Wrong sum", failedTest = "test sum", expected = "3", actual = "4",
        details = "at Tests.kt:3"
      ),
      CheckOutcome.of(task, result)
    )
  }

  private fun createProblem(checkResult: String): Task {
    val course = hyperskillCourseWithFiles(language = PlainTextLanguage.INSTANCE) {
      frameworkLesson("Project") {
        eduTask("Stage") {
          taskFile("src/main.txt", "hello")
        }
      }
      lesson("Topic") {
        eduTask("Problem") {
          taskFile("main.txt", "print(1)")
          checkResultFile(checkResult)
        }
      }
    }
    val task = course.findTask("Topic", "Problem")
    TaskToolWindowView.getInstance(project).currentTask = task
    return task
  }

  /** The action checks synchronously in tests and reports the result with `invokeLater` */
  private fun runCheck(): CheckResult {
    val start = TaskCheckRunner.getInstance(project).start()
    val check = (start as? TaskCheckRunner.Start.Started)?.check ?: error("The check did not start: $start")
    PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
    assertTrue("The check reported no result", check.result.isCompleted)
    @Suppress("OPT_IN_USAGE")
    return check.result.getCompleted()
  }
}
