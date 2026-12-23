package org.hyperskill.academy.mcp

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * Turns the HTML of a task description into plain text with a bit of Markdown: headings, lists and code stay
 * recognizable, styles, pictures and links don't take space in the answer of a tool.
 *
 * The same converter as `StatementText` of the AI assistant prototype (branch `spike/ai-assistant`).
 */
internal object DescriptionText {
  private val HEADINGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")
  private val BLOCKS = setOf("p", "div", "ul", "ol", "table", "blockquote", "section", "details", "summary")
  private val SKIPPED = setOf("script", "style", "head", "noscript", "source", "iframe", "video")
  private val LINE_BREAKS = Regex("""\s*\n\s*""")

  fun fromHtml(html: String): String {
    val out = StringBuilder()
    append(Jsoup.parse(html), out)
    return out.toString()
      .replace(Regex("""[ \t]+\n"""), "\n")
      .replace(Regex("""\n{3,}"""), "\n\n")
      .trim()
  }

  private fun append(node: Node, out: StringBuilder) {
    when (node) {
      is TextNode -> {
        val text = node.text()
        out.append(if (out.isEmpty() || out.last().isWhitespace()) text.trimStart() else text)
      }
      is Element -> appendElement(node, out)
      else -> node.childNodes().forEach { append(it, out) }
    }
  }

  private fun appendElement(element: Element, out: StringBuilder) {
    when (element.normalName()) {
      in SKIPPED -> {}
      "pre" -> out.append("\n\n```\n").append(element.wholeText().trim('\n', '\r')).append("\n```\n\n")
      "code" -> out.append('`').append(element.text()).append('`')
      "br" -> out.append('\n')
      "img" -> element.attr("alt").takeIf { it.isNotBlank() }?.let { out.append("[picture: ").append(it).append(']') }
      "li" -> out.append("\n- ").append(contentOf(element).replace("\n", "\n  "))
      "td", "th" -> out.append(contentOf(element).replace(LINE_BREAKS, " ")).append(" | ")
      in HEADINGS -> {
        out.append("\n\n## ")
        appendChildren(element, out)
        out.append("\n\n")
      }
      "tr" -> {
        appendChildren(element, out)
        out.append("\n")
      }
      in BLOCKS -> {
        out.append("\n\n")
        appendChildren(element, out)
        out.append("\n\n")
      }
      else -> appendChildren(element, out)
    }
  }

  /** Theory has paragraphs in list items and in cells: the blank lines around them would tear the text from its mark */
  private fun contentOf(element: Element): String {
    val content = StringBuilder()
    appendChildren(element, content)
    return content.trim().toString()
  }

  private fun appendChildren(element: Element, out: StringBuilder) {
    element.childNodes().forEach { append(it, out) }
  }
}
