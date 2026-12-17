package org.hyperskill.academy.learning.taskToolWindow

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.ui.ThreeComponentsSplitter
import com.intellij.openapi.util.registry.Registry
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.openapi.wm.ToolWindowType
import com.intellij.testFramework.executeSomeCoroutineTasksAndDispatchAllInvocationEvents
import com.intellij.testFramework.replaceService
import com.intellij.util.ui.UIUtil
import org.hyperskill.academy.learning.EduTestCase
import org.hyperskill.academy.learning.EduToolWindowHeadlessManager
import org.hyperskill.academy.learning.actions.EduActionUtils.getCurrentTask
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.findTask
import org.hyperskill.academy.learning.navigation.NavigationUtils
import org.hyperskill.academy.learning.stepik.hyperskill.hyperskillCourseWithFiles
import org.hyperskill.academy.learning.taskToolWindow.ui.LightColoredActionLink
import org.hyperskill.academy.learning.taskToolWindow.ui.TaskToolWindowFactory.Companion.STUDY_TOOL_WINDOW
import org.hyperskill.academy.learning.taskToolWindow.ui.TaskToolWindowView
import org.hyperskill.academy.learning.taskToolWindow.ui.check.CheckPanel
import org.junit.Test

class EditorHiderTest : EduTestCase() {

  override fun setUp() {
    super.setUp()
    setProductionFileEditorManager()
    registerTaskDescriptionToolWindow()
    Registry.get("hyperskill.hide.editor").setValue(true, testRootDisposable)
  }

  override fun tearDown() {
    try {
      PropertiesComponent.getInstance(project).unsetValue("hyperskill.step.without.editor")
    }
    catch (e: Throwable) {
      addSuppressedException(e)
    }
    finally {
      super.tearDown()
    }
  }

  override fun createCourse() {
    hyperskillCourseWithFiles {
      lesson("topic") {
        theoryTask("theory", stepId = 1) { taskFile("Main.java") }
        quizTask("question", stepId = 2) { taskFile("Main.java") }
        codeTask("problem", stepId = 3) { taskFile("Main.java") }
        quizTask("page", blockName = "html", stepId = 4) { taskFile("index.html") }
        quizTask("data", blockName = "dataset", stepId = 5) { taskFile("Main.java") }
      }
      additionalFile("notes.txt")
    }
  }

  @Test
  fun `theory and questions are opened without the editor`() {
    for (name in listOf("theory", "question")) {
      val step = open(name)
      assertEquals("No file should be opened for `$name`", emptyList<String>(), openFiles)
      assertEquals(step, TaskToolWindowView.getInstance(project).currentTask)
      assertEquals(step, project.getCurrentTask())
      assertTrue(taskToolWindow.isVisible)
      checkEditor(isShown = false)
    }
  }

  @Test
  fun `steps solved in the editor bring it back`() {
    for (name in listOf("problem", "page", "data")) {
      open("theory")
      checkEditor(isShown = false)

      val step = open(name)
      assertEquals("The file of `$name` should be opened", 1, openFiles.size)
      assertEquals(step, TaskToolWindowView.getInstance(project).currentTask)
      checkEditor(isShown = true)
    }
  }

  @Test
  fun `the place to try code in is one click away`() {
    val theory = open("theory")
    val panel = CheckPanel(project, testRootDisposable)
    panel.updateCheckPanel(theory)
    val link = UIUtil.findComponentsOfType(panel, LightColoredActionLink::class.java).single { it.text == "Try code in the editor" }
    assertTrue(link.isVisible)

    NavigationUtils.openFirstTaskFile(project, theory)
    waitForEditor()
    assertEquals(listOf("Main.java"), openFiles)
    checkEditor(isShown = true)
    assertFalse("The editor is already there", link.isVisible)

    closeFiles()
    assertEquals(theory, TaskToolWindowView.getInstance(project).currentTask)
    checkEditor(isShown = false)
    assertTrue(link.isVisible)
  }

  @Test
  fun `closing the file of a problem leaves the editor`() {
    open("problem")
    closeFiles()

    checkEditor(isShown = true)
  }

