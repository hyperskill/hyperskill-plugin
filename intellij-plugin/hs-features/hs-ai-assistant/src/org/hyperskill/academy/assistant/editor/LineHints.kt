package org.hyperskill.academy.assistant.editor

import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.LogicalPosition
import com.intellij.openapi.editor.ScrollType
import com.intellij.openapi.editor.impl.DocumentMarkupModel
import com.intellij.openapi.editor.markup.GutterIconRenderer
import com.intellij.openapi.editor.markup.HighlighterLayer
import com.intellij.openapi.editor.markup.HighlighterTargetArea
import com.intellij.openapi.editor.markup.RangeHighlighter
import com.intellij.openapi.editor.markup.TextAttributes
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.TextEditor
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.concurrency.annotations.RequiresEdt
import org.hyperskill.academy.assistant.AssistantIcons
import org.hyperskill.academy.assistant.messages.EduAssistantBundle
import org.hyperskill.academy.assistant.model.ChatMessage
import org.hyperskill.academy.assistant.ui.AssistantColors
import org.hyperskill.academy.learning.courseFormat.ext.getVirtualFile
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.isHeadlessEnvironment
import javax.swing.Icon

/**
 * Shows a message of the assistant at the line it is about: the line is highlighted, the mascot is in the gutter,
 * and the text is in a pop-up under the line. There is one such message at a time.
 *
 * It only draws over the editor. The text of the file is never changed.
 */
@Service(Service.Level.PROJECT)
internal class LineHints(private val project: Project) : Disposable {
  private var shown: ShownHint? = null

  /** The line that is highlighted now, counted from 1. It moves together with the text. */
  val highlightedLine: Int?
    get() {
      val highlighter = shown?.highlighter?.takeIf { it.isValid } ?: return null
      return highlighter.document.getLineNumber(highlighter.startOffset) + 1
    }

  @RequiresEdt
  fun show(task: Task, message: ChatMessage) {
    clear()
    val location = message.hint?.location ?: return
    val file = task.taskFiles[location.file]?.getVirtualFile(project) ?: return
    val document = FileDocumentManager.getInstance().getDocument(file) ?: return
    if (location.line !in 1..document.lineCount) return

    val offset = document.getLineStartOffset(location.line - 1)
    val attributes = TextAttributes().apply { backgroundColor = AssistantColors.hintLine }
    // The markup of the document and not of one editor: the mark stays when the file is closed and opened again
    val highlighter = DocumentMarkupModel.forDocument(document, project, true)
      .addRangeHighlighter(offset, offset, HighlighterLayer.SELECTION - 1, attributes, HighlighterTargetArea.LINES_IN_RANGE)
    highlighter.gutterIconRenderer = HintGutterIcon(message)
    shown = ShownHint(message, file, highlighter)
    openPopup(message)
  }

  /** Opens the pop-up again, for example after the learner has closed it. Does nothing if the hint is not actual anymore. */
  @RequiresEdt
  fun openPopup(message: ChatMessage) {
    val hint = shown?.takeIf { it.message === message && it.highlighter.isValid } ?: return
    hint.popup?.close()
    val editor = findEditor(hint.file) ?: return
    val line = editor.document.getLineNumber(hint.highlighter.startOffset)
    editor.scrollingModel.scrollTo(LogicalPosition(line, 0), ScrollType.MAKE_VISIBLE)
    if (isHeadlessEnvironment) return
    editor.scrollingModel.runActionOnScrollingFinished {
      if (shown === hint && hint.highlighter.isValid) {
        hint.popup = HintPopup.show(project, editor, hint.highlighter, message)
      }
    }
  }

  @RequiresEdt
  fun clear() {
    val hint = shown ?: return
    shown = null
    hint.popup?.close()
    hint.highlighter.dispose()
  }

  fun isShown(message: ChatMessage): Boolean = shown?.message === message

  private fun findEditor(file: VirtualFile): Editor? =
    FileEditorManager.getInstance(project).openFile(file, false).firstNotNullOfOrNull { (it as? TextEditor)?.editor }

  override fun dispose() = clear()

  private class ShownHint(val message: ChatMessage, val file: VirtualFile, val highlighter: RangeHighlighter) {
    var popup: HintPopup? = null
  }

  private inner class HintGutterIcon(private val message: ChatMessage) : GutterIconRenderer() {
    override fun getIcon(): Icon = AssistantIcons.Gutter
    override fun getTooltipText(): String = EduAssistantBundle.message("gutter.tooltip")
    override fun getAlignment(): Alignment = Alignment.LEFT
    override fun isNavigateAction(): Boolean = true
    override fun getClickAction(): AnAction = DumbAwareAction.create { openPopup(message) }
    override fun equals(other: Any?): Boolean = other is HintGutterIcon && other.message === message
    override fun hashCode(): Int = System.identityHashCode(message)
  }

  companion object {
    fun getInstance(project: Project): LineHints = project.service()
  }
}
