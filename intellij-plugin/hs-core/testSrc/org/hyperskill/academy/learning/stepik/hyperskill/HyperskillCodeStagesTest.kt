package org.hyperskill.academy.learning.stepik.hyperskill

import com.intellij.openapi.fileTypes.PlainTextLanguage
import org.hyperskill.academy.learning.EduTestCase
import org.hyperskill.academy.learning.courseDir
import org.hyperskill.academy.learning.courseFormat.EduFormatNames
import org.hyperskill.academy.learning.courseFormat.EduFormatNames.TASK
import org.hyperskill.academy.learning.courseFormat.ext.configurator
import org.hyperskill.academy.learning.courseFormat.ext.getDir
import org.hyperskill.academy.learning.courseFormat.ext.getText
import org.hyperskill.academy.learning.findTask
import org.junit.Test

/**
 * Stages of some Hyperskill projects are code tasks, e.g., the C++ project from ALT-11074
 */
class HyperskillCodeStagesTest : EduTestCase() {

  @Test
  fun `test code task stage uses framework lesson content directory`() {
    val course = hyperskillCourseWithFiles(language = PlainTextLanguage.INSTANCE) {
      frameworkLesson(LESSON_NAME) {
        codeTask("stage1", stepId = 1) {
          taskFile("src/main.txt", "first stage code")
        }
        codeTask("stage2", stepId = 2) {
          taskFile("src/main.txt", "second stage code")
        }
      }
    }
    val stage = course.findTask(LESSON_NAME, "stage1")

    assertEquals(TASK, stage.getDir(project.courseDir)?.name)
    // The code of a code task is what is submitted to Hyperskill
    val codeFile = course.configurator?.getCodeTaskFile(project, stage)
    assertEquals("first stage code", codeFile?.getText(project))
  }

  @Test
  fun `test code task outside framework lesson uses its own directory`() {
    val course = hyperskillCourseWithFiles(language = PlainTextLanguage.INSTANCE) {
      lesson(LESSON_NAME) {
        codeTask("problem", stepId = 1) {
          taskFile("src/main.txt", "problem code")
        }
      }
    }
    val problem = course.findTask(LESSON_NAME, "problem")

    assertEquals("problem", problem.getDir(project.courseDir)?.name)
    assertEquals("problem code", course.configurator?.getCodeTaskFile(project, problem)?.getText(project))
  }

  @Test
  fun `test C++ requests are recognized by both language names`() {
    // Projects come with `cpp`, steps with `c++`
    assertEquals(EduFormatNames.CPP, HyperskillLanguages.getLanguageIdAndVersion("cpp")?.first)
    assertEquals(EduFormatNames.CPP, HyperskillLanguages.getLanguageIdAndVersion("c++")?.first)
  }

  companion object {
    private const val LESSON_NAME = "lesson"
  }
}
