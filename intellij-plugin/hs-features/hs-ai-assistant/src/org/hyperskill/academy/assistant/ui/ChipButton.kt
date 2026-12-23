package org.hyperskill.academy.assistant.ui

import com.intellij.util.ui.GraphicsUtil
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import java.awt.Cursor
import java.awt.Graphics
import java.awt.Graphics2D
import javax.swing.JButton
import javax.swing.plaf.basic.BasicButtonUI

/**
 * A ready answer: a small round button. The text on it is what the learner says by pressing it.
 */
internal class ChipButton(text: String, onClick: () -> Unit) : JButton(text) {
  init {
    addActionListener { onClick() }
  }

  override fun updateUI() {
    setUI(BasicButtonUI())
    isOpaque = false
    isContentAreaFilled = false
    isBorderPainted = false
    isRolloverEnabled = true
    font = JBFont.label()
    border = JBUI.Borders.empty(4, 11)
    cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
  }

  override fun paintComponent(g: Graphics) {
    foreground = AssistantColors.chipText
    val g2 = g.create() as Graphics2D
    try {
      GraphicsUtil.setupAAPainting(g2)
      val arc = height - 1
      g2.color = if (model.isRollover || model.isPressed) AssistantColors.chipHover else AssistantColors.chip
      g2.fillRoundRect(0, 0, width - 1, height - 1, arc, arc)
      g2.color = if (isFocusOwner) JBUI.CurrentTheme.Focus.focusColor() else AssistantColors.chipBorder
      g2.drawRoundRect(0, 0, width - 1, height - 1, arc, arc)
    }
    finally {
      g2.dispose()
    }
    super.paintComponent(g)
  }
}