  @Test
  fun `the project is opened again without the editor`() {
    val question = open("question")
    project.replaceService(EditorHider::class.java, EditorHider(project), testRootDisposable)
    toolWindowManager.editor.isVisible = true

    val editorHider = EditorHider.getInstance(project)
    assertEquals("The project should be opened at the same step", question, editorHider.lastStep)
    editorHider.update()
    checkEditor(isShown = false)

    open("problem")
    checkEditor(isShown = true)
    assertNull("The open file tells which step it is", editorHider.lastStep)
  }

  @Test
  fun `without the tool window there is the editor`() {
    open("theory")

    taskToolWindow.hide()
    checkEditor(isShown = true)
    taskToolWindow.show()
    checkEditor(isShown = false)

    // It doesn't take the place of the editor then
    taskToolWindow.setType(ToolWindowType.FLOATING, null)
    checkEditor(isShown = true)
    taskToolWindow.setType(ToolWindowType.DOCKED, null)
    checkEditor(isShown = false)
  }

  @Test
  fun `the tool window is shown again with a file`() {
    open("theory")
    taskToolWindow.hide()

    open("problem")

    assertTrue(taskToolWindow.isVisible)
    checkEditor(isShown = true)
  }

  @Test
  fun `the tool window was hidden when a file was opened`() {
    open("theory")
    taskToolWindow.hide()
    myFixture.openFileInEditor(findFile("notes.txt"))
    waitForEditor()

    taskToolWindow.show()

    checkEditor(isShown = true)
  }

  @Test
  fun `the tool window was hidden when the step was opened`() {
    open("problem")
    closeFiles()
    val theory = getCourse().findTask("topic", "theory")
    taskToolWindow.hide()
    TaskToolWindowView.getInstance(project).currentTask = theory

    taskToolWindow.show()

    checkEditor(isShown = false)
  }

  @Test
  fun `tool windows at the bottom are left in the widescreen layout`() {
    val center = ThreeComponentsSplitter(true, true)
    toolWindowManager.splitter.innerComponent = center
    center.innerComponent = toolWindowManager.editor

    open("theory")

    checkEditor(isShown = false)
    assertTrue("Only the editor should be hidden", center.components.any { it == toolWindowManager.editor })
    open("problem")
    checkEditor(isShown = true)
  }

  @Test
  fun `files are opened for all the steps when the setting is off`() {
    Registry.get("hyperskill.hide.editor").setValue(false)

    for (name in listOf("theory", "question", "problem")) {
      open(name)
      assertEquals("The file of `$name` should be opened", listOf("Main.java"), openFiles)
      checkEditor(isShown = true)
    }
    assertNull(EditorHider.getInstance(project).lastStep)
  }

  private val toolWindowManager: EduToolWindowHeadlessManager
    get() = ToolWindowManager.getInstance(project) as EduToolWindowHeadlessManager

  private val taskToolWindow: ToolWindow get() = toolWindowManager.getToolWindow(STUDY_TOOL_WINDOW)!!

  private val openFiles: List<String> get() = FileEditorManager.getInstance(project).openFiles.map { it.name }

  private fun checkEditor(isShown: Boolean) {
    assertEquals("The editor should be ${if (isShown) "shown" else "hidden"}", isShown, toolWindowManager.editor.isVisible)
    if (taskToolWindow.isVisible) {
      toolWindowManager.splitter.doLayout()
      assertEquals("The width of the tool window", if (isShown) 500 else 2000, taskToolWindow.component.width)
    }
  }

  private fun open(name: String): Task {
    val step = getCourse().findTask("topic", name)
    NavigationUtils.navigateToTask(project, step)
    waitForEditor()
    return step
  }

  private fun closeFiles() {
    val manager = FileEditorManager.getInstance(project)
    manager.openFiles.forEach { manager.closeFile(it) }
    waitForEditor()
  }

  private fun waitForEditor() = executeSomeCoroutineTasksAndDispatchAllInvocationEvents(project)
}
