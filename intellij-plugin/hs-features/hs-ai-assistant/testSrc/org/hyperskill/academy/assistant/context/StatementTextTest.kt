package org.hyperskill.academy.assistant.context

import org.hyperskill.academy.assistant.AssistantTestCase
import org.junit.Assert.assertEquals
import org.junit.Test

class StatementTextTest {
  @Test
  fun `test statement of a stage`() = assertEquals(
    """
      ## Objective

      Write the function `average(numbers)`. For an empty list return `0`.

      ## Example

      ```
      average([5, 7])  # 6.0
      average([])      # 0
      ```

      [picture: A chart]
    """.trimIndent(),
    StatementText.fromHtml(AssistantTestCase.STATEMENT)
  )

  @Test
  fun `test lists, tables and scripts`() = assertEquals(
    "Steps:\n\n- read the **input**\n- print it\n\na | b |\n1 | 2 |",
    StatementText.fromHtml(
      "<style>p { color: red }</style><p>Steps:</p><ul><li>read the **input**</li><li>print it</li></ul>" +
      "<script>alert(1)</script><table><tr><th>a</th><th>b</th></tr><tr><td>1</td><td>2</td></tr></table>"
    )
  )
}
