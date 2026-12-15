package org.hyperskill.academy.learning.newproject.ui

/** What opened the course dialog. Sent to Hyperskill as the target of a `course_dialog` event */
enum class CourseDialogPlace(val code: String) {
  /** **File | Hyperskill Academy | Browse Courses**, or the action found by its name */
  MENU("menu"),

  /** The notification shown once after the plugin is installed */
  GREETING("greeting")
}
