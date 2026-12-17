package org.hyperskill.academy.assistant.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class MessageHtmlTest {

  @Test
  fun `test paragraphs`() = doTest(
    "The first line.\nThe second line.\n\nAnother paragraph.",
    "<p class=\"first\">The first line.<br>The second line.</p><p>Another paragraph.</p>"
  )

  @Test
  fun `test tags are text`() = doTest(
    "Use List<String>, not <img src='https://example.com/a.png'>",
    "<p class=\"first\">Use List&lt;String&gt;, not &lt;img src=&#39;https://example.com/a.png&#39;&gt;</p>"
  )

  @Test
  fun `test bold and code`() = doTest(
    "Look at `a **b** <c>` and **this `part`**, but 2 ** 3 ** 4 is a power",
    "<p class=\"first\">Look at <code>a **b** &lt;c&gt;</code> and <b>this <code>part</code></b>, but 2 ** 3 ** 4 is a power</p>"
  )

  @Test
  fun `test bold text`() = doTest("Next comes **Median**.", "<p class=\"first\">Next comes <b>Median</b>.</p>")

  @Test
  fun `test lists`() = doTest(
    "Check:\n- the sum\n  of all\n- the length\n\n1. Read\n2. Count\nThen run it.",
    "<p class=\"first\">Check:</p><ul><li>the sum<br>of all</li><li>the length</li></ul>" +
    "<ol><li>Read</li><li>Count</li></ol><p>Then run it.</p>"
  )

  @Test
  fun `test numbered list goes on after a paragraph`() = doTest(
    "1. Read\n\nText\n\n2. Count",
    "<ol class=\"first\"><li>Read</li></ol><p>Text</p><ol start=\"2\"><li>Count</li></ol>"
  )

  @Test
  fun `test block of code keeps its lines`() = doTest(
    "For example:\n```python\nfor x in a:\n    print(x < 1)\n```\nSee?",
    "<p class=\"first\">For example:</p><pre>for x in a:\n    print(x &lt; 1)</pre><p>See?</p>"
  )

  @Test
  fun `test block of code that is still arriving`() = doTest("```\nx = 1", "<pre class=\"first\">x = 1</pre>")

  @Test
  fun `test heading and quote`() = doTest(
    "## Why\n> The test says\n> no\n\nText",
    "<p class=\"first\"><b>Why</b></p><blockquote>The test says<br>no</blockquote><p>Text</p>"
  )

  @Test
  fun `test plain text`() =
    assertEquals("<p class=\"first\">a **b** &lt;c&gt;<br>d</p>", MessageHtml.renderPlain("a **b** <c>\nd"))

  private fun doTest(markdown: String, html: String) = assertEquals(html, MessageHtml.render(markdown))
}
