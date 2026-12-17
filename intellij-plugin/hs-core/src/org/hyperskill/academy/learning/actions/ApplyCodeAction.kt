package org.hyperskill.academy.learning.actions

import com.intellij.diff.chains.DiffRequestChain
import com.intellij.diff.chains.SimpleDiffRequestChain
import com.intellij.diff.contents.DocumentContent
import com.intellij.diff.contents.EmptyContent
import com.intellij.diff.editor.ChainDiffVirtualFile
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.actionSystem.ex.CustomComponentAction
import com.intellij.openapi.actionSystem.impl.ActionButton
import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.application.runWriteAction
import com.intellij.openapi.command.CommandProcessor
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.findFileOrDirectory
import com.intellij.ui.GotItTooltip
import com.intellij.util.PathUtil
import com.intellij.util.ui.JBUI
import org.hyperskill.academy.learning.actions.EduActionUtils.closeFileEditor
import org.hyperskill.academy.learning.courseDir
import org.hyperskill.academy.learning.courseFormat.TaskFile
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.getContainingTask
import org.hyperskill.academy.learning.getTaskDir
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.hyperskill.academy.learning.notification.EduNotificationManager
import org.hyperskill.academy.learning.yaml.YamlFormatSynchronizer
import org.jetbrains.annotations.NonNls
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import javax.swing.JComponent

/**
 * Allows users to replace the code in their editor with the one they're comparing it to in the Diff.
 * Not enabled in any Diff window by default.
 * Put a list of paths to VirtualFiles
 * that is used in the [com.intellij.diff.chains.DiffRequestChain] with the [ApplyCodeAction.Companion.VIRTUAL_FILE_PATH_LIST] key.
 *
 * A path of a file that does not exist, inside a task directory, is a file that was deleted: Apply Code creates it again.
 * A request whose right side is an [EmptyContent] compares a file that the other version does not have:
 * Apply Code leaves it as it is.
 *
 * @see [org.hyperskill.academy.learning.actions.CompareWithAnswerAction]
 */
open class ApplyCodeAction : DumbAwareAction(), CustomComponentAction {

  override fun update(e: AnActionEvent) {
    e.presentation.isEnabledAndVisible = false
    e.presentation.isEnabledAndVisible = e.isUserDataPresented() && !e.isGetHintDiff()
  }

  override fun actionPerformed(e: AnActionEvent) {
    val project = e.project ?: return
    if (!getConfirmationFromDialog(project)) return

    val diffRequestChain = e.getDiffRequestChain() ?: return showFailedNotification(project)
    val filePaths =
      diffRequestChain.getUserData(VIRTUAL_FILE_PATH_LIST).takeIf { !it.isNullOrEmpty() } ?: return showFailedNotification(project)

    try {
      val textsToApply = diffRequestChain.getTexts()
      check(textsToApply.size == filePaths.size) { "${filePaths.size} file paths for ${textsToApply.size} diff requests" }
      // Resolve every path before writing anything, so that a wrong path leaves all files as they are
      val changes = runReadAction { collectChanges(project, filePaths, textsToApply) }

      var failure: Exception? = null
      val runnableCommand = {
        try {
          applyChanges(changes)
        }
        catch (e: Exception) {
          failure = e
        }
      }
      CommandProcessor.getInstance().executeCommand(project, runnableCommand, this.templatePresentation.text, actionId)
      failure?.let { throw it }
    }
    catch (e: Exception) {
      LOG.warn("Failed to apply code", e)
      showFailedNotification(project)
      return
    }

    project.closeFileEditor(e)
    afterActionPerformed(project)
  }

  override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

