package org.hyperskill.academy.learning.stepik.hyperskill.update

import com.intellij.openapi.application.runWriteAction
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.testFramework.PlatformTestUtil
import org.hyperskill.academy.coursecreator.yaml.createConfigFiles
import org.hyperskill.academy.learning.StudyTaskManager
import org.hyperskill.academy.learning.course
import org.hyperskill.academy.learning.courseDir
import org.hyperskill.academy.learning.courseFormat.CheckStatus
import org.hyperskill.academy.learning.courseFormat.EduFormatNames.HYPERSKILL_TOPICS
import org.hyperskill.academy.learning.courseFormat.InMemoryTextualContents
import org.hyperskill.academy.learning.courseFormat.copy
import org.hyperskill.academy.learning.courseFormat.ext.getDir
import org.hyperskill.academy.learning.courseFormat.ext.getVirtualFile
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.courseFormat.tasks.EduTask
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.courseFormat.tasks.UnsupportedTask
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillConnector
import org.hyperskill.academy.learning.stepik.hyperskill.api.MockHyperskillConnector
import org.hyperskill.academy.learning.stepik.hyperskill.hyperskillCourseWithFiles
import org.hyperskill.academy.learning.yaml.YamlDeepLoader
import org.hyperskill.academy.learning.yaml.YamlTestCase
import org.junit.Test

/** What a check for updates does to the problems of a project that was closed and opened again */
class ReopenedProblemsUpdateTest : YamlTestCase() {

  private lateinit var serverProblem: Task

  private val problem: Task get() = findTask(0, 0, 0)

  private var solution: String
    get() = VfsUtil.loadText(problem.taskFiles.getValue(SOLUTION_FILE).getVirtualFile(project)!!)
    set(text) = runWriteAction { VfsUtil.saveText(problem.taskFiles.getValue(SOLUTION_FILE).getVirtualFile(project)!!, text) }

  override fun setUp() {
    super.setUp()
    hyperskillCourseWithFiles(projectId = null) {
      section(HYPERSKILL_TOPICS) {
        lesson("topic") {
          eduTask("Is it right?", stepId = 1, taskDescription = "What to do\r\nin this problem") {
            taskFile(SOLUTION_FILE, "template")
          }
        }
      }
    }
    serverProblem = problem.copy().apply {
      name = "Is it right?"
      // A copy has no texts of the files
      taskFiles.getValue(SOLUTION_FILE).contents = InMemoryTextualContents("template")
    }
    val connector = HyperskillConnector.getInstance() as MockHyperskillConnector
    connector.withResponseHandler(testRootDisposable) { _, path ->
      if (path.startsWith("/api/steps?")) connector.mockResponseFromTask(serverProblem) {} else null
    }
    // Takes what the server has instead of what the test has made up
    assertTrue(checkForUpdates())
  }

  @Test
  fun `test unfinished solution and status stay when nothing has changed on the server`() {
    solution = "unfinished solution"
    problem.status = CheckStatus.Failed
    reopenProject()

    val isUpdated = checkForUpdates()

    assertEquals("unfinished solution", solution)
    assertEquals(CheckStatus.Failed, problem.status)
    assertFalse("There was nothing to update", isUpdated)
  }

  @Test
  fun `test new description and title come to the reopened project once`() {
    reopenProject()
    serverProblem.descriptionText = "Another text"
    serverProblem.name = "Is it wrong?"

    assertTrue(checkForUpdates())
    assertTrue("Another text" in problem.descriptionText)
    assertEquals("Is it wrong?", problem.presentableName)

    reopenProject()
    assertFalse("The update has already been here", checkForUpdates())
    assertEquals("Is it wrong?", problem.presentableName)
  }

  @Test
  fun `test problem that has become supported stays supported in the reopened project`() {
    // The plugin didn't support the problem when the learner opened it. Such problems aren't loaded with a reopened project
    val lesson = problem.lesson
    val unsupportedProblem = UnsupportedTask("task1").apply { id = 1; index = 1; parent = lesson }
    runWriteAction { problem.getDir(project.courseDir)!!.rename(this, "task1") }
    lesson.removeItem(problem)
    lesson.addItem(unsupportedProblem)

    assertTrue(checkForUpdates())
    assertInstanceOf(problem, EduTask::class.java)

    reopenProject()
    assertInstanceOf(problem, EduTask::class.java)
    assertEquals("task1", problem.name)
    assertEquals("Is it right?", problem.presentableName)
    assertEquals("template", solution)
    assertFalse("The update has already been here", checkForUpdates())
  }

  private fun reopenProject() {
    createConfigFiles(project)
    StudyTaskManager.getInstance(project).course = YamlDeepLoader.loadCourse(project)
  }

  private fun checkForUpdates(): Boolean {
    var result: Boolean? = null
    HyperskillCourseUpdater(project, project.course as HyperskillCourse).updateCourse { isUpdated -> result = isUpdated }
    PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
    return checkNotNull(result) { "The check for updates hasn't finished" }
  }

  companion object {
    private const val SOLUTION_FILE = "Task.txt"
  }
}
