package org.hyperskill.academy.learning.ui

import com.intellij.util.ui.JBUI
import java.awt.Component
import java.awt.Container
import java.awt.Dimension
import java.awt.LayoutManager
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import javax.swing.JPanel
import kotlin.math.max
import kotlin.math.min

/**
 * Puts the components one after another and goes on in the next row when there is no place left in this one.
 * The components of a row are centered vertically, so a link stands level with a button.
 */
class WrappingRow(private val gap: Int = 0) : JPanel() {

  init {
    layout = RowsLayout()
    // The height depends on the width, and the parent has to know the height before it sets the width
    addComponentListener(object : ComponentAdapter() {
      override fun componentResized(e: ComponentEvent) = revalidate()
    })
  }

  private inner class RowsLayout : LayoutManager {
    override fun addLayoutComponent(name: String?, component: Component?) {}
    override fun removeLayoutComponent(component: Component?) {}
    override fun minimumLayoutSize(parent: Container): Dimension = Dimension(0, preferredLayoutSize(parent).height)

    override fun preferredLayoutSize(parent: Container): Dimension {
      val rows = rows(if (parent.width > 0) innerWidth(parent) else Int.MAX_VALUE)
      val insets = parent.insets
      return Dimension(
        insets.left + insets.right + (rows.maxOfOrNull { it.width } ?: 0),
        insets.top + insets.bottom + rows.sumOf { it.height }
      )
    }

    override fun layoutContainer(parent: Container) {
      var top = parent.insets.top
      for (row in rows(innerWidth(parent))) {
        for (place in row.places) {
          place.component.setBounds(parent.insets.left + place.left, top + (row.height - place.height) / 2, place.width, place.height)
        }
        top += row.height
      }
    }

    private fun innerWidth(parent: Container): Int = max(0, parent.width - parent.insets.left - parent.insets.right)

    private fun rows(maxWidth: Int): List<Row> {
      val rows = mutableListOf<Row>()
      for (component in components) {
        if (!component.isVisible) continue
        val size = component.preferredSize
        val width = min(size.width, maxWidth)
        var row = rows.lastOrNull()
        if (row == null || row.width > 0 && width > maxWidth - row.width - JBUI.scale(gap)) {
          row = Row()
          rows += row
        }
        // An empty component, like a panel for buttons without the buttons, doesn't move the next one
        val left = if (row.width == 0) 0 else row.width + JBUI.scale(gap)
        row.places += Place(component, left, width, size.height)
      }
      return rows
    }
  }

  private class Place(val component: Component, val left: Int, val width: Int, val height: Int)

  private class Row(val places: MutableList<Place> = mutableListOf()) {
    val width: Int get() = places.maxOfOrNull { it.left + it.width } ?: 0
    val height: Int get() = places.maxOfOrNull { it.height } ?: 0
  }
}
