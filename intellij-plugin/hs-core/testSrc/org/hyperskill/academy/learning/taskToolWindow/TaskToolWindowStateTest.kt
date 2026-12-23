package org.hyperskill.academy.learning.taskToolWindow

import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.testFramework.executeSomeCoroutineTasksAndDispatchAllInvocationEvents
import org.hyperskill.academy.learning.EduTestCase
import org.hyperskill.academy.learning.actions.EduActionUtils.getCurrentTask
import org.hyperskill.academy.learning.courseFormat.Course
import org.hyperskill.academy.learning.findTask
import org.hyperskill.academy.learning.navigation.NavigationUtils
import org.hyperskill.academy.learning.taskToolWindow.ui.TaskToolWindowFactory.Companion.STUDY_TOOL_WINDOW
import org.hyperskill.academy.learning.taskToolWindow.ui.TaskToolWindowView
import org.junit.Test

class TaskToolWindowStateTest : EduTestCase() {

  override fun setUp() {
    super.setUp()
    // It's important to use production implementation of `FileEditorManager` because they emit events differently
    // and this test checks how the corresponding listeners work
    setProductionFileEditorManager()
    registerTaskDescriptionToolWindow()
  }

  @Test
  fun `open task tool window on first task file opening`() {
    // given
    val course = createTestCourse()
    val toolWindow = getTaskToolWindow()

    // when
    openFileInEditor(findFile("lesson1/task1/taskFile1.txt"))

    // then
    assertEquals(TaskToolWindowView.getInstance(project).currentTask, course.findTask("lesson1", "task1"))
    assertTrue("Task tool window should be shown", toolWindow.isVisible)
  }

  @Test
  fun `do not reopen task tool window on selection another task file of the same task`() {
    // given
    val course = createTestCourse()
    val toolWindow = getTaskToolWindow()

    // when
    openFileInEditor(findFile("lesson1/task1/taskFile1.txt"))
    toolWindow.hide()
    openFileInEditor(findFile("lesson1/task1/taskFile2.txt"))

    // then
    assertEquals(TaskToolWindowView.getInstance(project).currentTask, course.findTask("lesson1", "task1"))
    assertFalse("Task tool window should not be shown", toolWindow.isVisible)
  }

  @Test
  fun `do not reopen task tool window on selection another task file of another task`() {
    // given
    val course = createTestCourse()
    val toolWindow = getTaskToolWindow()

    // when
    openFileInEditor(findFile("lesson1/task1/taskFile1.txt"))
    openFileInEditor(findFile("lesson1/task2/taskFile3.txt"))
    toolWindow.hide()
    openFileInEditor(findFile("lesson1/task1/taskFile1.txt"))

    // then
    assertEquals(TaskToolWindowView.getInstance(project).currentTask, course.findTask("lesson1", "task1"))
    assertFalse("Task tool window should not be shown", toolWindow.isVisible)
  }

  @Test
  fun `reopen task tool window on opening task file of non-current task`() {
    // given
    val course = createTestCourse()
    val toolWindow = getTaskToolWindow()

    // when
    openFileInEditor(findFile("lesson1/task1/taskFile1.txt"))
    toolWindow.hide()
    openFileInEditor(findFile("lesson1/task2/taskFile3.txt"))

    // then
    assertEquals(TaskToolWindowView.getInstance(project).currentTask, course.findTask("lesson1", "task2"))
    assertTrue("Task tool window should be shown", toolWindow.isVisible)
  }

  @Test
  fun `do not open task description on opening non-task file`() {
    // given
    createTestCourse()
    val toolWindow = getTaskToolWindow()

    // when
    openFileInEditor(findFile("additionalFile.txt"))

    // then
    assertEquals(TaskToolWindowView.getInstance(project).currentTask, null)
    assertFalse("Task tool window should not be shown", toolWindow.isVisible)
  }

  @Test
  fun `do not change current task on opening non-task file`() {
    // given
    val course = createTestCourse()
    val toolWindow = getTaskToolWindow()

    // when
    openFileInEditor(findFile("lesson1/task1/taskFile1.txt"))
    openFileInEditor(findFile("additionalFile.txt"))

    // then
    assertEquals(TaskToolWindowView.getInstance(project).currentTask, course.findTask("lesson1", "task1"))
    assertTrue("Task tool window should be shown", toolWindow.isVisible)
  }

  @Test
  fun `closing task file doesn't close tool window and changes current task`() {
    // given
    val course = createTestCourse()
    val toolWindow = getTaskToolWindow()

    // when
    openFileInEditor(findFile("lesson1/task1/taskFile1.txt"))
    openFileInEditor(findFile("lesson1/task2/taskFile3.txt"))
    closeFile(findFile("lesson1/task2/taskFile3.txt"))

    // then
    assertEquals(TaskToolWindowView.getInstance(project).currentTask, course.findTask("lesson1", "task1"))
    assertTrue("Task tool window should be shown", toolWindow.isVisible)
  }

