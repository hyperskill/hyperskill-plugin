package org.hyperskill.academy.learning.stepik.hyperskill.metrics

import org.hyperskill.academy.learning.Err
import org.hyperskill.academy.learning.Ok
import org.hyperskill.academy.learning.Result
import org.hyperskill.academy.learning.courseFormat.ext.CourseValidationResult
import org.hyperskill.academy.learning.courseFormat.ext.PluginsRequired
import org.hyperskill.academy.learning.courseFormat.ext.ValidationErrorMessage
import org.hyperskill.academy.learning.courseFormat.ext.ValidationErrorMessageWithHyperlinks

/**
 * How a request from the website to open a stage or a problem ended.
 * Hyperskill stores [code] with the event, so a code must keep its meaning once released
 */
enum class OpenInIdeOutcome(val code: String) {
  /** The project is open, whether it was already open, reopened or created */
  OPENED("opened"),

  /** The learner closed the dialog that creates the project */
  CANCELED("canceled"),

  /** The project could not be opened. The event's reason tells why, see [failureReason] */
  FAILED("failed");

  companion object {
    fun of(result: Result<Boolean, CourseValidationResult>): OpenInIdeOutcome = when (result) {
      is Ok -> if (result.value) OPENED else CANCELED
      is Err -> FAILED
    }

    /**
     * The kind of the failure, not its message: a message can contain paths with the learner's name.
     * The message itself is in the log
     */
    @Suppress("DEPRECATION")
    fun failureReason(result: Result<Boolean, CourseValidationResult>): String? = when (result) {
      is Ok -> null
      is Err -> when (result.error) {
        is PluginsRequired -> "plugins_required"
        is ValidationErrorMessageWithHyperlinks -> "not_supported"
        is ValidationErrorMessage -> "error"
      }
    }
  }
}
