package org.hyperskill.academy.learning.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

class AnimatedPngTest {

  private val mascot: AnimatedPng by lazy {
    val bytes = javaClass.classLoader.getResourceAsStream(MASCOT)?.use { it.readBytes() } ?: error("No $MASCOT")
    AnimatedPng.read(bytes)
  }

  @Test
  fun `every frame of the mascot is read and fits the canvas`() {
    assertEquals(256, mascot.width)
    assertEquals(256, mascot.height)
    assertTrue("Frames: ${mascot.frames.size}", mascot.frames.size > 1)
    assertTrue("Duration: ${mascot.durationMs}", mascot.durationMs in 1000..10_000)
    for ((index, frame) in mascot.frames.withIndex()) {
      val image = frame.decode()
      assertEquals("The width of frame $index", frame.width, image.width)
      assertEquals("The height of frame $index", frame.height, image.height)
      assertTrue("Frame $index is outside the canvas", frame.x + frame.width <= mascot.width && frame.y + frame.height <= mascot.height)
    }
  }

  @Test
  fun `the canvas is the same however the player got to a moment`() {
    val moment = mascot.durationMs * 2L / 3
    val direct = AnimatedPng.Player(mascot)
    direct.showTime(moment)

    val stepByStep = AnimatedPng.Player(mascot)
    for (time in 0L..moment step 50) {
      stepByStep.showTime(time)
    }
    stepByStep.showTime(moment)

    assertEquals(direct.frameIndex, stepByStep.frameIndex)
    assertArrayEquals(direct.canvas.pixels(), stepByStep.canvas.pixels())
  }

  @Test
  fun `the animation loops`() {
    val first = AnimatedPng.Player(mascot)
    first.showTime(0)
    val player = AnimatedPng.Player(mascot)
    player.showTime(mascot.durationMs - 1L)
    assertEquals(mascot.frames.lastIndex, player.frameIndex)
    assertFalse("The canvas should change", player.canvas.pixels().contentEquals(first.canvas.pixels()))

    assertTrue(player.showTime(mascot.durationMs.toLong()))
    assertEquals(0, player.frameIndex)
    assertArrayEquals(first.canvas.pixels(), player.canvas.pixels())
  }

  @Test
  fun `a png without animation is one frame`() {
    val image = BufferedImage(3, 2, BufferedImage.TYPE_INT_ARGB)
    image.setRGB(1, 1, Color.RED.rgb)
    val bytes = ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()

    val png = AnimatedPng.read(bytes)

    assertEquals(1, png.frames.size)
    val player = AnimatedPng.Player(png)
    player.showTime(12345)
    assertEquals(Color.RED.rgb, player.canvas.getRGB(1, 1))
    assertEquals(0, player.canvas.getRGB(0, 0))
  }

  private fun BufferedImage.pixels(): IntArray = getRGB(0, 0, width, height, null, 0, width)

  companion object {
    private const val MASCOT = "selectCourseDialog/hyperskill/mascotWave.apng"
  }
}
