package org.hyperskill.academy.assistant.context

import com.intellij.openapi.util.text.StringUtil
import org.hyperskill.academy.assistant.model.CodeLocation
import org.hyperskill.academy.learning.checker.CheckUtils
import org.hyperskill.academy.learning.courseFormat.CheckResult
import org.hyperskill.academy.learning.courseFormat.CheckStatus

internal enum class FailureKind {
  /** The code was not even run: a compiler or a syntax error. Not the point of the task, so it is explained directly. */
  COMPILATION,
  EXCEPTION,
  WRONG_ANSWER,
  TIMEOUT,
  MEMORY,

  /** The check could not run: no SDK, no tests, no connection. Not the learner's fault. */
  ENVIRONMENT
}

/**
 * The result of a check in the form the assistant needs: plain text, without the paths of this machine,
 * together with the code that was checked.
 */
internal class CheckSnapshot private constructor(
  /** `null` means that the check has passed. */
  val failure: FailureKind?,
  val message: String,
  val details: String,
  val expected: String?,
  val actual: String?,
  /** The line of the learner's code that the error itself points at. */
  val errorLocation: CodeLocation?,
  /** The texts of the learner's files at the moment of the check. */
  val checkedFiles: Map<String, String>,
  /** The answer to a question, in words. `null` if the task is not a question. */
  val checkedAnswer: String?
) {
  val isSolved: Boolean get() = failure == null
  val isFailed: Boolean get() = failure != null && failure != FailureKind.ENVIRONMENT

  /**
   * The learner may run the check many times while they work on one problem, and the output may differ a bit every time.
   * The first line of the message names the failed test and the way it failed, so it stands for the problem.
   */
  fun isSameProblem(other: CheckSnapshot): Boolean =
    failure == other.failure && title == other.title && errorName == other.errorName

  val title: String get() = message.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()

  /** For example `ZeroDivisionError: division by zero`. */
  val errorName: String?
    get() {
      if (failure != FailureKind.EXCEPTION) return null
      return ERROR_LINE.findAll("$message\n$details").lastOrNull()?.groupValues?.get(1)?.trim()
    }

  companion object {
    private val ERROR_LINE =
      Regex("""(?m)^\s*(?:Caused by: |Exception in thread "[^"\n]*" )?((?:[\w$]+\.)*[A-Z]\w*(?:Error|Exception)\b(?::[^\n]*)?)""")
    private val ERROR_NAME = Regex("""\b[A-Z]\w*(?:Error|Exception)\b""")
    private val ASSERTION = Regex("""\b(?:AssertionError|AssertionFailedError|ComparisonFailure)\b""")
    private val SYNTAX = Regex("""\b(?:SyntaxError|IndentationError|TabError)\b|[Cc]ompilation (?:failed|error)""")
    private val TIMEOUT = Regex("""running for a long time|infinite loop|[Tt]ime limit exceeded|\b(?:TestTimedOut|Timeout)\w*""")
    private const val MEMORY_LIMIT = "Memory limit exceeded"
    private const val RUNTIME_ERROR = "Runtime error"

    /**
     * How the server ends its comment on a code problem when a test from the statement has failed. The comment starts with
     * `Failed test #1 of 5. Wrong answer` and the input of the test. The other tests are hidden: only their results are named.
     */
    private val SAMPLE_TEST =
      Regex("""\nCorrect output:\n(.*?)\n\s*\nYour code output:\n?(.*?)(?:\n\s*\nError:\n(.*))?\z""", RegexOption.DOT_MATCHES_ALL)

    private val LINK = Regex("""</?a\b[^<>]*>""")
    private val LINE_BREAK = Regex("""<br\s*/?>""")

    /** What the check said about the answer to a question: there is no code, so there is nothing to look for in the output. */
    fun ofQuestion(result: CheckResult, answer: String?): CheckSnapshot {
      val failure = when (result.status) {
        CheckStatus.Solved -> null
        CheckStatus.Failed -> FailureKind.WRONG_ANSWER
        CheckStatus.Unchecked -> FailureKind.ENVIRONMENT
      }
      val message = StatementText.fromHtml(result.message)
      return CheckSnapshot(failure, message, "", null, null, errorLocation = null, checkedFiles = emptyMap(), checkedAnswer = answer)
    }

    fun of(result: CheckResult, checkedFiles: Map<String, String>, paths: PathCleaner): CheckSnapshot {
      val text = paths.clean(messageText(result.message))
      val sampleTest = SAMPLE_TEST.find(text)
      val message = if (sampleTest == null) text else text.take(sampleTest.range.first).trim()
      val details = paths.clean(CheckUtils.removeAttributes(result.details.orEmpty()).trim())
        .ifEmpty { sampleTest?.groupValues?.get(3).orEmpty() }
      return CheckSnapshot(
        failure = failureKind(result, message, details),
        message = message,
        details = details,
        expected = result.diff?.expected ?: sampleTest?.groupValues?.get(1),
        actual = result.diff?.actual ?: sampleTest?.groupValues?.get(2),
        errorLocation = if (result.isSolved) null
        else ErrorLocationFinder.find(details, checkedFiles) ?: ErrorLocationFinder.find(message, checkedFiles),
        checkedFiles = checkedFiles,
        checkedAnswer = null
      )
    }

    private fun failureKind(result: CheckResult, message: String, details: String): FailureKind? {
      if (result.isSolved) return null
      if (result.status == CheckStatus.Unchecked) return FailureKind.ENVIRONMENT
      val text = "$message\n$details"
      return when {
        message == CheckUtils.COMPILATION_FAILED_MESSAGE || message == CheckUtils.SYNTAX_ERROR_MESSAGE -> FailureKind.COMPILATION
        SYNTAX.containsMatchIn(text) -> FailureKind.COMPILATION
        TIMEOUT.containsMatchIn(text) -> FailureKind.TIMEOUT
        text.contains(MEMORY_LIMIT) -> FailureKind.MEMORY
        result.diff != null || text.contains("Wrong answer") -> FailureKind.WRONG_ANSWER
        text.contains(RUNTIME_ERROR) || ERROR_NAME.containsMatchIn(ASSERTION.replace(text, "")) -> FailureKind.EXCEPTION
        else -> FailureKind.WRONG_ANSWER
      }
    }

    /**
     * Some checkers escape the message, some don't, and the messages of the plugin itself have links. Other tags are left alone:
     * they are the output of the learner's program.
     */
    private fun messageText(message: String): String {
      val text = LINE_BREAK.replace(LINK.replace(message, ""), "\n")
      return CheckUtils.removeAttributes(StringUtil.unescapeXmlEntities(text)).trim()
    }
  }
}