  override fun createCustomComponent(presentation: Presentation, place: String): JComponent = object : ActionButton(
    this, presentation, place, JBUI.size(COMPONENT_SIZE)
  ) {
    init {
      val gotItTooltip = GotItTooltip(
        GOT_IT_ID, EduCoreBundle.message("action.HyperskillEducational.Student.ApplyCode.tooltip.text")
      ).withHeader(EduCoreBundle.message("action.HyperskillEducational.Student.ApplyCode.tooltip.title"))

      this.addComponentListener(object : ComponentAdapter() {
        override fun componentMoved(e: ComponentEvent) {
          val jComponent = e.component as JComponent
          if (jComponent.visibleRect.isEmpty) {
            gotItTooltip.hidePopup()
          }
          else {
            gotItTooltip.show(jComponent, GotItTooltip.BOTTOM_MIDDLE)
          }
        }
      })
    }
  }

  private fun AnActionEvent.isUserDataPresented() = getDiffRequestChain()?.getUserData(VIRTUAL_FILE_PATH_LIST) != null

  open fun getConfirmationFromDialog(project: Project): Boolean = Messages.showYesNoDialog(
    project,
    EduCoreBundle.message("action.HyperskillEducational.Student.ApplyCode.dialog.text"),
    EduCoreBundle.message("action.HyperskillEducational.Student.ApplyCode.dialog.title"),
    EduCoreBundle.message("action.HyperskillEducational.Student.ApplyCode.dialog.yes.text"),
    EduCoreBundle.message("action.HyperskillEducational.Student.ApplyCode.dialog.no.text"),
    AllIcons.General.Warning
  ) == Messages.YES

  /**
   * The text to write for each request: its right side, or null when that side is [EmptyContent],
   * i.e. the compared version has no such file. Apply Code leaves the local file as it is then: it never deletes files.
   */
  private fun DiffRequestChain.getTexts(): List<String?> = requests.map {
    val diffRequestWrapper = it as SimpleDiffRequestChain.DiffRequestProducerWrapper
    val diffRequest = diffRequestWrapper.request as SimpleDiffRequest
    when (val content = diffRequest.contents[1]) {
      is EmptyContent -> null
      else -> (content as DocumentContent).document.text
    }
  }

  private fun collectChanges(project: Project, filePaths: List<String>, texts: List<String?>): List<CodeChange> {
    val courseDir = project.courseDir
    return filePaths.zip(texts).mapNotNull { (path, text) ->
      if (text == null) return@mapNotNull null

      val file = courseDir.findFileOrDirectory(path)
      if (file != null) {
        check(!file.isDirectory) { "`$path` is a directory" }
        val document = FileDocumentManager.getInstance().getDocument(file) ?: error("No document for `$path`")
        CodeChange.UpdateFile(document, text)
      }
      else {
        val (task, taskDir, pathInTask) = findPlaceInTask(project, courseDir, path)
                                          ?: error("`$path` does not exist and is not in a task directory")
        CodeChange.RestoreFile(task, taskDir, pathInTask, text)
      }
    }
  }

  /**
   * For [path] of a file that does not exist, finds the task it belongs to:
   * the deepest existing directory on the path has to be the task's directory or inside it.
   */
  private fun findPlaceInTask(project: Project, courseDir: VirtualFile, path: String): PlaceInTask? {
    var dirPath = path
    var pathBelowDir = ""
    while (true) {
      val separatorIndex = dirPath.lastIndexOf(VfsUtilCore.VFS_SEPARATOR_CHAR)
      if (separatorIndex < 0) return null
      val name = dirPath.substring(separatorIndex + 1)
      pathBelowDir = if (pathBelowDir.isEmpty()) name else "$name/$pathBelowDir"
      dirPath = dirPath.substring(0, separatorIndex)

      val dir = courseDir.findFileOrDirectory(dirPath) ?: continue
      if (!dir.isDirectory) return null
      if (pathBelowDir.split(VfsUtilCore.VFS_SEPARATOR_CHAR).any { it.isEmpty() || it == "." || it == ".." }) return null

      val taskDir = dir.getTaskDir(project) ?: return null
      val task = dir.getContainingTask(project) ?: return null
      val dirInTask = VfsUtilCore.getRelativePath(dir, taskDir) ?: return null
      return PlaceInTask(task, taskDir, if (dirInTask.isEmpty()) pathBelowDir else "$dirInTask/$pathBelowDir")
    }
  }

