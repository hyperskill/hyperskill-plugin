package org.hyperskill.academy.learning.actions

import com.intellij.diff.chains.SimpleDiffRequestChain
import com.intellij.diff.contents.DocumentContent
import com.intellij.diff.contents.EmptyContent
import com.intellij.diff.editor.ChainDiffVirtualFile
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.application.runWriteAction
import com.intellij.openapi.ui.TestDialog
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.readText
import com.jetbrains.rd.util.first
import org.hyperskill.academy.learning.*
import org.hyperskill.academy.learning.courseFormat.ext.allTasks
import org.hyperskill.academy.learning.courseFormat.ext.getDir
import org.hyperskill.academy.learning.courseFormat.ext.getVirtualFile
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.framework.impl.FrameworkLessonManagerImpl
import org.hyperskill.academy.learning.framework.impl.FrameworkStorage
import org.hyperskill.academy.learning.framework.impl.getStorageRef
import org.hyperskill.academy.learning.framework.storage.FileEntry
import org.hyperskill.academy.learning.framework.ui.HistoryLinkHandler
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.junit.Test
import java.io.File

class ApplyCodeActionTest : EduActionTestCase() {

  @Test
  fun `test apply code not visible and not enabled by default`() {
    testAction(ApplyCodeAction.ACTION_ID, context = null, shouldBeEnabled = false, shouldBeVisible = false)
  }

  @Test
  fun `test apply code not visible and not enabled with wrong context`() {
    testAction(
      ApplyCodeAction.ACTION_ID, context = dataContext(
        ChainDiffVirtualFile(
          simpleDiffRequestChain(project), "Regular Chain Diff Virtual File"
        )
      ), shouldBeEnabled = false, shouldBeVisible = false
    )
  }

  @Test
  fun `test apply code with empty list of virtual file path`() {
    val diffChain = simpleDiffRequestChain(project).apply {
      putUserData(ApplyCodeAction.VIRTUAL_FILE_PATH_LIST, listOf())
    }
    val diffVirtualFile = ChainDiffVirtualFile(diffChain, "")
    val dataContext =
      SimpleDataContext.builder().add(CommonDataKeys.VIRTUAL_FILE, diffVirtualFile).add(CommonDataKeys.PROJECT, project).build()

    withNotificationCheck(project, testRootDisposable, { notificationShown, notificationText ->
      assertTrue(notificationShown)
      assertEquals(EduCoreBundle.message("action.HyperskillEducational.Student.ApplyCode.notification.failed.text"), notificationText)
    }) {
      withTestDialog(TestDialog.YES) {
        testAction(ApplyCodeAction.ACTION_ID, context = dataContext)
      }
    }
  }

  @Test
  fun `test apply code with list of wrong virtual file path`() {
    val diffChain = simpleDiffRequestChain(project).apply {
      putUserData(ApplyCodeAction.VIRTUAL_FILE_PATH_LIST, listOf("src/wrong/path/nonExistingFile.kt"))
    }
    val diffVirtualFile = ChainDiffVirtualFile(diffChain, "")
    val dataContext =
      SimpleDataContext.builder().add(CommonDataKeys.VIRTUAL_FILE, diffVirtualFile).add(CommonDataKeys.PROJECT, project).build()

    withNotificationCheck(project, testRootDisposable, { notificationShown, notificationText ->
      assertTrue(notificationShown)
      assertEquals(EduCoreBundle.message("action.HyperskillEducational.Student.ApplyCode.notification.failed.text"), notificationText)
    }) {
      withTestDialog(TestDialog.YES) {
        testAction(ApplyCodeAction.ACTION_ID, context = dataContext)
      }
    }
  }

  @Test
  fun `test apply code`() {
    val course = courseWithFiles {
      lesson("lesson1") {
        eduTask("task1") {
          taskFile("taskFile1.txt", CURRENT_CONTENT)
        }
      }
    }
    val taskVirtualFile = course.allTasks.first().taskFiles.first().value.getVirtualFile(project) ?: error("No virtual file")
    val diffChain = simpleDiffRequestChain(project, CURRENT_CONTENT, NEW_CONTENT).apply {
      putUserData(ApplyCodeAction.VIRTUAL_FILE_PATH_LIST, listOf(taskVirtualFile.path))
    }
    val diffVirtualFile = ChainDiffVirtualFile(diffChain, "Diff")
    val dataContext =
      SimpleDataContext.builder().add(CommonDataKeys.VIRTUAL_FILE, diffVirtualFile).add(CommonDataKeys.PROJECT, project).build()

    withNotificationCheck(project, testRootDisposable, { notificationShown, notificationText ->
      assertTrue(notificationShown)
      assertEquals(EduCoreBundle.message("action.HyperskillEducational.Student.ApplyCode.notification.success.text"), notificationText)
    }) {
      withTestDialog(TestDialog.YES) {
        testAction(ApplyCodeAction.ACTION_ID, context = dataContext)
      }
    }

    val actualText = course.allTasks.first().taskFiles.first().value.getVirtualFile(project)?.readText()
    assertEquals(NEW_CONTENT, actualText)
  }

