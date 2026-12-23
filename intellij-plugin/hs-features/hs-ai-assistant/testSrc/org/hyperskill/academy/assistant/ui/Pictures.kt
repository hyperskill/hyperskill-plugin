package org.hyperskill.academy.assistant.ui

import com.intellij.testFramework.PlatformTestUtil
import com.intellij.util.ui.UIUtil
import java.awt.Component
import java.awt.Container
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import javax.swing.JComponent

/**
 * Pictures of the interface for a look at it without starting the IDE. They are in `build/pictures`.
 */
internal object Pictures {
  fun paint(component: JComponent, name: String, width: Int = component.preferredSize.width, height: Int? = null) {
    // The heights depend on the widths, and the conversation scrolls to its end later
    repeat(2) {
      component.setSize(width, height ?: component.preferredSize.height)
      layOut(component)
      PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
    }
    if (height == null) component.setSize(width, component.preferredSize.height)
    layOut(component)
    component.isOpaque = true
    if (component.background == null) component.background = UIUtil.getPanelBackground()
    save(component, name)
  }

  /** Without a window nothing is laid out by itself. */
  fun layOut(component: Component) = repeat(3) { layOutOnce(component) }

  /** This is how often a window does it after a change. */
  fun layOutOnce(component: Component) {
    component.doLayout()
    (component as? Container)?.components?.forEach(::layOutOnce)
  }

  fun save(component: Component, name: String) {
    val image = BufferedImage(component.width, component.height, BufferedImage.TYPE_INT_RGB)
    val graphics = image.createGraphics()
    graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
    component.paint(graphics)
    graphics.dispose()
    val file = File("build/pictures/$name.png")
    file.parentFile.mkdirs()
    ImageIO.write(image, "png", file)
  }
}
