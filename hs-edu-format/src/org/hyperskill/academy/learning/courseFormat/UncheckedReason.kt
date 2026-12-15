package org.hyperskill.academy.learning.courseFormat

/**
 * Why a check of a learner's solution ended without a verdict.
 *
 * Hyperskill stores [code] with the check event, so a code must keep its meaning once released
 */
enum class UncheckedReason(val code: String) {
  /** The language's SDK, interpreter or toolchain isn't configured */
  NO_SDK("no_sdk"),

  /** The configured SDK isn't the one the course needs, e.g. a JDK of another version */
  UNSUPPORTED_SDK("unsupported_sdk"),

  /** The build tool (Gradle, sbt, Cargo, npm) hasn't set up the project or its dependencies */
  PROJECT_NOT_IMPORTED("project_not_imported"),

  /** The tests could not be started */
  FAILED_TO_LAUNCH("failed_to_launch"),

  /** The tests were started, but none of them reported a result */
  NO_TESTS_RUN("no_tests_run"),

  /** The learner stopped the check */
  CANCELED("canceled"),

  /** The task can't be checked in the IDE */
  NO_LOCAL_CHECK("no_local_check");
}