  @Test
  fun `test history diff shows modified, added and deleted files`() {
    val task = createHistoryCourse()
    val taskDir = task.getDir(project.courseDir)!!

    val diffChain = historyDiff(task, SNAPSHOT_WITH_CHANGES)

    // Same.txt is identical, hidden test files are not shown
    assertEquals(
      listOf(
        listOf("main now", "main before"),
        listOf("added", null),
        listOf(null, "deleted"),
        listOf(null, "nested")
      ),
      diffChain.contentTexts()
    )
    assertEquals(
      listOf(
        task.getTaskFile("src/Main.txt")!!.getVirtualFile(project)!!.path,
        task.getTaskFile("src/Added.txt")!!.getVirtualFile(project)!!.path,
        "${taskDir.path}/src/Deleted.txt",
        "${taskDir.path}/src/sub/Nested.txt"
      ),
      diffChain.getUserData(ApplyCodeAction.VIRTUAL_FILE_PATH_LIST)
    )
  }

  @Test
  fun `test history diff of a snapshot equal to the disk shows identical files`() {
    val task = createHistoryCourse()

    val diffChain = historyDiff(
      task, mapOf(
        "src/Main.txt" to FileEntry("main now"),
        "src/Same.txt" to FileEntry("same"),
        "src/Added.txt" to FileEntry("added"),
        "tests/Tests.txt" to FileEntry.create("tests before", visible = false, editable = false, propagatable = false)
      )
    )

    assertEquals(
      listOf(listOf("main now", "main now"), listOf("same", "same"), listOf("added", "added")),
      diffChain.contentTexts()
    )
    assertEquals(
      listOf("src/Main.txt", "src/Same.txt", "src/Added.txt").map { task.getTaskFile(it)!!.getVirtualFile(project)!!.path },
      diffChain.getUserData(ApplyCodeAction.VIRTUAL_FILE_PATH_LIST)
    )
  }

  @Test
  fun `test apply code from history restores deleted files and keeps added ones`() {
    val task = createHistoryCourse()
    val taskDir = task.getDir(project.courseDir)!!
    val diffChain = historyDiff(task, SNAPSHOT_WITH_CHANGES)

    withVirtualFileListener(project, task.course, testRootDisposable) {
      applyCode(diffChain, expectSuccess = true)
    }

    assertEquals("main before", taskDir.findFileByRelativePath("src/Main.txt")!!.readText())
    assertEquals("same", taskDir.findFileByRelativePath("src/Same.txt")!!.readText())
    assertEquals("added", taskDir.findFileByRelativePath("src/Added.txt")!!.readText())
    assertEquals("deleted", taskDir.findFileByRelativePath("src/Deleted.txt")!!.readText())
    assertEquals("nested", taskDir.findFileByRelativePath("src/sub/Nested.txt")!!.readText())
    for (path in listOf("src/Deleted.txt", "src/sub/Nested.txt")) {
      val taskFile = task.getTaskFile(path) ?: error("`$path` is not registered in the task")
      assertTrue("`$path` must be learner-created", taskFile.isLearnerCreated)
    }
  }

  @Test
  fun `test apply code from history restores a file the learner deleted`() {
    val task = createHistoryCourse()
    val taskDir = task.getDir(project.courseDir)!!
    withVirtualFileListener(project, task.course, testRootDisposable) {
      // In the IDE, deleting a file removes it from the task
      runWriteAction { taskDir.findFileByRelativePath("src/Main.txt")!!.delete(this) }
      assertNull(task.getTaskFile("src/Main.txt"))

      val diffChain = historyDiff(
        task, mapOf(
          "src/Main.txt" to FileEntry("main before"),
          "src/Same.txt" to FileEntry("same"),
          "src/Added.txt" to FileEntry("added")
        )
      )
      assertEquals(listOf(listOf(null, "main before")), diffChain.contentTexts())
      applyCode(diffChain, expectSuccess = true)
    }

    assertEquals("main before", taskDir.findFileByRelativePath("src/Main.txt")!!.readText())
    assertTrue(task.getTaskFile("src/Main.txt")!!.isLearnerCreated)
  }

