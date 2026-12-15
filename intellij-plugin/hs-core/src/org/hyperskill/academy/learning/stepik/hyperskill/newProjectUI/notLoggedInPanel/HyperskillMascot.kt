package org.hyperskill.academy.learning.stepik.hyperskill.newProjectUI.notLoggedInPanel

import com.intellij.openapi.util.IconLoader
import com.intellij.util.IconUtil
import com.intellij.util.ui.GraphicsUtil
import com.intellij.util.ui.JBUI
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.Timer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt

private const val BODY_PATH = "selectCourseDialog/hyperskill/mascot.svg"
private const val ARM_PATH = "selectCourseDialog/hyperskill/mascotArm.svg"

// In the units of the pictures: see their viewBox
private const val BODY_WIDTH = 200.0
private const val BODY_HEIGHT = 250.0
private const val SHOULDER_X = 134.0
private const val SHOULDER_Y = 150.0
private const val ARM_PIVOT_X = 14.0
private const val ARM_PIVOT_Y = 8.0

/** The arm points down at 0 degrees; negative turns it up on the right of the mascot */
private const val REST_DEGREES = -112.0
private const val SWING_DEGREES = -22.0

private const val SWING_MS = 600L
private const val SWINGS = 2
private const val PAUSE_MS = 1800L
private const val FRAME_MS = 33

/**
 * The mascot of Hyperskill, waving on the right of the banner of the course dialog, see [HyperskillTopLoginPanelWithBanner].
 * Its body is `mascot.svg`; `mascotArm.svg` is the arm it waves, painted turned around the shoulder.
 * It swings the arm [SWINGS] times, then rests for [PAUSE_MS] and starts again, while it is shown
 *
 * @param mascotHeight the height, before the IDE's scale
 */
class HyperskillMascot(private val mascotHeight: Int = 170) : JComponent() {
  private val body: Icon = IconLoader.getIcon(BODY_PATH, HyperskillMascot::class.java.classLoader)
  private val arm: Icon = IconLoader.getIcon(ARM_PATH, HyperskillMascot::class.java.classLoader)

  /** The scaled pictures and the scale they were made for, to not scale them on every frame */
  private var scaledFor: Int = 0
  private var scaledBody: Icon = body
  private var scaledArm: Icon = arm

  private val startTime = System.currentTimeMillis()

  private val timer = Timer(FRAME_MS) {
    // Nothing moves during the pause
    if (isShowing && elapsedInCycle() < SWINGS * SWING_MS + 2 * FRAME_MS) {
      repaint()
    }
  }

  init {
    isOpaque = false
  }

  private val scaledHeight: Int
    get() = JBUI.scale(mascotHeight)

  override fun getPreferredSize(): Dimension = Dimension((BODY_WIDTH * scaledHeight / BODY_HEIGHT).roundToInt(), scaledHeight)

  override fun getMinimumSize(): Dimension = preferredSize

  override fun addNotify() {
    super.addNotify()
    timer.start()
  }

  override fun removeNotify() {
    timer.stop()
    super.removeNotify()
  }

  override fun paintComponent(g: Graphics) {
    updateScaledIcons()
    // Pixels in a unit of the pictures
    val unit = scaledHeight / BODY_HEIGHT
    val g2 = g.create() as Graphics2D
    try {
      GraphicsUtil.setupAAPainting(g2)
      g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
      g2.translate((width - preferredSize.width) / 2, (height - scaledHeight) / 2)
      scaledBody.paintIcon(this, g2, 0, 0)
      g2.translate(SHOULDER_X * unit, SHOULDER_Y * unit)
      g2.rotate(Math.toRadians(armDegrees()))
      scaledArm.paintIcon(this, g2, -(ARM_PIVOT_X * unit).roundToInt(), -(ARM_PIVOT_Y * unit).roundToInt())
    }
    finally {
      g2.dispose()
    }
  }

  private fun updateScaledIcons() {
    val height = scaledHeight
    if (height == scaledFor) return
    // Both pictures are in the same units, so they scale alike
    val scale = height.toFloat() / body.iconHeight
    scaledBody = IconUtil.scale(body, this, scale)
    scaledArm = IconUtil.scale(arm, this, scale)
    scaledFor = height
  }

  private fun elapsedInCycle(): Long = (System.currentTimeMillis() - startTime) % (SWINGS * SWING_MS + PAUSE_MS)

  /** Up and back [SWINGS] times, smoothly, then at rest */
  private fun armDegrees(): Double {
    val elapsed = elapsedInCycle()
    if (elapsed >= SWINGS * SWING_MS) return REST_DEGREES
    val phase = 2 * PI * elapsed / SWING_MS
    return REST_DEGREES + SWING_DEGREES * (1 - cos(phase)) / 2
  }
}
