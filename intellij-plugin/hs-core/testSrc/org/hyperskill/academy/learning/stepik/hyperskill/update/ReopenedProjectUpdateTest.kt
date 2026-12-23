package org.hyperskill.academy.learning.stepik.hyperskill.update

import com.intellij.openapi.application.runWriteAction
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.testFramework.LightPlatformTestCase
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.util.Time
import com.intellij.util.concurrency.AppExecutorUtil
import org.hyperskill.academy.coursecreator.yaml.createConfigFiles
import org.hyperskill.academy.learning.StudyTaskManager
import org.hyperskill.academy.learning.actions.EduActionUtils
import org.hyperskill.academy.learning.course
import org.hyperskill.academy.learning.courseFormat.CheckStatus
import org.hyperskill.academy.learning.courseFormat.EduFormatNames.HYPERSKILL_TOPICS
import org.hyperskill.academy.learning.courseFormat.ext.getVirtualFile
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.stepik.hyperskill.hyperskillCourse
import org.hyperskill.academy.learning.stepik.hyperskill.hyperskillCourseWithFiles
import org.hyperskill.academy.learning.yaml.YamlDeepLoader
import org.hyperskill.academy.learning.yaml.YamlTestCase
import org.junit.Test
import java.util.*
import java.util.concurrent.Callable

/** Updates of a project that was generated before the IDE started, so everything about it comes from its files */
class ReopenedProjectUpdateTest : YamlTestCase() {

  private val localCourse: HyperskillCourse get() = project.course as HyperskillCourse
  private val stage: Task get() = localCourse.getProjectLesson()!!.taskList.single()
  private val problem: Task get() = localCourse.getTopicsSection()!!.lessons.single().taskList.single()
  private val oldProblem: Task get() = localCourse.getProblemsLesson()!!.taskList.single()

  override fun setUp() {
    super.setUp()
    hyperskillCourseWithFiles {
      frameworkLesson("What is it?") {
        eduTask("Stage 1: is it right?", stepId = 1, taskDescription = "Old text") {
          taskFile("src/Task.kt", "stage 1")
        }
      }
      // Where the problems were before the topics appeared
      lesson("Problems") {
        eduTask("Old problem", stepId = 3) {
          taskFile("Task.txt", "template")
        }
      }
      section(HYPERSKILL_TOPICS) {
        lesson("topic") {
          eduTask("Problem", stepId = 2) {
            taskFile("Task.txt", "template")
          }
        }
      }
    }
  }

  @Test
  fun `test solutions of problems stay when the project changes`() {
    for (task in listOf(problem, oldProblem)) {
      task.saveSolution("unfinished solution")
      task.status = CheckStatus.Failed
    }
    reopenProject()

    updateProject { hyperskillProject!!.title = "New title" }

    assertEquals("New title", localCourse.name)
    for (task in listOf(problem, oldProblem)) {
      assertEquals("unfinished solution", VfsUtil.loadText(task.solutionFile))
      assertEquals(CheckStatus.Failed, task.status)
    }
  }

  @Test
  fun `test stage whose title can not be a directory name is updated in its directory`() {
    val lessonDirName = localCourse.getProjectLesson()!!.name
    val stageDirName = stage.name
    assertNotSame("Stage 1: is it right?", stageDirName)
    reopenProject()

    updateProject {
      getProjectLesson()!!.taskList.single().apply {
        descriptionText = "New text"
        updateDate = Date(10L * Time.MINUTE)
      }
    }
    reopenProject()

    assertEquals(lessonDirName, localCourse.getProjectLesson()!!.name)
    assertEquals("What is it?", localCourse.getProjectLesson()!!.presentableName)
    assertEquals(stageDirName, stage.name)
    assertEquals("Stage 1: is it right?", stage.presentableName)
    val lessonDir = LightPlatformTestCase.getSourceRoot().findChild(lessonDirName)!!
    assertEquals(setOf("task", stageDirName), lessonDir.children.filter { it.isDirectory }.mapTo(HashSet()) { it.name })
    assertTrue("New text" in VfsUtil.loadText(lessonDir.findFileByRelativePath("$stageDirName/task.html")!!))
  }

  @Test
  fun `test new titles that can not be directory names`() {
    reopenProject()

    updateProject {
      getProjectLesson()!!.name = "What is that?"
      getProjectLesson()!!.taskList.single().apply {
        name = "Stage 1: is it wrong?"
        updateDate = Date(10L * Time.MINUTE)
      }
    }
    reopenProject()

    assertEquals("What is that?", localCourse.getProjectLesson()!!.presentableName)
    assertEquals("Stage 1: is it wrong?", stage.presentableName)
    val lessonDirs = LightPlatformTestCase.getSourceRoot().children.map { it.name }.filter { it.startsWith("What") }
    assertEquals(listOf(localCourse.getProjectLesson()!!.name), lessonDirs)
  }

  private val Task.solutionFile get() = taskFiles.getValue("Task.txt").getVirtualFile(project)!!

  private fun Task.saveSolution(text: String) = runWriteAction { VfsUtil.saveText(solutionFile, text) }

  private fun reopenProject() {
    createConfigFiles(project)
    StudyTaskManager.getInstance(project).course = YamlDeepLoader.loadCourse(project)
  }

  /** What the server has: the project only, as it knows nothing about the problems that the learner opened */
  private fun updateProject(change: HyperskillCourse.() -> Unit) {
    val remoteCourse = hyperskillCourse {
      frameworkLesson("What is it?") {
        eduTask("Stage 1: is it right?", stepId = 1, taskDescription = "Old text") {
          taskFile("src/Task.kt", "stage 1")
        }
      }
    }
    remoteCourse.change()

    // The update has steps that wait for the EDT, so it can't run on it
    val update = AppExecutorUtil.getAppExecutorService().submit(Callable {
      ProgressManager.getInstance().runProcess({
        HyperskillCourseUpdater(project, localCourse).doUpdate(remoteCourse, emptyList())
      }, EmptyProgressIndicator())
    })
    EduActionUtils.waitAndDispatchInvocationEvents(update)
    PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
  }
}
