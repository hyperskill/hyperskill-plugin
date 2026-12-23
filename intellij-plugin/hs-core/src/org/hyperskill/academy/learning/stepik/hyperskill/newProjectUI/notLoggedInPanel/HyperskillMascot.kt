package org.hyperskill.academy.learning.stepik.hyperskill.newProjectUI.notLoggedInPanel

import com.intellij.openapi.diagnostic.logger
import com.intellij.util.ui.GraphicsUtil
import com.intellij.util.ui.JBUI
import org.hyperskill.academy.learning.ui.AnimatedPng
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.JComponent
import javax.swing.Timer
import kotlin.math.roundToInt

/** Made from `design/mascot/mascot-wave.svg` of the repository, see the README there */
private const val ANIMATION_PATH = "selectCourseDialog/hyperskill/mascotWave.apng"

private const val FRAME_MS = 33

/**
 * The mascot of Hyperskill, waving on the right of the banner of the course dialog, see [HyperskillTopLoginPanelWithBanner].
 * It plays its animation while it is shown: it waves twice, and then again.
 *
 * @param mascotHeight the height, before the IDE's scale
 */
class HyperskillMascot(private val mascotHeight: Int = 170) : JComponent() {
  private val player: AnimatedPng.Player? = loadAnimation()?.let { AnimatedPng.Player(it) }

  private var startTime = System.currentTimeMillis()

  private val timer = Timer(FRAME_MS) {
    if (isShowing && showCurrentFrame()) {
      repaint()
    }
  }

  init {
    isOpaque = false
  }

  private val scaledHeight: Int
    get() = JBUI.scale(mascotHeight)

  override fun getPreferredSize(): Dimension {
    val canvas = player?.canvas ?: return Dimension(0, 0)
    return Dimension((canvas.width.toDouble() * scaledHeight / canvas.height).roundToInt(), scaledHeight)
  }

  override fun getMinimumSize(): Dimension = preferredSize

  override fun addNotify() {
    super.addNotify()
    // Every time the banner is shown, the mascot starts waving from the beginning
    startTime = System.currentTimeMillis()
    timer.start()
  }

  override fun removeNotify() {
    timer.stop()
    super.removeNotify()
  }

  override fun paintComponent(g: Graphics) {
    val player = player ?: return
    if (player.frameIndex < 0) {
      showCurrentFrame()
    }
    val size = preferredSize
    val g2 = g.create() as Graphics2D
    try {
      GraphicsUtil.setupAAPainting(g2)
      g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
      g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
      g2.drawImage(player.canvas, (width - size.width) / 2, (height - size.height) / 2, size.width, size.height, null)
    }
    finally {
      g2.dispose()
    }
  }

  private fun showCurrentFrame(): Boolean = player?.showTime(System.currentTimeMillis() - startTime) ?: false

  companion object {
    private val LOG = logger<HyperskillMascot>()

    /** Without the picture the banner is still there, only without the mascot */
    private fun loadAnimation(): AnimatedPng? = try {
      val bytes = HyperskillMascot::class.java.classLoader.getResourceAsStream(ANIMATION_PATH)?.use { it.readBytes() }
      if (bytes == null) {
        LOG.warn("No mascot at $ANIMATION_PATH")
        null
      }
      else {
        AnimatedPng.read(bytes)
      }
    }
    catch (e: Exception) {
      LOG.warn("Can't read the mascot at $ANIMATION_PATH", e)
      null
    }
  }
}
