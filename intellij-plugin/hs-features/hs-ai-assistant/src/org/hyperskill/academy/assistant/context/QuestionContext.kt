package org.hyperskill.academy.assistant.context

import org.hyperskill.academy.learning.courseFormat.attempts.Dataset
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillTaskType
import org.hyperskill.academy.learning.courseFormat.tasks.QuizTask
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.jsoup.Jsoup

/**
 * The part of a question that isn't in its statement: what there is to choose from and what the learner has given as the
 * answer. The server makes it anew for every attempt, so it comes from the attempt and not from the course files.
 *
 * The formats are the ones of `hyperskill_quiz.js`. Items have no numbers here: their order changes with every attempt.
 */
internal class QuestionContext(
  /** `null` if the answer is typed, or if the form of the question hasn't been loaded yet. */
  val options: String?,
  /** `null` until the learner gives an answer. */
  val answer: String?
) {
  companion object {
    fun of(task: Task): QuestionContext? {
      if (task !is QuizTask || task.blockName in QuizTask.ANSWER_FILES) return null
      val dataset = task.attempt?.dataset
      return QuestionContext(dataset?.let { optionsOf(task.blockName, it) }, answerOf(task))
    }

    fun answerOf(task: Task): String? {
      val quiz = task as? QuizTask ?: return null
      val reply = quiz.reply ?: return null
      return answerOf(quiz.blockName, quiz.attempt?.dataset, reply)?.ifBlank { null }
    }

    private fun optionsOf(blockName: String, dataset: Dataset): String? = when (blockName) {
      HyperskillTaskType.CHOICE.type -> dataset.options?.let { options ->
        val rule = if (dataset.isMultipleChoice) "Any number of these options can be right:" else "One of these options is right:"
        "$rule\n${list(options)}"
      }
      HyperskillTaskType.SORTING.type -> dataset.options?.let { "These items have to be put in the right order:\n${list(it)}" }
      HyperskillTaskType.MATCHING.type -> dataset.pairs?.let { pairs ->
        "Every item of the first list has to be matched with one of the second list.\n\n" +
        "The first list:\n${list(pairs.map { it.first })}\n\n" +
        "The second list:\n${list(pairs.map { it.second })}"
      }
      HyperskillTaskType.PARSONS.type -> dataset.lines?.let { lines ->
        val code = lines.joinToString("\n", transform = ::code)
        "These lines of code have to be put in the right order with the right indents:\n```\n$code\n```"
      }
      HyperskillTaskType.TABLE.type -> {
        val rows = dataset.rows
        val columns = dataset.columns
        if (rows == null || columns == null) null
        else {
          val rule = if (dataset.isCheckbox) "any number of columns" else "one column"
          "For every row $rule of a table can be chosen.\n\nThe rows:\n${list(rows)}\n\nThe columns:\n${list(columns)}"
        }
      }
      HyperskillTaskType.FILL_BLANKS.type -> dataset.components?.let { blanksOf(it) }
      else -> null
    }

    private fun blanksOf(components: List<Dataset.Component>): String? {
      val text = components.firstOrNull()?.text ?: return null
      val blanks = components.drop(1)
      var index = 0
      val numbered = BLANK.replace(text) { "(blank ${++index})" }
      val choices = blanks.withIndex().filter { it.value.options.isNotEmpty() }
        .joinToString("\n") { (number, blank) -> "- blank ${number + 1}: ${blank.options.joinToString(", ", transform = ::plain)}" }
      return "The blanks of this text have to be filled in:\n\n${StatementText.fromHtml(numbered)}" +
             (if (choices.isEmpty()) "" else "\n\nWhat there is to choose from:\n$choices")
    }

    private fun answerOf(blockName: String, dataset: Dataset?, reply: Map<String, Any?>): String? = when (blockName) {
      HyperskillTaskType.CHOICE.type -> chosen(dataset?.options, reply["choices"])?.let(::list)
      HyperskillTaskType.SORTING.type -> ordered(dataset?.options, reply["ordering"])?.let(::list)
      HyperskillTaskType.MATCHING.type -> ordered(dataset?.pairs?.map { it.second }, reply["ordering"])?.let { seconds ->
        dataset?.pairs.orEmpty().zip(seconds).joinToString("\n") { (pair, second) -> "- ${plain(pair.first)} -> ${plain(second)}" }
      }
      HyperskillTaskType.PARSONS.type -> parsonsLines(dataset?.lines, reply["lines"])
      HyperskillTaskType.TABLE.type -> tableRows(reply["choices"])
      HyperskillTaskType.FILL_BLANKS.type -> (reply["blanks"] as? List<*>)?.withIndex()
        ?.joinToString("\n") { (index, value) -> "- blank ${index + 1}: ${plain(value?.toString().orEmpty()).ifEmpty { "empty" }}" }
      else -> TYPED_ANSWERS.firstNotNullOfOrNull { reply[it]?.toString() }
    }

    private fun chosen(options: List<String>?, choices: Any?): List<String>? {
      if (options == null || choices !is List<*>) return null
      return options.filterIndexed { index, _ -> choices.getOrNull(index) == true }
    }

    private fun ordered(items: List<String>?, ordering: Any?): List<String>? {
      if (items == null || ordering !is List<*>) return null
      return ordering.mapNotNull { index -> (index as? Number)?.let { items.getOrNull(it.toInt()) } }
    }

    private fun parsonsLines(lines: List<String>?, answer: Any?): String? {
      if (lines == null || answer !is List<*>) return null
      val code = answer.mapNotNull { item ->
        val line = item as? Map<*, *> ?: return@mapNotNull null
        val text = (line["line_number"] as? Number)?.let { lines.getOrNull(it.toInt()) } ?: return@mapNotNull null
        "    ".repeat((line["level"] as? Number)?.toInt() ?: 0) + code(text)
      }
      return "```\n${code.joinToString("\n")}\n```"
    }

    private fun tableRows(choices: Any?): String? = (choices as? List<*>)?.filterIsInstance<Map<*, *>>()?.joinToString("\n") { row ->
      val columns = (row["columns"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>()
        .filter { it["answer"] == true }
        .joinToString(", ") { plain(it["name"]?.toString().orEmpty()) }
      "- ${plain(row["name_row"]?.toString().orEmpty())}: ${columns.ifEmpty { "nothing" }}"
    }

    private fun list(items: List<String>): String = items.joinToString("\n") { "- ${plain(it)}" }

    /** Options are HTML, as the statement is. */
    private fun plain(html: String): String = StatementText.fromHtml(html)

    /** A line of code is HTML too: it has `&lt;` in the place of `<`. */
    private fun code(html: String): String = Jsoup.parseBodyFragment(html).body().wholeText()

    private val BLANK = Regex("\u25AD")
    private val TYPED_ANSWERS = listOf("number", "text", "formula", "prompt", "file")
  }
}