  private fun applyChanges(changes: List<CodeChange>): Unit = runWriteAction {
    val fileDocumentManager = FileDocumentManager.getInstance()
    for (change in changes) {
      when (change) {
        is CodeChange.UpdateFile -> {
          change.document.setText(change.text)
          fileDocumentManager.saveDocument(change.document)
        }
        is CodeChange.RestoreFile -> restoreFile(change)
      }
    }
  }

  /**
   * Creates a file that was deleted, with its parent directories.
   * A file the task no longer has is added to it as learner-created: when the learner deletes a file in the IDE,
   * the task forgets it, even an author's one, so there is nothing left to tell an author's file from a learner's.
   * A file the task still has keeps its task file as it is.
   */
  private fun restoreFile(change: CodeChange.RestoreFile) {
    val (task, taskDir, pathInTask, text) = change
    // Add the task file before the file appears: the listener of new files skips files that the task already has
    if (task.getTaskFile(pathInTask) == null) {
      task.addTaskFile(TaskFile(pathInTask, text).apply { isLearnerCreated = true })
      YamlFormatSynchronizer.saveItem(task)
    }

    val parentPath = PathUtil.getParentPath(pathInTask)
    val parentDir = if (parentPath.isEmpty()) taskDir else VfsUtil.createDirectoryIfMissing(taskDir, parentPath)
    checkNotNull(parentDir) { "Failed to create `$parentPath` in `${taskDir.path}`" }
    val file = parentDir.createChildData(this, PathUtil.getFileName(pathInTask))
    VfsUtil.saveText(file, text)
  }

  private data class PlaceInTask(val task: Task, val taskDir: VirtualFile, val pathInTask: String)

  private sealed interface CodeChange {
    class UpdateFile(val document: Document, val text: String) : CodeChange
    data class RestoreFile(val task: Task, val taskDir: VirtualFile, val pathInTask: String, val text: String) : CodeChange
  }

  open fun showFailedNotification(project: Project) = EduNotificationManager.showErrorNotification(
    project,
    @Suppress("DialogTitleCapitalization") EduCoreBundle.message("action.HyperskillEducational.Student.ApplyCode.notification.failed.title"),
    EduCoreBundle.message("action.HyperskillEducational.Student.ApplyCode.notification.failed.text")
  )

  open fun afterActionPerformed(project: Project) = EduNotificationManager.showInfoNotification(
    project,
    @Suppress("DialogTitleCapitalization") EduCoreBundle.message("action.HyperskillEducational.Student.ApplyCode.notification.success.title"),
    EduCoreBundle.message("action.HyperskillEducational.Student.ApplyCode.notification.success.text")
  )

  open val actionId: String = ACTION_ID

  companion object {
    private val LOG = logger<ApplyCodeAction>()

    /**
     * Path `i` is the file that request `i` of the chain compares.
     * The path of a file that does not exist is where it is created, inside a task directory.
     */
    val VIRTUAL_FILE_PATH_LIST: Key<List<String>> = Key.create("virtualFilePathList")

    @NonNls
    const val ACTION_ID: String = "HyperskillEducational.Student.ApplyCode"

    @NonNls
    private const val GOT_IT_ID: String = "diff.toolbar.apply.code.action.button"

    private const val COMPONENT_SIZE: Int = 22

    fun AnActionEvent.getDiffRequestChain(): DiffRequestChain? {
      val chainDiffVirtualFile = getData(CommonDataKeys.VIRTUAL_FILE) as? ChainDiffVirtualFile
      return chainDiffVirtualFile?.chain
    }

    val GET_HINT_DIFF: Key<Boolean> = Key.create("getHintDiff")

    fun AnActionEvent.isGetHintDiff(): Boolean =
      getDiffRequestChain()?.getUserData(GET_HINT_DIFF) == true
  }
}