  @Test
  fun `closing task file doesn't open tool window and changes current task`() {
    // given
    val course = createTestCourse()
    val toolWindow = getTaskToolWindow()

    // when
    openFileInEditor(findFile("lesson1/task1/taskFile1.txt"))
    openFileInEditor(findFile("lesson1/task2/taskFile3.txt"))
    toolWindow.hide()
    closeFile(findFile("lesson1/task2/taskFile3.txt"))

    // then
    assertEquals(TaskToolWindowView.getInstance(project).currentTask, course.findTask("lesson1", "task1"))
    assertFalse("Task tool window should not be shown", toolWindow.isVisible)
  }

  @Test
  fun `closing last task file doesn't close tool window and keeps current task`() {
    // given
    val course = createTestCourse()
    val toolWindow = getTaskToolWindow()

    // when
    openFileInEditor(findFile("lesson1/task1/taskFile1.txt"))
    closeFile(findFile("lesson1/task1/taskFile1.txt"))

    // then
    val task = course.findTask("lesson1", "task1")
    assertEquals(task, TaskToolWindowView.getInstance(project).currentTask)
    assertEquals("The buttons of the tool window should work with the task it shows", task, project.getCurrentTask())
    assertTrue("Task tool window should be shown", toolWindow.isVisible)
  }

  @Test
  fun `reopen task tool window on opening the first file`() {
    // given
    val course = createTestCourse()
    val toolWindow = getTaskToolWindow()

    // when
    openFileInEditor(findFile("lesson1/task1/taskFile1.txt"))
    closeFile(findFile("lesson1/task1/taskFile1.txt"))
    toolWindow.hide()
    openFileInEditor(findFile("lesson1/task1/taskFile1.txt"))

    // then
    assertEquals(course.findTask("lesson1", "task1"), TaskToolWindowView.getInstance(project).currentTask)
    assertTrue("Task tool window should be shown", toolWindow.isVisible)
  }

  @Test
  fun `the task in the tool window stays current while a non-task file is selected`() {
    // given
    val course = createTestCourse()

    // when
    openFileInEditor(findFile("lesson1/task1/taskFile1.txt"))
    openFileInEditor(findFile("additionalFile.txt"))

    // then
    assertEquals(course.findTask("lesson1", "task1"), project.getCurrentTask())
  }

  @Test
  fun `closing non-task file doesn't change state`() {
    // given
    val course = createTestCourse()
    val toolWindow = getTaskToolWindow()

    // when
    openFileInEditor(findFile("lesson1/task1/taskFile1.txt"))
    openFileInEditor(findFile("additionalFile.txt"))
    closeFile(findFile("additionalFile.txt"))

    // then
    assertEquals(TaskToolWindowView.getInstance(project).currentTask, course.findTask("lesson1", "task1"))
    assertTrue("Task tool window should be shown", toolWindow.isVisible)
  }

  @Test
  fun `open task without visible files`() {
    // given
    val course = createTestCourse()
    val toolWindow = getTaskToolWindow()
    openFileInEditor(findFile("lesson1/task1/taskFile1.txt"))
    toolWindow.hide()

    // when
    NavigationUtils.navigateToTask(project, course.findTask("lesson1", "task3"))
    executeSomeCoroutineTasksAndDispatchAllInvocationEvents(project)

    // then
    assertEquals(course.findTask("lesson1", "task3"), TaskToolWindowView.getInstance(project).currentTask)
    assertTrue("Task tool window should be shown", toolWindow.isVisible)
  }

  private fun createTestCourse(): Course = courseWithFiles {
    lesson("lesson1") {
      eduTask("task1") {
        taskFile("taskFile1.txt")
        taskFile("taskFile2.txt")
      }
      eduTask("task2") {
        taskFile("taskFile3.txt")
        taskFile("taskFile4.txt")
      }
      eduTask("task3") {
        taskFile("taskFile5.txt", visible = false)
      }
    }
    additionalFile("additionalFile.txt")
  }

  private fun getTaskToolWindow(): ToolWindow = ToolWindowManager.getInstance(project).getToolWindow(STUDY_TOOL_WINDOW)
                                                ?: error("Failed to find a tool window with $STUDY_TOOL_WINDOW id")

  private fun openFileInEditor(file: VirtualFile) {
    myFixture.openFileInEditor(file)
    // Since we use async production implementation of `FileEditorManager` instead of sync test implementation,
    // we need to wait when all events are processed
    executeSomeCoroutineTasksAndDispatchAllInvocationEvents(project)
  }

  private fun closeFile(file: VirtualFile) {
    FileEditorManager.getInstance(project).closeFile(file)
    // Since we use async production implementation of `FileEditorManager` instead of sync test implementation,
    // we need to wait when all events are processed
    executeSomeCoroutineTasksAndDispatchAllInvocationEvents(project)
  }
}
