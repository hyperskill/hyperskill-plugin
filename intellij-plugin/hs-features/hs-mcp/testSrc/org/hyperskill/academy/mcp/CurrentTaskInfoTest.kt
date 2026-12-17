package org.hyperskill.academy.mcp

import com.intellij.openapi.fileTypes.PlainTextLanguage
import com.intellij.openapi.application.runReadAction
import org.hyperskill.academy.learning.EduTestCase
import org.hyperskill.academy.learning.courseFormat.CheckFeedback
import org.hyperskill.academy.learning.courseFormat.CheckResult
import org.hyperskill.academy.learning.courseFormat.CheckResultDiff
import org.hyperskill.academy.learning.courseFormat.CheckStatus
import org.hyperskill.academy.learning.courseFormat.DescriptionFormat
import org.hyperskill.academy.learning.findTask
import org.hyperskill.academy.learning.stepik.hyperskill.hyperskillCourseWithFiles
import org.hyperskill.academy.learning.taskToolWindow.ui.TaskToolWindowView
import org.junit.Test
import java.util.*

class CurrentTaskInfoTest : EduTestCase() {
  @Test
  fun `test stage of a project`() {
    val course = hyperskillCourseWithFiles(language = PlainTextLanguage.INSTANCE) {
      frameworkLesson("Project") {
        eduTask(
          "Stage one",
          taskDescription = "<h2>Objective</h2><p>Print <code>Hello</code>.</p><ul><li>one</li><li>two</li></ul>",
          taskDescriptionFormat = DescriptionFormat.HTML
        ) {
          taskFile("src/main.txt", "hello")
          taskFile("src/data.txt", "data", editable = false)
          taskFile("test/Tests.txt", "the secret test", visible = false)
        }
        eduTask("Stage two") {
          taskFile("src/main.txt", "hello")
        }
      }
    }
    val task = course.findTask("Project", "Stage one")
    TaskToolWindowView.getInstance(project).currentTask = task

    val info = runReadAction { readCurrentTask(project, currentTask(project)!!) }

    assertEquals(
      CurrentTaskInfo(
        course = course.presentableName,
        lesson = "Project",
        task = "Stage one",
        kind = "stage",
        taskType = "edu",
        status = "unchecked",
        position = "stage 1 of 2",
        description = "## Objective\n\nPrint `Hello`.\n\n- one\n- two",
        files = listOf(LearnerFile("Project/task/src/data.txt", editable = false), LearnerFile("Project/task/src/main.txt", editable = true)),
        lastCheck = null,
      ),
      info
    )
  }

  @Test
  fun `test the last check of a problem`() {
    val course = hyperskillCourseWithFiles(language = PlainTextLanguage.INSTANCE) {
      frameworkLesson("Project") {
        eduTask("Stage one") {
          taskFile("src/main.txt", "hello")
        }
      }
      lesson("Topic") {
        theoryTask("Theory")
        eduTask("Problem") {
          taskFile("main.txt", "print(1)")
        }
      }
    }
    val task = course.findTask("Topic", "Problem")
    task.status = CheckStatus.Failed
    task.feedback = CheckFeedback(Date(), CheckResult(CheckStatus.Failed, "Wrong <b>answer</b>", diff = CheckResultDiff("2", "1")))
    TaskToolWindowView.getInstance(project).currentTask = task

    val info = runReadAction { readCurrentTask(project, task) }

    assertEquals("problem", info.kind)
    assertEquals("failed", info.status)
    assertEquals("problem 2 of 2", info.position)
    assertEquals(listOf(LearnerFile("Topic/Problem/main.txt", editable = true)), info.files)
    assertEquals(LastCheck("Wrong answer", expected = "2", actual = "1"), info.lastCheck)
  }

  @Test
  fun `test no task`() {
    TaskToolWindowView.getInstance(project).currentTask = null
    assertNull(currentTask(project))
  }
}
