package org.hyperskill.academy.mcp

import com.intellij.openapi.fileTypes.PlainTextLanguage
import org.hyperskill.academy.learning.EduTestCase
import org.hyperskill.academy.learning.courseFormat.CheckStatus
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.findTask
import org.hyperskill.academy.learning.stepik.hyperskill.NextActivityInfo
import org.hyperskill.academy.learning.stepik.hyperskill.hyperskillCourseWithFiles
import org.hyperskill.academy.learning.stepik.hyperskill.logInFakeHyperskillUser
import org.hyperskill.academy.learning.stepik.hyperskill.logOutFakeHyperskillUser
import org.junit.Test

class NextStepInfoTest : EduTestCase() {
  override fun tearDown() {
    try {
      logOutFakeHyperskillUser()
    }
    catch (e: Throwable) {
      addSuppressedException(e)
    }
    finally {
      super.tearDown()
    }
  }

  @Test
  fun `test the next stage waits for the current one`() {
    val course = createProjectWithTopic()
    val stage = course.findTask("Project", "Stage one")

    assertEquals(
      NextStepInfo("stage", "Stage two", available = false, "The next stage opens when this stage is solved"),
      findNextStep(stage, askHyperskill = null)
    )

    stage.status = CheckStatus.Solved
    assertEquals(
      NextStepInfo("stage", "Stage two", available = true, "Click Next in the Task tool window to go to the next stage"),
      findNextStep(stage, askHyperskill = null)
    )
  }

  @Test
  fun `test the last stage`() {
    val course = createProjectWithTopic()

    assertEquals("This is the last stage of the project", findNextStep(course.findTask("Project", "Stage two"), null).note)
  }

  @Test
  fun `test the next step of a topic`() {
    val course = createProjectWithTopic()

    assertEquals(
      NextStepInfo("problem", "Problem", available = true, "Click Next in the Task tool window to go there"),
      findNextStep(course.findTask("Topic", "Theory"), askHyperskill = null)
    )
  }

  @Test
  fun `test the end of a topic asks Hyperskill`() {
    val course = createProjectWithTopic()
    val problem = course.findTask("Topic", "Problem")
    logInFakeHyperskillUser()

    val info = findNextStep(problem) { NextActivityInfo.NotCalculated(topicId = 1) }

    assertEquals(
      NextStepInfo("none", null, available = false, "Hyperskill tells the next step only after this one is solved"),
      info
    )
  }

  @Test
  fun `test the end of a topic without login`() {
    val course = createProjectWithTopic()
    logOutFakeHyperskillUser()

    val info = findNextStep(course.findTask("Topic", "Problem")) { error("Hyperskill must not be asked") }

    assertEquals("The learner is not logged in to Hyperskill, so the next topic is unknown", info.note)
  }

  private fun createProjectWithTopic(): HyperskillCourse = hyperskillCourseWithFiles(language = PlainTextLanguage.INSTANCE) {
    frameworkLesson("Project") {
      eduTask("Stage one") {
        taskFile("src/main.txt", "hello")
      }
      eduTask("Stage two") {
        taskFile("src/main.txt", "hello")
      }
    }
    lesson("Topic") {
      theoryTask("Theory") {
        taskFile("theory.txt", "")
      }
      eduTask("Problem") {
        taskFile("main.txt", "print(1)")
      }
    }
  }
}
