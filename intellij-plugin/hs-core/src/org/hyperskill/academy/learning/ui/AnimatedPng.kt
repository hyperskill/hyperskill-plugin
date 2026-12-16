package org.hyperskill.academy.learning.ui

import java.awt.AlphaComposite
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.util.zip.CRC32
import javax.imageio.ImageIO

/**
 * An animated PNG (APNG) cut into its frames. Java reads only the first picture of such a file, so every frame is kept
 * as a PNG of its own and decoded when it is drawn. See the [format](https://wiki.mozilla.org/APNG_Specification).
 *
 * A PNG without animation is read as one frame.
 */
class AnimatedPng private constructor(val width: Int, val height: Int, val frames: List<Frame>) {

  /** How long the whole animation lasts */
  val durationMs: Int = frames.sumOf { it.delayMs }

  /**
   * @param x where the frame is drawn on the canvas, in its pixels
   * @param dispose what happens to the frame's area before the next one is drawn
   * @param blendOver whether the frame is drawn over the canvas, or replaces its area with its own pixels
   */
  class Frame(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val delayMs: Int,
    val dispose: Dispose,
    val blendOver: Boolean,
    private val png: ByteArray
  ) {
    fun decode(): BufferedImage = checkNotNull(ImageIO.read(ByteArrayInputStream(png))) { "A frame that isn't a PNG" }
  }

  enum class Dispose { NONE, BACKGROUND, PREVIOUS }

  /** Draws the frames one after another on a canvas of the animation's size, as a viewer does */
  class Player(private val animation: AnimatedPng) {
    val canvas: BufferedImage = BufferedImage(animation.width, animation.height, BufferedImage.TYPE_INT_ARGB)

    /** The last frame drawn on the canvas, -1 before the first one */
    var frameIndex: Int = -1
      private set

    private var savedArea: BufferedImage? = null

    /**
     * The canvas at [timeMs] from the start, which loops. The frames since the shown one are drawn in order: a frame may
     * change only a part of the canvas
     *
     * @return whether the canvas has changed
     */
    fun showTime(timeMs: Long): Boolean {
      val target = frameAt(timeMs)
      if (target == frameIndex) return false
      if (target < frameIndex) {
        // A new loop starts with an empty canvas
        clear(0, 0, animation.width, animation.height)
        frameIndex = -1
      }
      for (index in frameIndex + 1..target) {
        draw(index)
      }
      return true
    }

    private fun frameAt(timeMs: Long): Int {
      if (animation.durationMs <= 0) return 0
      var time = timeMs % animation.durationMs
      for ((index, frame) in animation.frames.withIndex()) {
        if (time < frame.delayMs) return index
        time -= frame.delayMs
      }
      return animation.frames.lastIndex
    }

    private fun draw(index: Int) {
      animation.frames.getOrNull(index - 1)?.let { dispose(it) }
      val frame = animation.frames[index]
      val image = frame.decode()
      savedArea = if (frame.dispose == Dispose.PREVIOUS) canvas.getSubimage(frame.x, frame.y, frame.width, frame.height).copy() else null
      if (!frame.blendOver) {
        clear(frame.x, frame.y, frame.width, frame.height)
      }
      val g = canvas.createGraphics()
      try {
        g.drawImage(image, frame.x, frame.y, null)
      }
      finally {
        g.dispose()
      }
      frameIndex = index
    }

    private fun dispose(frame: Frame) {
      when (frame.dispose) {
        Dispose.NONE -> {}
        Dispose.BACKGROUND -> clear(frame.x, frame.y, frame.width, frame.height)
        Dispose.PREVIOUS -> savedArea?.let { area ->
          clear(frame.x, frame.y, frame.width, frame.height)
          val g = canvas.createGraphics()
          try {
            g.drawImage(area, frame.x, frame.y, null)
          }
          finally {
            g.dispose()
          }
        }
      }
    }

    private fun clear(x: Int, y: Int, width: Int, height: Int) {
      val g = canvas.createGraphics()
      try {
        g.composite = AlphaComposite.Clear
        g.fillRect(x, y, width, height)
      }
      finally {
        g.dispose()
      }
    }

    private fun BufferedImage.copy(): BufferedImage {
      val copy = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
      val g = copy.createGraphics()
      try {
        g.drawImage(this, 0, 0, null)
      }
      finally {
        g.dispose()
      }
      return copy
    }
  }

