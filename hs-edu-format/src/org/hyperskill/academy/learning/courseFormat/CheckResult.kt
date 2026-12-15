package org.hyperskill.academy.learning.courseFormat

import org.hyperskill.academy.learning.courseFormat.EduFormatNames.FAILED_TO_CHECK_URL
import org.hyperskill.academy.learning.courseFormat.EduFormatNames.NO_TESTS_URL
import org.hyperskill.academy.learning.courseFormat.EduTestInfo.Companion.firstFailed
import org.jetbrains.annotations.Nls

data class CheckResult(
  val status: CheckStatus,
  val severity: CheckResultSeverity = CheckResultSeverity.Info,
  val hyperlinkAction: (() -> Unit)? = null,
  val executedTestsInfo: List<EduTestInfo> = emptyList(),
  /** Why the check gave no verdict, for a result with [CheckStatus.Unchecked] status */
  val uncheckedReason: UncheckedReason? = null
) {
  private val firstFailedTest = executedTestsInfo.firstFailed()

  var details: String? = null
    get() = field ?: firstFailedTest?.details

  var diff: CheckResultDiff? = null
    get() = field ?: firstFailedTest?.checkResultDiff

  @Nls(capitalization = Nls.Capitalization.Sentence)
  var message: String = ""
    get() = field.ifBlank { firstFailedTest?.message } ?: ""

  // backward compatibility
  constructor(
    status: CheckStatus,
    @Nls(capitalization = Nls.Capitalization.Sentence) message: String = "",
    details: String? = null,
    diff: CheckResultDiff? = null,
    severity: CheckResultSeverity = CheckResultSeverity.Info,
    hyperlinkAction: (() -> Unit)? = null,
    executedTestsInfo: List<EduTestInfo> = emptyList(),
    uncheckedReason: UncheckedReason? = null
  ) : this(status, severity, hyperlinkAction, executedTestsInfo, uncheckedReason) {
    this.details = details
    this.diff = diff
    this.message = message
  }

  val fullMessage: String get() = if (details == null) message else "$message\n\n$details"

  val isSolved: Boolean get() = status == CheckStatus.Solved

  companion object {
    val NO_LOCAL_CHECK = CheckResult(
      CheckStatus.Unchecked,
      message("check.result.local.check.unavailable"),
      uncheckedReason = UncheckedReason.NO_LOCAL_CHECK
    )
    val SOLVED = CheckResult(CheckStatus.Solved)
    val CANCELED = CheckResult(CheckStatus.Unchecked, message("check.result.canceled"), uncheckedReason = UncheckedReason.CANCELED)

    val noTestsRun: CheckResult
      get() = CheckResult(
        CheckStatus.Unchecked,
        message("check.no.tests.with.help.guide", NO_TESTS_URL),
        uncheckedReason = UncheckedReason.NO_TESTS_RUN
      )

    val failedToCheck: CheckResult
      get() = CheckResult(
        CheckStatus.Unchecked,
        message("error.failed.to.launch.checking.with.help.guide", FAILED_TO_CHECK_URL),
        uncheckedReason = UncheckedReason.FAILED_TO_LAUNCH
      )
  }
}

data class CheckResultDiff(val expected: String, val actual: String, val title: String = "")
