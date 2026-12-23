package org.hyperskill.academy.assistant.backend

import org.hyperskill.academy.assistant.model.CodeLocation
import org.junit.Assert.assertEquals
import org.junit.Test

class ReplyParserTest {
  @Test
  fun `test plain message`() = doTest("What is `len(numbers)`?\n\nThink.", Reply("What is `len(numbers)`?\n\nThink.", null, false))

  @Test
  fun `test commands`() = doTest("@hint\n@line src/main.py:5\n\nLook here.", Reply("Look here.", CodeLocation("src/main.py", 5), true))

  @Test
  fun `test message on the line of a command`() = doTest(
    "@line `main.py:5` Look here.\nAnd think.",
    Reply("Look here.\nAnd think.", CodeLocation("main.py", 5), false)
  )

  @Test
  fun `test command that the model has made up`() = doTest("@fix\n@hint\nLook here.", Reply("Look here.", null, true))

  @Test
  fun `test what only looks like a command`() = doTest(
    "@Override says that the method is inherited.",
    Reply("@Override says that the method is inherited.", null, false)
  )

  @Test
  fun `test command in the middle is a text`() = doTest("Look.\n@line main.py:5", Reply("Look.\n@line main.py:5", null, false))

  @Test
  fun `test commands are never shown while the message arrives`() {
    val raw = "@hint\n@line main.py:5\nLook here."
    val shown = raw.indices.map { ReplyParser.parse(raw.substring(0, it + 1), isComplete = false).text }.distinct()
    assertEquals(listOf("", "L", "Lo", "Loo", "Look", "Look h", "Look he", "Look her", "Look here", "Look here."), shown)
  }

  private fun doTest(raw: String, reply: Reply) = assertEquals(reply, ReplyParser.parse(raw, isComplete = true))
}
