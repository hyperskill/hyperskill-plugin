package org.hyperskill.academy.assistant.ui

import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.EditorFontType
import com.intellij.ui.ColorUtil
import com.intellij.util.ui.HTMLEditorKitBuilder
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.Dimension
import javax.swing.JEditorPane
import javax.swing.text.DefaultCaret
import javax.swing.text.View

/**
 * The text of a message. It can be selected and copied.
 */
internal class MessageText : JEditorPane(), WidthAware {
  private var html: String? = null
  private var measuredWidth = -1
  private var measuredHeight = 0

  init {
    isEditable = false
    isOpaque = false
    border = JBUI.Borders.empty()
    margin = JBUI.emptyInsets()
    // Otherwise every new text scrolls the conversation to itself
    caret = DefaultCaret().apply { updatePolicy = DefaultCaret.NEVER_UPDATE }
    putClientProperty(HONOR_DISPLAY_PROPERTIES, true)
    // Swing keeps a pixel of the width for the caret, so the text would be drawn narrower than it was measured,
    // and now and then its last line would have no place
    putClientProperty("caretWidth", 0)
    applyStyle()
  }

  fun showMarkdown(text: String) = show(MessageHtml.render(text))

  fun showPlain(text: String) = show(MessageHtml.renderPlain(text))

  private fun show(newHtml: String) {
    if (html == newHtml) return
    html = newHtml
    measuredWidth = -1
    text = "<html><body>$newHtml</body></html>"
  }

  override fun updateUI() {
    super.updateUI()
    // It is also called by the constructor of the parent class, when nothing is set yet
    val current = html ?: return
    applyStyle()
    html = null
    show(current)
  }

  private fun applyStyle() {
    font = JBFont.label()
    foreground = UIUtil.getLabelForeground()
    val kit = HTMLEditorKitBuilder().withWordWrapViewFactory().build()
    val codeFont = EditorColorsManager.getInstance().globalScheme.getFont(EditorFontType.PLAIN)
    val codeBackground = ColorUtil.toHtmlColor(AssistantColors.code)
    // Swing makes `px` 1.3 times larger than a pixel, and `pt` is exactly one pixel
    val codeStyle = "font-family: '${codeFont.family}', monospace; font-size: ${font.size}pt; background-color: $codeBackground;"
    val gap = JBUI.scale(6)
    kit.styleSheet.apply {
      addRule("body { margin: 0; padding: 0; }")
      addRule("p { margin: ${gap}pt 0 0 0; }")
      addRule("ul { margin: ${gap}pt 0 0 ${JBUI.scale(16)}pt; }")
      addRule("ol { margin: ${gap}pt 0 0 ${JBUI.scale(20)}pt; }")
      addRule("li { margin: 0 0 ${JBUI.scale(2)}pt 0; }")
      addRule("blockquote { margin: ${gap}pt 0 0 ${JBUI.scale(10)}pt; }")
      addRule("code { $codeStyle }")
      // Without `pre-wrap` one long line of code makes the whole message wider than its place, and the text around it is cut off
      addRule("pre { $codeStyle white-space: pre-wrap; margin: ${gap}pt 0 0 0; padding: ${JBUI.scale(4)}pt; }")
      for (tag in listOf("p", "ul", "ol", "blockquote", "pre")) addRule("$tag.first { margin-top: 0; }")
    }
    editorKit = kit
  }

  override fun heightForWidth(width: Int): Int {
    if (width != measuredWidth) {
      val root = rootView()
      root.setSize(maxOf(1, width).toFloat(), 0f)
      measuredHeight = root.getPreferredSpan(View.Y_AXIS).roundUp()
      measuredWidth = width
    }
    return measuredHeight
  }

  override fun naturalWidth(): Int {
    val root = rootView()
    root.setSize(UNLIMITED, 0f)
    measuredWidth = -1
    return root.getPreferredSpan(View.X_AXIS).roundUp()
  }

  override fun getPreferredSize(): Dimension = if (width > 0) Dimension(width, heightForWidth(width)) else super.getPreferredSize()

  private fun rootView(): View = getUI().getRootView(this)

  companion object {
    private const val UNLIMITED = 10_000f
  }
}
