package org.hyperskill.academy.assistant

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.application.EDT
import com.intellij.openapi.fileEditor.FileEditorManagerEvent
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.openapi.wm.ex.ToolWindowManagerListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.hyperskill.academy.assistant.AssistantCondition.Companion.isAvailable
import org.hyperskill.academy.assistant.ui.AssistantToolWindowFactory
import org.hyperskill.academy.learning.actions.EduActionUtils.getCurrentTask
import org.hyperskill.academy.learning.checker.CheckListener
import org.hyperskill.academy.learning.courseFormat.CheckResult
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.getContainingTask
import org.hyperskill.academy.learning.navigation.TaskNavigationExtension
import org.hyperskill.academy.learning.taskToolWindow.EditorHider

internal class AssistantCheckListener : CheckListener {
  override fun beforeCheck(project: Project, task: Task) {
    if (isAvailable(project)) AssistantService.getInstance(project).checkStarted(task)
  }

  override fun afterCheck(project: Project, task: Task, result: CheckResult) {
    if (isAvailable(project)) AssistantService.getInstance(project).checkFinished(task, result)
  }
}

internal class AssistantNavigationListener : TaskNavigationExtension {
  override fun onTaskNavigation(project: Project, task: Task, fromTask: Task?) {
    if (isAvailable(project)) AssistantService.getInstance(project).openTask(task)
  }
}

/** The learner can also change the task by choosing a tab of the editor. */
internal class AssistantEditorListener(private val project: Project) : FileEditorManagerListener {
  override fun selectionChanged(event: FileEditorManagerEvent) {
    if (!isAvailable(project)) return
    val task = event.newFile?.getContainingTask(project) ?: return
    AssistantService.getInstance(project).openTask(task)
  }
}

/** Counts the times the window of the assistant is shown, see [AssistantEvent.OPENED]. */
internal class AssistantWindowListener(private val project: Project) : ToolWindowManagerListener {
  override fun toolWindowShown(toolWindow: ToolWindow) {
    if (toolWindow.id != AssistantToolWindowFactory.ID || !isAvailable(project)) return
    AssistantService.getInstance(project).windowShown()
  }
}

internal class AssistantStartupActivity : ProjectActivity {
  override suspend fun execute(project: Project) {
    if (!isAvailable(project)) return
    AssistantService.getInstance(project).offerAgentChoice()
    withContext(Dispatchers.EDT) {
      val task = project.getCurrentTask() ?: EditorHider.getInstance(project).lastStep
      if (task != null) AssistantService.getInstance(project).openTask(task)
      // The learner has to see once that the assistant is there. After that it's up to them whether the window is open
      val properties = PropertiesComponent.getInstance(project)
      if (properties.getBoolean(SHOWN_ONCE)) return@withContext
      val toolWindow = ToolWindowManager.getInstance(project).getToolWindow(AssistantToolWindowFactory.ID) ?: return@withContext
      properties.setValue(SHOWN_ONCE, true)
      AssistantService.getInstance(project).showingByPlugin()
      toolWindow.show()
    }
  }

  companion object {
    private const val SHOWN_ONCE = "hyperskill.assistant.shown.once"
  }
}
