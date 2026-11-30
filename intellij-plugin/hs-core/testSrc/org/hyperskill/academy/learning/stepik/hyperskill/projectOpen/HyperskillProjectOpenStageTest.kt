package org.hyperskill.academy.learning.stepik.hyperskill.projectOpen

import com.intellij.testFramework.LightPlatformTestCase
import com.intellij.testFramework.LoggedErrorProcessor
import org.hyperskill.academy.learning.Err
import org.hyperskill.academy.learning.Result
import org.hyperskill.academy.learning.courseFormat.EduFormatNames.HYPERSKILL_TOPICS
import org.hyperskill.academy.learning.courseFormat.ext.CourseValidationResult
import org.hyperskill.academy.learning.courseFormat.ext.ValidationErrorMessage
import org.hyperskill.academy.learning.fileTree
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.hyperskill.academy.learning.stepik.hyperskill.TEST_HYPERSKILL_PROJECT_NAME
import org.hyperskill.academy.learning.stepik.hyperskill.courseGeneration.HyperskillOpenInIdeRequestHandler
import org.hyperskill.academy.learning.stepik.hyperskill.courseGeneration.HyperskillOpenProjectStageRequest
import org.hyperskill.academy.learning.stepik.hyperskill.hyperskillCourseWithFiles
import org.hyperskill.academy.learning.stepik.hyperskill.testStageName
import org.junit.Test


class HyperskillProjectOpenStageTest : HyperskillProjectOpenerTestBase() {

  override fun setUp() {
    super.setUp()
    configureMockResponsesForStages()
  }

  @Test
  fun `test open stage in new project`() {
    mockProjectOpener.open(HyperskillOpenInIdeRequestHandler, HyperskillOpenProjectStageRequest(1, 1))

    val fileTree = fileTree {
      dir("Test Hyperskill Project") {
        dir("task") {
          dir("src") {
            file("Task.kt", "stage 1")
          }
          dir("test") {
            file("Tests1.kt", "stage 1 test")
          }
        }
        dir(testStageName(1)) {
          file("task.html")
        }
        dir(testStageName(2)) {
          file("task.html")
        }
      }
      file("build.gradle")
      file("settings.gradle")
    }
    fileTree.assertEquals(LightPlatformTestCase.getSourceRoot(), myFixture)
  }

  @Test
  fun `test open stage in opened problems project`() {
    val topicName = "topicName"

    // set up existing project
    hyperskillCourseWithFiles {
      section(HYPERSKILL_TOPICS) {
        lesson(topicName) {
          codeTask("task1", stepId = 4) {
            taskFile("src/Task.kt", "fun foo() {}")
          }
        }
      }
    }

    mockProjectOpener.open(HyperskillOpenInIdeRequestHandler, HyperskillOpenProjectStageRequest(1, 1))

    val fileTree = fileTree {
      dir(HYPERSKILL_TOPICS) {
        dir(topicName) {
          dir("task1") {
            dir("src") {
              file("Task.kt", "fun foo() {}")
            }
            file("task.html")
          }
        }
      }
      dir(TEST_HYPERSKILL_PROJECT_NAME) {
        dir("task") {
          dir("src") {
            file("Task.kt", "stage 1")
          }
          dir("test") {
            file("Tests1.kt", "stage 1 test")
          }
        }
        dir(testStageName(1)) {
          file("task.html")
        }
        dir(testStageName(2)) {
          file("task.html")
        }
      }
      file("build.gradle")
      file("settings.gradle")
    }
    fileTree.assertEquals(LightPlatformTestCase.getSourceRoot(), myFixture)
  }

  @Test
  fun `test failure to show the new project dialog is returned as an error`() {
    val failure = NoClassDefFoundError("com/goide/sdk/combobox/GoSdkChooserCombo")
    mockProjectOpener.newProjectFailure = failure

    var result: Result<Boolean, CourseValidationResult>? = null
    val loggedError = LoggedErrorProcessor.executeAndReturnLoggedError {
      result = mockProjectOpener.open(HyperskillOpenInIdeRequestHandler, HyperskillOpenProjectStageRequest(1, 1))
    }

    assertSame(failure, loggedError)
    val expectedError = ValidationErrorMessage(EduCoreBundle.message("error.failed.to.open.course", TEST_HYPERSKILL_PROJECT_NAME))
    assertEquals(expectedError, (result as? Err)?.error)
  }
}