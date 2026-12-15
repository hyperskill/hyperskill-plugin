package org.hyperskill.academy.assistant.ui

import com.intellij.util.ui.JBUI
import java.awt.Component
import java.awt.Container
import java.awt.Dimension
import java.awt.LayoutManager
import javax.swing.JPanel
import kotlin.math.ceil

/**
 * A component whose height depends on its width, for example a text with line wrapping. The layouts of Swing ask for
 * the preferred size without saying how wide the component is going to be.
 */
internal interface WidthAware {
  fun heightForWidth(width: Int): Int

  /** The width at which nothing has to be wrapped. */
  fun naturalWidth(): Int
}

internal fun Component.heightFor(width: Int): Int = if (this is WidthAware) heightForWidth(width) else preferredSize.height
internal fun Component.widthWithoutWrapping(): Int = if (this is WidthAware) naturalWidth() else preferredSize.width

private val Container.visibleComponents: List<Component> get() = components.filter { it.isVisible }

/**
 * Puts the components one under another, each as wide as the panel.
 */
internal open class StackPanel(private val gap: Int = 0) : JPanel(), WidthAware {
  init {
    layout = object : LayoutManager {
      override fun addLayoutComponent(name: String?, component: Component?) {}
      override fun removeLayoutComponent(component: Component?) {}
      override fun minimumLayoutSize(parent: Container): Dimension = Dimension(0, 0)
      override fun preferredLayoutSize(parent: Container): Dimension {
        val width = if (parent.width > 0) parent.width else naturalWidth()
        return Dimension(width, heightForWidth(width))
      }

      override fun layoutContainer(parent: Container) {
        val insets = insets
        val width = width - insets.left - insets.right
        var y = insets.top
        for (component in visibleComponents) {
          val height = component.heightFor(width)
          component.setBounds(insets.left, y, width, height)
          y += height + JBUI.scale(gap)
        }
      }
    }
  }

  override fun heightForWidth(width: Int): Int {
    val insets = insets
    val components = visibleComponents
    val inner = width - insets.left - insets.right
    return insets.top + insets.bottom + components.sumOf { it.heightFor(inner) } + JBUI.scale(gap) * maxOf(0, components.size - 1)
  }

  override fun naturalWidth(): Int = insets.left + insets.right + (visibleComponents.maxOfOrNull { it.widthWithoutWrapping() } ?: 0)
}

/**
 * Puts the components in a row and starts a new one when the place is over.
 */
internal class FlowPanel(private val horizontalGap: Int = 6, private val verticalGap: Int = 6) : JPanel(), WidthAware {
  init {
    isOpaque = false
    layout = object : LayoutManager {
      override fun addLayoutComponent(name: String?, component: Component?) {}
      override fun removeLayoutComponent(component: Component?) {}
      override fun minimumLayoutSize(parent: Container): Dimension = Dimension(0, 0)
      override fun preferredLayoutSize(parent: Container): Dimension {
        val width = if (parent.width > 0) parent.width else naturalWidth()
        return Dimension(width, heightForWidth(width))
      }

      override fun layoutContainer(parent: Container) {
        place(parent.width) { component, x, y, size -> component.setBounds(x, y, size.width, size.height) }
      }
    }
  }

  override fun heightForWidth(width: Int): Int = place(width) { _, _, _, _ -> }

  override fun naturalWidth(): Int {
    val components = visibleComponents
    val gaps = JBUI.scale(horizontalGap) * maxOf(0, components.size - 1)
    return insets.left + insets.right + components.sumOf { it.preferredSize.width } + gaps
  }

  private fun place(width: Int, action: (Component, Int, Int, Dimension) -> Unit): Int {
    val insets = insets
    val right = width - insets.right
    var x = insets.left
    var y = insets.top
    var rowHeight = 0
    for (component in visibleComponents) {
      val size = component.preferredSize
      size.width = minOf(size.width, maxOf(0, right - insets.left))
      if (x > insets.left && x + size.width > right) {
        x = insets.left
        y += rowHeight + JBUI.scale(verticalGap)
        rowHeight = 0
      }
      action(component, x, y, size)
      x += size.width + JBUI.scale(horizontalGap)
      rowHeight = maxOf(rowHeight, size.height)
    }
    return y + rowHeight + insets.bottom
  }
}

internal fun Float.roundUp(): Int = ceil(this).toInt()
