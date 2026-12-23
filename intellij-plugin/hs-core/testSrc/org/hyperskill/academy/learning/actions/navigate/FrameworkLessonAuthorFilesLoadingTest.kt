package org.hyperskill.academy.learning.actions.navigate

import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.vfs.VfsUtil
import org.hyperskill.academy.learning.*
import org.hyperskill.academy.learning.actions.NextTaskAction
import org.hyperskill.academy.learning.actions.PreviousTaskAction
import org.hyperskill.academy.learning.configurators.FakeGradleBasedLanguage
import org.hyperskill.academy.learning.courseFormat.Course
import org.hyperskill.academy.learning.courseFormat.FrameworkLesson
import org.hyperskill.academy.learning.courseFormat.JSON_FORMAT_VERSION
import org.hyperskill.academy.learning.framework.FrameworkLessonManager
import org.hyperskill.academy.learning.framework.impl.FrameworkLessonManagerImpl
import org.hyperskill.academy.learning.navigation.NavigationUtils
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillConnector
import org.hyperskill.academy.learning.stepik.hyperskill.api.MockHyperskillConnector
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The author's files (tests and hidden files) of the stages are only in memory, so after a restart of the IDE they have
 * to be loaded again. The UI thread must not wait for the server meanwhile.
 */
class FrameworkLessonAuthorFilesLoadingTest : NavigationTestBase() {

  private val mockConnector: MockHyperskillConnector get() = HyperskillConnector.getInstance() as MockHyperskillConnector
  private val frameworkLessonManager get() = FrameworkLessonManager.getInstance(project) as FrameworkLessonManagerImpl

  private val serverMayAnswer = CountDownLatch(1)

  @Volatile
  private var isServerAnswered = false

  override fun tearDown() {
    try {
      serverMayAnswer.countDown()
    }
    finally {
      super.tearDown()
    }
  }

  @Test
  fun `test saving files after a restart does not wait for the server`() {
    val course = createFrameworkCourse()
    withVirtualFileListener(course) {
      course.findTask("lesson1", "task1").openTaskFileInEditor("src/Task.kt")
      testAction(NextTaskAction.ACTION_ID)

      restartWithStalledServer()
      course.findTask("lesson1", "task2").openTaskFileInEditor("src/Task.kt")
      myFixture.type("fun bar() {}\n")
      FileDocumentManager.getInstance().saveAllDocuments()
    }

    assertFalse("Saving waited for the server", isServerAnswered)
    assertEquals(
      mapOf(
        "src/Task.kt" to "fun bar() {}\nfun foo() {}",
        "src/TaskTest.kt" to "fun fooTest() {}",
        "test/Tests2.kt" to "fun tests2() {}"
      ),
      course.savedState("task2")
    )
  }

  @Test
  fun `test going to a visited stage after a restart does not wait for the server`() {
    val course = createFrameworkCourse()
    withVirtualFileListener(course) {
      course.findTask("lesson1", "task1").openTaskFileInEditor("src/Task.kt")
      testAction(NextTaskAction.ACTION_ID)

      restartWithStalledServer()
      testAction(PreviousTaskAction.ACTION_ID)
    }

    assertFalse("Going to another stage waited for the server", isServerAnswered)
    fileTree {
      dir("lesson1") {
        dir("task") {
          dir("src") {
            file("Task.kt", "fun foo() {}")
            file("TaskTest.kt", "fun fooTest() {}")
          }
          dir("test") {
            file("Tests1.kt", "fun tests1() {}")
          }
        }
        dir("task1") { file("task.html") }
        dir("task2") { file("task.html") }
        dir("task3") { file("task.html") }
      }
      file("build.gradle")
      file("settings.gradle")
    }.assertEquals(rootDir, myFixture)
  }

  @Test
  fun `test saving files after a restart keeps changes in a template file with a test-like name`() {
    val course = createFrameworkCourse()
    withVirtualFileListener(course) {
      course.findTask("lesson1", "task1").openTaskFileInEditor("src/Task.kt")
      testAction(NextTaskAction.ACTION_ID)

      restartWithStalledServer()
      course.findTask("lesson1", "task2").openTaskFileInEditor("src/TaskTest.kt")
      myFixture.type("fun bar() {}\n")
      FileDocumentManager.getInstance().saveAllDocuments()
    }

    assertEquals("fun bar() {}\nfun fooTest() {}", course.savedState("task2")["src/TaskTest.kt"])
  }

  @Test
  fun `test going to a new stage after a restart takes its test files from the server`() {
    val course = createFrameworkCourse()
    withVirtualFileListener(course) {
      course.findTask("lesson1", "task1").openTaskFileInEditor("src/Task.kt")

      val requests = restartWithServerFiles()
      testAction(NextTaskAction.ACTION_ID)
      assertEquals("fun serverTests702() {}", readTestFile(2))
      testAction(NextTaskAction.ACTION_ID)
      assertEquals("fun serverTests703() {}", readTestFile(3))

      assertEquals("All stages are loaded with one request", listOf("701,702,703"), requests)
    }
  }

