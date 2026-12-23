package org.hyperskill.academy.learning.actions

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.PlatformDataKeys
import com.intellij.openapi.components.serviceIfCreated
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.project.Project
import com.intellij.util.concurrency.annotations.RequiresEdt
import com.intellij.util.ui.UIUtil
import org.hyperskill.academy.learning.checkIsBackgroundThread
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.getContainingTask
import org.hyperskill.academy.learning.isUnitTestMode
import org.hyperskill.academy.learning.taskToolWindow.ui.TaskToolWindowView
import org.hyperskill.academy.platform.runWithoutWriteIntentLock
import org.jetbrains.annotations.NonNls
import java.util.concurrent.ExecutionException
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

object EduActionUtils {
  fun getAction(@NonNls id: String): AnAction {
    return ActionManager.getInstance().getAction(id) ?: error("Can not find action by id $id")
  }

  fun showFakeProgress(indicator: ProgressIndicator) {
    if (!isUnitTestMode) {
      checkIsBackgroundThread()
    }
    indicator.isIndeterminate = false
    indicator.fraction = 0.01
    try {
      while (indicator.isRunning) {
        Thread.sleep(1000)
        val fraction = indicator.fraction
        indicator.fraction = fraction + (1 - fraction) * 0.2
      }
    }
    catch (_: InterruptedException) {
      // if we remove catch block, exception will die inside pooled thread and logged, but this method can be used somewhere else
    }
  }

  /**
   * The task of the file selected in the editor or, if it isn't a file of a task or no file is open at all, the one the
   * Task tool window shows: its buttons have to work with what the learner sees there
   */
  fun Project.getCurrentTask(): Task? {
    val taskOfSelectedFile = FileEditorManager.getInstance(this).selectedFiles.firstNotNullOfOrNull { it.getContainingTask(this) }
    // This may be a background thread, so it must not be the first one to ask for the view with its components
    return taskOfSelectedFile ?: serviceIfCreated<TaskToolWindowView>()?.currentTask
  }

  fun updateAction(e: AnActionEvent) {
    e.presentation.isEnabled = false
    val project = e.project ?: return
    project.getCurrentTask() ?: return
    e.presentation.isEnabledAndVisible = true
  }

  fun <T> waitAndDispatchInvocationEvents(future: Future<T>) {
    if (!isUnitTestMode) {
      LOG.error("`waitAndDispatchInvocationEvents` should be invoked only in unit tests")
    }
    while (true) {
      try {
        runWithoutWriteIntentLock {
          UIUtil.dispatchAllInvocationEvents()
        }
        future[10, TimeUnit.MILLISECONDS]
        // The task may have posted events after the previous dispatch, e.g. `CheckListener.afterCheck` of `CheckAction`
        runWithoutWriteIntentLock {
          UIUtil.dispatchAllInvocationEvents()
        }
        return
      }
      catch (e: InterruptedException) {
        throw RuntimeException(e)
      }
      catch (e: ExecutionException) {
        throw RuntimeException(e)
      }
      catch (_: TimeoutException) {
      }
    }
  }

  @RequiresEdt
  fun Project.closeFileEditor(e: AnActionEvent) {
    val fileEditorManager = FileEditorManager.getInstance(this)
    val fileEditor = e.getData(PlatformDataKeys.FILE_EDITOR) ?: return
    fileEditorManager.closeFile(fileEditor.file)
  }

  private val LOG = logger<EduActionUtils>()
}
