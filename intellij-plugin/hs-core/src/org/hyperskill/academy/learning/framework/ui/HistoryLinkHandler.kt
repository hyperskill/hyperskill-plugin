package org.hyperskill.academy.learning.framework.ui

import com.intellij.diff.DiffContentFactory
import com.intellij.diff.DiffDialogHints
import com.intellij.diff.DiffManager
import com.intellij.diff.chains.SimpleDiffRequestChain
import com.intellij.diff.contents.DiffContent
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.openapi.application.runInEdt
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil
import com.intellij.util.PathUtil
import org.hyperskill.academy.learning.actions.ApplyCodeAction
import org.hyperskill.academy.learning.courseDir
import org.hyperskill.academy.learning.courseFormat.ext.configurator
import org.hyperskill.academy.learning.courseFormat.ext.getDir
import org.hyperskill.academy.learning.courseFormat.ext.getVirtualFile
import org.hyperskill.academy.learning.courseFormat.ext.isTestFile
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.framework.impl.FrameworkStorage
import org.hyperskill.academy.learning.framework.storage.FileEntry
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.hyperskill.academy.learning.shouldEncodeFileContentByPath
import org.hyperskill.academy.learning.taskToolWindow.links.SwingToolWindowLinkHandler
import org.jetbrains.annotations.VisibleForTesting

/**
 * Link handler for History tab that shows diff between current files and a commit snapshot.
 *
 * The diff lists the visible non-test files that differ between the disk and the snapshot:
 * changed files, files deleted since the snapshot (empty local side) and files added since it (empty snapshot side).
 * Only when nothing differs does it list the unchanged files, so the diff viewer says the contents are identical.
 */
class HistoryLinkHandler(
  project: Project,
  private val task: Task,
  private val storage: FrameworkStorage,
  private val onShowMore: () -> Unit = {}
) : SwingToolWindowLinkHandler(project) {

  override fun process(url: String, referUrl: String?): Boolean {
    if (url == SHOW_MORE_LINK) {
      onShowMore()
      return true
    }
    if (!url.startsWith(COMMIT_DIFF_URL)) {
      return false
    }

    val commitHash = url.substringAfter(COMMIT_DIFF_URL)
    showDiff(commitHash)
    return true
  }

  private fun showDiff(commitHash: String) {
    val diffRequestChain = createDiffRequestChain(commitHash) ?: return

    runInEdt {
      DiffManager.getInstance().showDiff(project, diffRequestChain, DiffDialogHints.FRAME)
    }
  }

  /**
   * Builds the diff between the files of [task] and the snapshot of the commit [commitHash].
   * Request `i` of the chain compares the file at path `i` of [ApplyCodeAction.VIRTUAL_FILE_PATH_LIST]:
   * [ApplyCodeAction] writes the snapshot side of each request into that path.
   */
  @VisibleForTesting
  fun createDiffRequestChain(commitHash: String): SimpleDiffRequestChain? {
    val commit = storage.getCommit(commitHash) ?: return null
    val snapshot = storage.getSnapshotByHash(commit.snapshotHash) ?: return null

    val fileDiffs = collectFileDiffs(snapshot)
    val changedFiles = fileDiffs.filter { it.kind != FileDiffKind.UNCHANGED }
    val shownFiles = changedFiles.ifEmpty { fileDiffs }
    if (shownFiles.isEmpty()) return null

    return SimpleDiffRequestChain(shownFiles.map { it.request }).apply {
      putUserData(ApplyCodeAction.VIRTUAL_FILE_PATH_LIST, shownFiles.map { it.filePath })
    }
  }

  private fun collectFileDiffs(snapshot: Map<String, FileEntry>): List<FileDiff> {
    val result = mutableListOf<FileDiff>()
    // Paths of task files that exist on disk, shown or not: none of them is a file deleted since the snapshot
    val pathsOnDisk = mutableSetOf<String>()

    // Files on disk, in the order of the task's files
    for (taskFile in task.taskFiles.values) {
      val virtualFile = taskFile.getVirtualFile(project) ?: continue
      pathsOnDisk += taskFile.name
      if (!taskFile.isVisible || taskFile.isTestFile) continue
      val document = FileDocumentManager.getInstance().getDocument(virtualFile) ?: continue

      val currentContent = DiffContentFactory.getInstance().create(document.text, virtualFile.fileType)
      val snapshotEntry = snapshot[taskFile.name]
      result += if (snapshotEntry == null) {
        FileDiff(virtualFile.path, FileDiffKind.ADDED, taskFile.name, currentContent, DiffContentFactory.getInstance().createEmpty())
      }
      else {
        val kind = if (sameText(document.text, snapshotEntry.content)) FileDiffKind.UNCHANGED else FileDiffKind.MODIFIED
        val snapshotContent = DiffContentFactory.getInstance().create(snapshotEntry.content, virtualFile.fileType)
        FileDiff(virtualFile.path, kind, taskFile.name, currentContent, snapshotContent)
      }
    }

    // Files of the snapshot that are not on disk any more
    val taskDir = task.getDir(project.courseDir) ?: return result
    for ((path, entry) in snapshot.toSortedMap()) {
      if (path in pathsOnDisk || !isShownSnapshotFile(path, entry)) continue
      // Snapshots keep binary files Base64-encoded: such text is no use in a diff
      if (shouldEncodeFileContentByPath(path)) continue

      val fileType = FileTypeManager.getInstance().getFileTypeByFileName(PathUtil.getFileName(path)).takeUnless { it.isBinary }
      val snapshotContent = DiffContentFactory.getInstance().create(entry.content, fileType)
      result += FileDiff("${taskDir.path}/$path", FileDiffKind.DELETED, path, DiffContentFactory.getInstance().createEmpty(), snapshotContent)
    }

    return result
  }

  private fun isShownSnapshotFile(path: String, entry: FileEntry): Boolean {
    if (!entry.isVisible) return false
    val taskFile = task.getTaskFile(path)
    if (taskFile != null) return taskFile.isVisible && !taskFile.isTestFile
    return task.course.configurator?.isTestFile(task, path) != true
  }

  private fun sameText(current: String, snapshot: String): Boolean =
    StringUtil.convertLineSeparators(current) == StringUtil.convertLineSeparators(snapshot)

  private enum class FileDiffKind { MODIFIED, ADDED, DELETED, UNCHANGED }

  private class FileDiff(
    /** Where [ApplyCodeAction] writes the snapshot side; for a deleted file, where it was */
    val filePath: String,
    val kind: FileDiffKind,
    pathInTask: String,
    currentContent: DiffContent,
    snapshotContent: DiffContent
  ) {
    val request = SimpleDiffRequest(
      EduCoreBundle.message("history.compare", pathInTask),
      currentContent,
      snapshotContent,
      if (kind == FileDiffKind.DELETED) EduCoreBundle.message("history.local.deleted") else EduCoreBundle.message("submissions.local"),
      if (kind == FileDiffKind.ADDED) EduCoreBundle.message("history.snapshot.absent") else EduCoreBundle.message("history.snapshot")
    )
  }

  companion object {
    private const val HISTORY_PROTOCOL = "history://"
    private const val COMMIT_DIFF_URL = "${HISTORY_PROTOCOL}diff/"
    const val SHOW_MORE_LINK: String = "${HISTORY_PROTOCOL}more"

    fun getCommitDiffLink(commitHash: String): String = "$COMMIT_DIFF_URL$commitHash"
  }
}
