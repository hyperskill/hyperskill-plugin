package org.hyperskill.academy.mcp

import org.junit.Assert.assertEquals
import org.junit.Test

class DescriptionTextTest {
  @Test
  fun `test headings, code and pictures`() = assertEquals(
    """
      ## Objective

      Write the function `average(numbers)`. For an empty list return `0`.

      ```
      average([5, 7])  # 6.0
      ```

      [picture: A chart]
    """.trimIndent(),
    DescriptionText.fromHtml(
      "<h2>Objective</h2><p>Write the function <code>average(numbers)</code>. For an empty list return <code>0</code>.</p>" +
      "<pre><code>average([5, 7])  # 6.0</code></pre><p><img src=\"chart.png\" alt=\"A chart\"></p>"
    )
  )

  @Test
  fun `test lists, tables and scripts`() = assertEquals(
    "Steps:\n\n- read the **input**\n- print it\n\na | b |\n1 | 2 |",
    DescriptionText.fromHtml(
      "<style>p { color: red }</style><p>Steps:</p><ul><li>read the **input**</li><li>print it</li></ul>" +
      "<script>alert(1)</script><table><tr><th>a</th><th>b</th></tr><tr><td>1</td><td>2</td></tr></table>"
    )
  )

  @Test
  fun `test paragraphs in lists and in cells`() = assertEquals(
    """
      Literals:

      - **Integer** numbers
      - strings

        ```
        "text"
        ```

        - in double quotes
      - characters

      Type | Example |
      int | 1 or 2 |
    """.trimIndent(),
    DescriptionText.fromHtml(
      "<p>Literals:</p>\n<ul>\n<li>\n<p>**Integer** numbers</p>\n</li>\n" +
      "<li><p>strings</p><pre><code>\"text\"</code></pre><ul><li><p>in double quotes</p></li></ul></li>\n" +
      "<li><p>characters</p></li>\n</ul>" +
      "<table><tr><th><p>Type</p></th><th><p>Example</p></th></tr><tr><td><p>int</p></td><td><p>1</p><p>or 2</p></td></tr></table>"
    )
  )
}