  @Test
  fun `test preloaded files are not requested again`() {
    val course = createFrameworkCourse()
    withVirtualFileListener(course) {
      course.findTask("lesson1", "task1").openTaskFileInEditor("src/Task.kt")

      val requests = restartWithServerFiles()
      val lesson = course.getLesson("lesson1") as FrameworkLesson
      val loading = listOf(
        frameworkLessonManager.preloadOriginalTestFiles(lesson),
        // The first loading may still be running
        frameworkLessonManager.preloadOriginalTestFiles(lesson)
      )
      loading.forEach { it.get(SERVER_TIMEOUT_SECONDS, TimeUnit.SECONDS) }

      testAction(NextTaskAction.ACTION_ID)
      assertEquals("fun serverTests702() {}", readTestFile(2))
      assertEquals(listOf("701,702,703"), requests)
    }
  }

  @Test
  fun `test jump over stages without an answer from the server asks it once and takes local files`() {
    val course = createFrameworkCourse()
    val requests = CopyOnWriteArrayList<String>()
    mockConnector.withResponseHandler(testRootDisposable) { request, _ ->
      if (request.pathWithoutPrams != "/api/steps") return@withResponseHandler null
      requests += request.requestUrl!!.queryParameter("ids")!!
      MockResponseFactory.notFound()
    }
    withVirtualFileListener(course) {
      val task1 = course.findTask("lesson1", "task1")
      task1.openTaskFileInEditor("src/Task.kt")
      frameworkLessonManager.forgetLoadedFiles()
      NavigationUtils.navigateToTask(project, course.findTask("lesson1", "task3"), task1)
    }

    assertEquals("fun tests3() {}", readTestFile(3))
    assertEquals(listOf("701,702,703"), requests)
  }

  private fun readTestFile(index: Int): String = VfsUtil.loadText(findFile("lesson1/task/test/Tests$index.kt"))

  /** The server has other test files than the course. Returns the ids of the requested steps, one item per request */
  private fun restartWithServerFiles(): List<String> {
    val requests = CopyOnWriteArrayList<String>()
    mockConnector.withResponseHandler(testRootDisposable) { request, _ ->
      if (request.pathWithoutPrams != "/api/steps") return@withResponseHandler null
      val ids = request.requestUrl!!.queryParameter("ids")!!
      requests += ids
      val steps = ids.split(",").joinToString { id ->
        val file = """{ "name": "test/Tests${id.toInt() - 700}.kt", "is_visible": false, "placeholders": [], "text": "fun serverTests$id() {}" }"""
        """{ "id": $id, "block": { "name": "pycharm", "options": { "format_version": $JSON_FORMAT_VERSION, "task_type": "edu", "files": [$file] } } }"""
      }
      MockResponseFactory.fromString("""{ "meta": { "page": 1, "has_next": false, "has_previous": false }, "steps": [$steps] }""")
    }
    frameworkLessonManager.forgetLoadedFiles()
    return requests
  }

  /** The server gets requests and answers none of them until the test ends or [SERVER_TIMEOUT_SECONDS] pass */
  private fun restartWithStalledServer() {
    mockConnector.withResponseHandler(testRootDisposable) { request, _ ->
      if (request.pathWithoutPrams != "/api/steps") return@withResponseHandler null
      serverMayAnswer.await(SERVER_TIMEOUT_SECONDS, TimeUnit.SECONDS)
      isServerAnswered = true
      MockResponseFactory.notFound()
    }
    frameworkLessonManager.forgetLoadedFiles()
  }

  /** What the storage holds for the task, whatever is on disk */
  private fun Course.savedState(taskName: String): Map<String, String> {
    val task = findTask("lesson1", taskName)
    val lesson = task.lesson as FrameworkLesson
    val currentTaskIndex = lesson.currentTaskIndex
    // The state of the current task is read from the disk, of any other task from the storage
    lesson.currentTaskIndex = lesson.taskList.indexOfFirst { it != task }
    try {
      return frameworkLessonManager.getTaskState(lesson, task)
    }
    finally {
      lesson.currentTaskIndex = currentTaskIndex
    }
  }

  private fun createFrameworkCourse(): Course = courseWithFiles(language = FakeGradleBasedLanguage) {
    frameworkLesson("lesson1", isTemplateBased = false) {
      for (index in 1..3) {
        eduTask("task$index", stepId = 700 + index) {
          taskFile("src/Task.kt", "fun foo() {}")
          // A file for the learner, though the storage takes it for a test by its name
          taskFile("src/TaskTest.kt", "fun fooTest() {}")
          taskFile("test/Tests$index.kt", "fun tests$index() {}")
        }
      }
    }
  }

  companion object {
    private const val SERVER_TIMEOUT_SECONDS = 5L
  }
}
