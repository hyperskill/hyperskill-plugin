package org.hyperskill.academy.learning.taskToolWindow

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.components.serviceIfCreated
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ThreeComponentsSplitter
import com.intellij.openapi.util.registry.Registry
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowAnchor
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.openapi.wm.ToolWindowType
import com.intellij.openapi.wm.ex.ToolWindowManagerListener
import com.intellij.util.concurrency.annotations.RequiresEdt
import org.hyperskill.academy.learning.EduUtilsKt.isEduProject
import org.hyperskill.academy.learning.course
import org.hyperskill.academy.learning.courseFormat.ext.allTasks
import org.hyperskill.academy.learning.courseFormat.ext.needsEditor
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.taskToolWindow.ui.TaskToolWindowFactory
import org.hyperskill.academy.learning.taskToolWindow.ui.TaskToolWindowView
import javax.swing.JComponent
import javax.swing.SwingUtilities

/**
 * Hides the editor while the learner reads theory or answers a question: the step is in the Task tool window, and the file that comes with it
 * is only a place to try code in. Such a step is opened without the file, and the tool window gets the place of the empty editor.
 * Any file that is opened brings the editor back.
 */
@Service(Service.Level.PROJECT)
class EditorHider(private val project: Project) {
  private val properties: PropertiesComponent get() = PropertiesComponent.getInstance(project)

  private var hiddenEditor: JComponent? = null

  /** The step that was opened without a file when the project was closed: no open file can tell where the learner was */
  val lastStep: Task?
    get() {
      val id = properties.getInt(STEP, 0)
      return if (id == 0 || !isEnabled) null else project.course?.allTasks?.find { it.id == id }
    }

  /** Has to be called when the step, the open files or the tool windows change */
  @RequiresEdt
  fun update() {
    val task = project.serviceIfCreated<TaskToolWindowView>()?.currentTask ?: return
    val isEditorNeeded = !isNotNeededFor(task) || FileEditorManager.getInstance(project).hasOpenFiles()
    properties.setValue(STEP, if (isEditorNeeded) 0 else task.id, 0)
    val editor = if (isEditorNeeded) null else editorNextToTask
    if (editor == null) showEditor() else hide(editor)
  }

  @RequiresEdt
  fun showEditor() {
    hiddenEditor?.isVisible = true
    hiddenEditor = null
  }

  private fun hide(editor: JComponent) {
    if (editor == hiddenEditor) return
    showEditor()
    hiddenEditor = editor
    editor.isVisible = false
    editor.parent.revalidate()
  }

  /**
   * The editor area, if the Task tool window gets its place: that place goes to the tool windows on the right, where the plugin puts this one.
   * While the area is invisible, the IDE doesn't save the width of the tool windows, so they have their usual one when the editor is back
   */
  private val editorNextToTask: JComponent?
    get() {
      val toolWindow = ToolWindowManager.getInstance(project).getToolWindow(TaskToolWindowFactory.STUDY_TOOL_WINDOW) ?: return null
      if (!toolWindow.isVisible || toolWindow.type != ToolWindowType.DOCKED || toolWindow.anchor != ToolWindowAnchor.RIGHT) return null
      val center = (SwingUtilities.getAncestorOfClass(ThreeComponentsSplitter::class.java, toolWindow.component) as? ThreeComponentsSplitter)
        ?.innerComponent
      // With the widescreen layout, the tool windows at the bottom are next to the editor
      return if (center is ThreeComponentsSplitter) center.innerComponent else center
    }

  class ToolWindowListener(private val project: Project) : ToolWindowManagerListener {
    override fun toolWindowShown(toolWindow: ToolWindow) = update()

    override fun stateChanged(toolWindowManager: ToolWindowManager) = update()

    private fun update() {
      if (isEnabled && project.isEduProject()) {
        getInstance(project).update()
      }
    }
  }

  companion object {
    private const val REGISTRY_KEY = "hyperskill.hide.editor"
    private const val STEP = "hyperskill.step.without.editor"

    val isEnabled: Boolean get() = Registry.`is`(REGISTRY_KEY)

    fun getInstance(project: Project): EditorHider = project.service()

    fun isNotNeededFor(task: Task): Boolean = isEnabled && !task.needsEditor
  }
}
