package org.hyperskill.academy.assistant.ui

import com.intellij.ui.JBColor
import java.awt.Color

/**
 * The first value is for light themes, the second one is for dark themes.
 */
internal object AssistantColors {
  val bubble: Color = color("bubble", 0xFFFFFF, 0x393B40)
  val bubbleBorder: Color = color("bubbleBorder", 0xDFE1E5, 0x43454A)
  val learnerBubble: Color = color("learnerBubble", 0xD4E2FF, 0x2E436E)

  val chip: Color = color("chip", 0xFFFFFF, 0x2B2D30)
  val chipHover: Color = color("chipHover", 0xEDF3FF, 0x35538F)
  val chipBorder: Color = color("chipBorder", 0xA0BDF8, 0x4B6FB8)
  val chipText: Color = color("chipText", 0x2E55A3, 0xA9C4FF)

  val hintPopup: Color = color("hintPopup", 0xFFFAEB, 0x3D3A32)
  val hintBorder: Color = color("hintBorder", 0xF2BF57, 0xBA9752)
  val hintLine: Color = color("hintLine", 0xFFF1CC, 0x45402F)

  val notice: Color = color("notice", 0xFFF6DE, 0x3D3223)
  val noticeBorder: Color = color("noticeBorder", 0xF5D273, 0x5E4D33)

  val code: Color = color("code", 0xEBECF0, 0x2B2D30)

  private fun color(name: String, light: Int, dark: Int): Color = JBColor.namedColor("Hyperskill.Assistant.$name", JBColor(light, dark))
}
