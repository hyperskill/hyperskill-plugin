package org.hyperskill.academy.assistant.ui

import com.intellij.openapi.util.text.StringUtil

/**
 * Turns the message of the assistant into HTML. It knows the small part of Markdown that a chat needs: paragraphs, lists,
 * quotes, blocks of code, `code` and **bold**. Everything else, HTML tags included, is shown as it is written: a message may
 * contain `List<String>`, and nothing in it may load a picture or open a link.
 */
internal object MessageHtml {
  private val BULLET = Regex("""^\s*[-*•]\s+(.*)$""")
  private val NUMBER = Regex("""^\s*(\d+)[.)]\s+(.*)$""")
  private val HEADING = Regex("""^\s*#{1,6}\s+(.*)$""")
  private val QUOTE = Regex("""^\s*>\s?(.*)$""")
  private val CODE = Regex("""`([^`\n]+)`""")
  private val BOLD = Regex("""\*\*(\S(?:.*?\S)?)\*\*""")

  /** A character from the private use area: it has no meaning of its own, so it doesn't appear in a message. */
  private const val CODE_PLACE = '\uE000'

  fun render(markdown: String): String = Renderer().render(markdown)

  /** The text as it is, without Markdown. */
  fun renderPlain(text: String): String = block("p", "", escape(text).replace("\n", "<br>"), isFirst = true)

  private fun escape(text: String): String = StringUtil.escapeXmlEntities(text)

  /** The stylesheets of Swing don't know `:first-child`, so the block that needs no gap above it has a class. */
  private fun block(tag: String, attributes: String, content: String, isFirst: Boolean): String =
    "<$tag$attributes${if (isFirst) " class=\"first\"" else ""}>$content</$tag>"

  private class Renderer {
    private val blocks = mutableListOf<String>()
    private val paragraph = mutableListOf<String>()
    private val quote = mutableListOf<String>()
    private val items = mutableListOf<String>()
    private var listTag = ""
    private var listStart = 1

    fun render(markdown: String): String {
      var code: MutableList<String>? = null
      for (line in markdown.lines()) {
        val openCode = code
        if (line.trimStart().startsWith("```")) {
          if (openCode == null) {
            closeAll()
            code = mutableListOf()
          }
          else {
            addCode(openCode)
            code = null
          }
        }
        else if (openCode != null) openCode += line
        else addLine(line)
      }
      // While the message arrives, the last block of code has no end yet
      code?.let { addCode(it) }
      closeAll()
      return blocks.joinToString("")
    }

    private fun addLine(line: String) {
      val bullet = BULLET.matchEntire(line)
      val number = NUMBER.matchEntire(line)
      val heading = HEADING.matchEntire(line)
      val quoted = QUOTE.matchEntire(line)
      when {
        line.isBlank() -> {
          closeParagraph()
          closeQuote()
        }
        bullet != null -> addItem("ul", 1, bullet.groupValues[1])
        number != null -> addItem("ol", number.groupValues[1].toIntOrNull() ?: 1, number.groupValues[2])
        heading != null -> {
          closeAll()
          addBlock("p", "<b>${inline(heading.groupValues[1])}</b>")
        }
        quoted != null -> {
          closeParagraph()
          closeList()
          quote += inline(quoted.groupValues[1])
        }
        items.isNotEmpty() && paragraph.isEmpty() && line.first().isWhitespace() -> items[items.lastIndex] += "<br>" + inline(line.trim())
        else -> {
          closeList()
          closeQuote()
          paragraph += inline(line.trim())
        }
      }
    }

    private fun addItem(tag: String, number: Int, text: String) {
      closeParagraph()
      closeQuote()
      if (listTag != tag) closeList()
      if (items.isEmpty()) {
        listTag = tag
        listStart = number
      }
      items += inline(text)
    }

    private fun addCode(lines: List<String>) = addBlock("pre", escape(lines.joinToString("\n") { it.trimEnd() }))

    private fun addBlock(tag: String, content: String, attributes: String = "") {
      blocks += block(tag, attributes, content, isFirst = blocks.isEmpty())
    }

    private fun closeParagraph() {
      if (paragraph.isNotEmpty()) addBlock("p", paragraph.joinToString("<br>"))
      paragraph.clear()
    }

    private fun closeQuote() {
      if (quote.isNotEmpty()) addBlock("blockquote", quote.joinToString("<br>"))
      quote.clear()
    }

    private fun closeList() {
      if (items.isNotEmpty()) {
        addBlock(listTag, items.joinToString("") { "<li>$it</li>" }, if (listTag == "ol" && listStart != 1) " start=\"$listStart\"" else "")
      }
      items.clear()
    }

    private fun closeAll() {
      closeParagraph()
      closeQuote()
      closeList()
    }

    private fun inline(text: String): String {
      // What is between backticks is shown as it is, so it's put aside while the rest is processed
      val codes = mutableListOf<String>()
      val withoutCodes = CODE.replace(text.replace(CODE_PLACE, ' ')) {
        codes += "<code>${escape(it.groupValues[1])}</code>"
        CODE_PLACE.toString()
      }
      val html = BOLD.replace(escape(withoutCodes)) { "<b>${it.groupValues[1]}</b>" }
      val rest = codes.iterator()
      return html.map { if (it == CODE_PLACE) rest.next() else it.toString() }.joinToString("")
    }
  }
}