  @Test
  fun `test apply code keeps the task file of a file deleted outside the IDE`() {
    val task = createHistoryCourse()
    val taskDir = task.getDir(project.courseDir)!!
    val authorTaskFile = task.getTaskFile("src/Main.txt")!!
    // Without the IDE's file listener, as for a file deleted outside the IDE, the task keeps the file
    runWriteAction { taskDir.findFileByRelativePath("src/Main.txt")!!.delete(this) }

    val diffChain = historyDiff(task, mapOf("src/Main.txt" to FileEntry("main before")))
    applyCode(diffChain, expectSuccess = true)

    assertEquals("main before", taskDir.findFileByRelativePath("src/Main.txt")!!.readText())
    assertSame(authorTaskFile, task.getTaskFile("src/Main.txt"))
    assertFalse(authorTaskFile.isLearnerCreated)
  }

  private fun createHistoryCourse(): Task {
    val course = courseWithFiles {
      frameworkLesson("lesson1") {
        eduTask("task1") {
          taskFile("src/Main.txt", "main now")
          taskFile("src/Same.txt", "same")
          taskFile("src/Added.txt", "added")
          taskFile("tests/Tests.txt", "tests now", visible = false)
        }
      }
    }
    return course.allTasks.single()
  }

  private fun historyDiff(task: Task, snapshot: Map<String, FileEntry>): SimpleDiffRequestChain {
    val storage = FrameworkStorage(createStorageDir().toPath().resolve("storage"), FrameworkLessonManagerImpl.VERSION)
    Disposer.register(testRootDisposable, storage)
    storage.saveSnapshot(task.getStorageRef(), snapshot, message = "Snapshot")
    val commitHash = storage.resolveRef(task.getStorageRef())!!
    return HistoryLinkHandler(project, task, storage).createDiffRequestChain(commitHash) ?: error("No diff for the snapshot")
  }

  private fun createStorageDir(): File = FileUtil.createTempDirectory("history", null).also { dir ->
    Disposer.register(testRootDisposable) { FileUtil.delete(dir) }
  }

  /** The texts of the two sides of each request, null for a side without a file */
  private fun SimpleDiffRequestChain.contentTexts(): List<List<String?>> = requests.map { producer ->
    val wrapper = producer as SimpleDiffRequestChain.DiffRequestProducerWrapper
    (wrapper.request as SimpleDiffRequest).contents.map { content ->
      when (content) {
        is EmptyContent -> null
        else -> (content as DocumentContent).document.text
      }
    }
  }

  private fun applyCode(diffChain: SimpleDiffRequestChain, expectSuccess: Boolean) {
    val dataContext = SimpleDataContext.builder()
      .add(CommonDataKeys.VIRTUAL_FILE, ChainDiffVirtualFile(diffChain, "Diff"))
      .add(CommonDataKeys.PROJECT, project)
      .build()
    val expectedText = if (expectSuccess) "success" else "failed"
    withNotificationCheck(project, testRootDisposable, { notificationShown, notificationText ->
      assertTrue(notificationShown)
      assertEquals(EduCoreBundle.message("action.HyperskillEducational.Student.ApplyCode.notification.$expectedText.text"), notificationText)
    }) {
      withTestDialog(TestDialog.YES) {
        testAction(ApplyCodeAction.ACTION_ID, context = dataContext)
      }
    }
  }

  companion object {
    private val SNAPSHOT_WITH_CHANGES = mapOf(
      "src/Main.txt" to FileEntry("main before"),
      "src/Same.txt" to FileEntry("same"),
      "src/Deleted.txt" to FileEntry("deleted"),
      "src/sub/Nested.txt" to FileEntry("nested"),
      "tests/Tests.txt" to FileEntry.create("tests before", visible = false, editable = false, propagatable = false),
      "tests/Deleted.txt" to FileEntry.create("deleted test", visible = false, editable = false, propagatable = false)
    )

    private const val CURRENT_CONTENT = "Some Content"
    private const val NEW_CONTENT = "New Content"
  }
}
