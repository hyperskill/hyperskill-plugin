package org.hyperskill.academy.learning.newproject.ui

/** What opened the course dialog. Sent to Hyperskill as the target of a `course_dialog` event */
enum class CourseDialogPlace(val code: String) {
  /** **File | Hyperskill Academy | Browse Courses**, or the action found by its name */
  MENU("menu"),

  /** The dialog opens by itself once after the plugin is installed, if the learner hasn't used the plugin before */
  INSTALL("install"),

  /** The notification shown after the learner has closed that dialog without starting a course */
  GREETING("greeting")
}