  companion object {
    private val SIGNATURE = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0x0D, 0x0A, 0x1A, 0x0A)

    /** Browsers show a frame that has no delay for a tenth of a second */
    private const val DEFAULT_DELAY_MS = 100

    fun read(bytes: ByteArray): AnimatedPng {
      require(bytes.size > SIGNATURE.size && bytes.copyOf(SIGNATURE.size).contentEquals(SIGNATURE)) { "Not a PNG" }
      val buffer = ByteBuffer.wrap(bytes, SIGNATURE.size, bytes.size - SIGNATURE.size)

      var header: ByteArray? = null
      var isAnimated = false
      // Chunks such as the palette and the colour space: every frame needs them
      val sharedChunks = mutableListOf<Pair<String, ByteArray>>()
      val wholeImage = mutableListOf<ByteArray>()
      val frames = mutableListOf<FrameData>()
      var current: FrameData? = null

      while (buffer.remaining() >= 12) {
        val length = buffer.int
        val type = ByteArray(4).also { buffer.get(it) }.toString(Charsets.US_ASCII)
        require(length >= 0 && length <= buffer.remaining() - 4) { "A broken chunk `$type`" }
        val data = ByteArray(length).also { buffer.get(it) }
        buffer.int // CRC
        when (type) {
          "IHDR" -> header = data
          "acTL" -> isAnimated = true
          "fcTL" -> current = FrameData(ByteBuffer.wrap(data)).also { frames += it }
          "IDAT" -> {
            wholeImage += data
            // The first picture is a frame only if its fcTL comes before it
            current?.data?.add(data)
          }
          "fdAT" -> current?.data?.add(data.copyOfRange(4, data.size))
          "IEND" -> break
          else -> if (current == null && wholeImage.isEmpty()) sharedChunks += type to data
        }
      }

      val ihdr = requireNotNull(header) { "A PNG without IHDR" }
      val headerBuffer = ByteBuffer.wrap(ihdr)
      val width = headerBuffer.int
      val height = headerBuffer.int

      if (!isAnimated || frames.isEmpty()) {
        return AnimatedPng(width, height, listOf(Frame(0, 0, width, height, 0, Dispose.NONE, false, bytes)))
      }
      return AnimatedPng(width, height, frames.map { it.toFrame(ihdr, sharedChunks) })
    }

    private class FrameData(fcTL: ByteBuffer) {
      val width: Int
      val height: Int
      val x: Int
      val y: Int
      val delayMs: Int
      val dispose: Dispose
      val blendOver: Boolean
      val data = mutableListOf<ByteArray>()

      init {
        fcTL.int // sequence number
        width = fcTL.int
        height = fcTL.int
        x = fcTL.int
        y = fcTL.int
        val delayNumerator = fcTL.short.toInt() and 0xFFFF
        val delayDenominator = (fcTL.short.toInt() and 0xFFFF).takeIf { it != 0 } ?: 100
        delayMs = (delayNumerator * 1000 / delayDenominator).takeIf { it > 0 } ?: DEFAULT_DELAY_MS
        dispose = Dispose.entries.getOrElse(fcTL.get().toInt()) { Dispose.NONE }
        blendOver = fcTL.get().toInt() == 1
      }

      /** A PNG of the frame alone: the header with its size, the shared chunks and its image data */
      fun toFrame(ihdr: ByteArray, sharedChunks: List<Pair<String, ByteArray>>): Frame {
        val frameHeader = ihdr.copyOf()
        ByteBuffer.wrap(frameHeader).putInt(width).putInt(height)
        val png = ByteArrayOutputStream()
        val out = DataOutputStream(png)
        out.write(SIGNATURE)
        out.writeChunk("IHDR", frameHeader)
        for ((type, chunk) in sharedChunks) {
          out.writeChunk(type, chunk)
        }
        out.writeChunk("IDAT", data.fold(ByteArrayOutputStream()) { all, part -> all.apply { write(part) } }.toByteArray())
        out.writeChunk("IEND", ByteArray(0))
        return Frame(x, y, width, height, delayMs, dispose, blendOver, png.toByteArray())
      }

      private fun DataOutputStream.writeChunk(type: String, data: ByteArray) {
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        writeInt(data.size)
        write(typeBytes)
        write(data)
        val crc = CRC32()
        crc.update(typeBytes)
        crc.update(data)
        writeInt(crc.value.toInt())
      }
    }
  }
}
