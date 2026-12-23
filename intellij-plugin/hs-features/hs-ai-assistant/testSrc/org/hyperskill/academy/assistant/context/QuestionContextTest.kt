package org.hyperskill.academy.assistant.context

import com.fasterxml.jackson.databind.ObjectMapper
import org.hyperskill.academy.learning.courseFormat.attempts.Attempt
import org.hyperskill.academy.learning.courseFormat.attempts.Dataset
import org.hyperskill.academy.learning.courseFormat.tasks.QuizTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The datasets and the replies are in the format of the server, see `hyperskill_quiz.js`. */
class QuestionContextTest {

  @Test
  fun `test choice`() = doTest(
    "choice",
    """{"is_multiple_choice": true, "options": ["<p>a &lt; b</p>", "<code>b</code>", "c"]}""",
    """{"choices": [true, false, true]}""",
    "Any number of these options can be right:\n- a < b\n- `b`\n- c",
    "- a < b\n- c"
  )

  @Test
  fun `test sorting`() = doTest(
    "sorting",
    """{"options": ["second", "first"]}""",
    """{"ordering": [1, 0]}""",
    "These items have to be put in the right order:\n- second\n- first",
    "- first\n- second"
  )

  @Test
  fun `test matching`() = doTest(
    "matching",
    """{"pairs": [{"first": "int", "second": "a text"}, {"first": "String", "second": "a number"}]}""",
    """{"ordering": [1, 0]}""",
    "Every item of the first list has to be matched with one of the second list.\n\nThe first list:\n- int\n- String\n\n" +
    "The second list:\n- a text\n- a number",
    "- int -> a number\n- String -> a text"
  )

  @Test
  fun `test lines of code`() = doTest(
    "parsons",
    """{"lines": ["print(i)", "while i &lt; 3:"]}""",
    """{"lines": [{"line_number": 1, "level": 0}, {"line_number": 0, "level": 1}]}""",
    "These lines of code have to be put in the right order with the right indents:\n```\nprint(i)\nwhile i < 3:\n```",
    "```\nwhile i < 3:\n    print(i)\n```"
  )

  @Test
  fun `test table`() = doTest(
    "table",
    """{"rows": ["1 + 1", "'a'"], "columns": ["number", "text"], "is_checkbox": false}""",
    """{"choices": [{"name_row": "1 + 1", "columns": [{"name": "number", "answer": true}, {"name": "text", "answer": false}]},
                    {"name_row": "'a'", "columns": [{"name": "number", "answer": false}, {"name": "text", "answer": false}]}]}""",
    "For every row one column of a table can be chosen.\n\nThe rows:\n- 1 + 1\n- 'a'\n\nThe columns:\n- number\n- text",
    "- 1 + 1: number\n- 'a': nothing"
  )

  @Test
  fun `test blanks`() = doTest(
    "fill-blanks",
    """{"components": [{"type": "text", "text": "<p>An \u25AD is a whole \u25AD.</p>"},
                       {"type": "select", "options": ["int", "str"]}, {"type": "input"}]}""",
    """{"blanks": ["int", ""]}""",
    "The blanks of this text have to be filled in:\n\nAn (blank 1) is a whole (blank 2).\n\n" +
    "What there is to choose from:\n- blank 1: int, str",
    "- blank 1: int\n- blank 2: empty"
  )

  @Test
  fun `test typed answers`() {
    doTest("number", null, """{"number": "42"}""", null, "42")
    doTest("string", null, """{"text": "two words", "files": []}""", null, "two words")
    doTest("math", null, """{"formula": "2*x", "files": []}""", null, "2*x")
  }

  @Test
  fun `test the form that hasn't been loaded yet`() {
    val context = QuestionContext.of(QuizTask().apply { blockName = "choice" })!!
    assertNull(context.options)
    assertNull(context.answer)
  }

  @Test
  fun `test a step answered with a file is not a question`() = assertNull(QuestionContext.of(QuizTask().apply { blockName = "sql" }))

  private fun doTest(blockName: String, dataset: String?, reply: String, options: String?, answer: String?) {
    val mapper = ObjectMapper()
    val task = QuizTask()
    task.blockName = blockName
    task.attempt = Attempt(1).apply { this.dataset = dataset?.let { mapper.readValue(it, Dataset::class.java) } }
    @Suppress("UNCHECKED_CAST")
    task.reply = mapper.readValue(reply, Map::class.java) as Map<String, Any?>
    val context = QuestionContext.of(task)!!
    assertEquals(options, context.options)
    assertEquals(answer, context.answer)
  }
}
