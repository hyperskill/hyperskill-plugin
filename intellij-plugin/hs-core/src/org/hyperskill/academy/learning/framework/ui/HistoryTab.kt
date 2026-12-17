package org.hyperskill.academy.learning.framework.ui

import com.intellij.openapi.project.Project
import org.hyperskill.academy.learning.JavaUILibrary
import org.hyperskill.academy.learning.courseFormat.FrameworkLesson
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.framework.impl.FrameworkStorage
import org.hyperskill.academy.learning.framework.impl.getStorageRef
import org.hyperskill.academy.learning.framework.storage.HistoryEntry
import org.hyperskill.academy.learning.invokeLater
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.hyperskill.academy.learning.taskToolWindow.ui.styleManagers.StyleManager
import org.hyperskill.academy.learning.taskToolWindow.ui.tab.SwingTextPanel
import org.hyperskill.academy.learning.taskToolWindow.ui.tab.TaskToolWindowCardTextTab
import org.jetbrains.annotations.VisibleForTesting
import java.io.IOException
import java.nio.file.Paths
import java.text.SimpleDateFormat
import java.util.*
import javax.swing.JViewport
import javax.swing.SwingUtilities

/**
 * Tab showing local changes history from Framework Storage.
 * Similar to SubmissionsTab but shows local commits instead of server submissions.
 *
 * The whole history of the stage is listed, newest first, [PAGE_SIZE] commits at a time:
 * a "Show more" link at the end of the list loads the next page.
 */
class HistoryTab(project: Project) : TaskToolWindowCardTextTab(project) {

  override val uiMode: JavaUILibrary
    get() = JavaUILibrary.SWING

  private val panel: SwingTextPanel
    get() = cards().first() as SwingTextPanel

  /** The history shown now. Read and written on the EDT only. */
  private var shownHistory: ShownHistory? = null

  override fun update(task: Task) {
    val lesson = task.lesson
    if (lesson !is FrameworkLesson) {
      showEmpty()
      return
    }

    val storagePath = Paths.get(project.basePath!!, ".idea", "frameworkLessonHistory", "storage")
    val storage = try {
      FrameworkStorage(storagePath)
    } catch (e: Exception) {
      showEmpty()
      return
    }

    try {
      val ref = task.getStorageRef()
      val refCommitHash = if (storage.hasRef(ref)) storage.resolveRef(ref) else null
      if (refCommitHash == null) {
        showEmpty()
        storage.dispose()
        return
      }

      val history = ShownHistory(storage.getHistory(refCommitHash))
      history.loadNextPage()
      if (history.commits.isEmpty()) {
        showEmpty()
        storage.dispose()
        return
      }

      project.invokeLater {
        shownHistory = history
        panel.updateLinkHandler(HistoryLinkHandler(project, task, storage, onShowMore = { showMore(history) }))
        panel.setText(buildCommitsHtml(history.commits, history.hasMore))
      }
    } catch (e: IOException) {
      showEmpty()
      storage.dispose()
    }
  }

  private fun showMore(history: ShownHistory) {
    // A click on a list that was replaced by a newer update
    if (history !== shownHistory) return

    history.loadNextPage()

    // Replacing the text scrolls the panel to the top: keep the place where "Show more" was clicked
    val viewport = SwingUtilities.getAncestorOfClass(JViewport::class.java, panel.component) as? JViewport
    val viewPosition = viewport?.viewPosition
    panel.setText(buildCommitsHtml(history.commits, history.hasMore))
    if (viewport != null && viewPosition != null) {
      SwingUtilities.invokeLater { viewport.viewPosition = viewPosition }
    }
  }

  private fun showEmpty() {
    project.invokeLater {
      shownHistory = null
      panel.updateLinkHandler(null)
      panel.setText("<p style=\"${StyleManager().textStyleHeader}\">${EduCoreBundle.message("history.empty")}</p>")
    }
  }

  /**
   * The commits of one stage that the tab lists, and the walk over the rest of its history.
   */
  private class ShownHistory(private val history: Iterator<HistoryEntry>) {
    val commits = mutableListOf<CommitInfo>()

    val hasMore: Boolean
      get() = history.hasNext()

    fun loadNextPage() {
      var loaded = 0
      while (loaded < PAGE_SIZE && history.hasNext()) {
        val (hash, commit) = history.next()
        commits += CommitInfo(
          hash = hash,
          message = commit.message,
          timestamp = commit.timestamp,
          isMerge = commit.parentHashes.size > 1
        )
        loaded++
      }
    }
  }

  private data class CommitInfo(
    val hash: String,
    val message: String,
    val timestamp: Long,
    val isMerge: Boolean
  )

  companion object {
    @VisibleForTesting
    const val PAGE_SIZE: Int = 100

    private fun buildCommitsHtml(commits: List<CommitInfo>, hasMore: Boolean): String {
      val styleManager = StyleManager()
      val dateFormat = SimpleDateFormat("dd MMM HH:mm")
      val sb = StringBuilder()

      sb.append("<ul style=\"list-style-type:none;margin:0;padding:0;\">")

      for (commit in commits) {
        val date = dateFormat.format(Date(commit.timestamp))
        val shortHash = commit.hash.take(7)
        val mergeIndicator = if (commit.isMerge) " <span style=\"color:#D97706;font-weight:bold;\">[merge]</span>" else ""
        val message = commit.message.take(50).let { if (commit.message.length > 50) "$it..." else it }

        sb.append("<li style=\"margin-bottom:8px;\">")
        sb.append("<a style=\"${styleManager.textStyleHeader}\" href=\"${HistoryLinkHandler.getCommitDiffLink(commit.hash)}\">")
        sb.append("<code style=\"color:#CF222E;\">$shortHash</code>")
        sb.append(" $date$mergeIndicator")
        sb.append("</a>")
        sb.append("<br/><span style=\"color:#6E7781;font-size:0.9em;\">$message</span>")
        sb.append("</li>")
      }

      sb.append("</ul>")

      if (hasMore) {
        sb.append("<p style=\"margin-bottom:8px;\">")
        sb.append("<a style=\"${styleManager.textStyleHeader}\" href=\"${HistoryLinkHandler.SHOW_MORE_LINK}\">")
        sb.append(EduCoreBundle.message("history.show.more"))
        sb.append("</a></p>")
      }

      return sb.toString()
    }
  }
}
