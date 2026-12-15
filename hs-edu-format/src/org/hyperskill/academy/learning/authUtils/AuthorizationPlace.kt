package org.hyperskill.academy.learning.authUtils

/** Where in the IDE a login or a logout was started. Sent to Hyperskill as the target of a `login` event */
enum class AuthorizationPlace {
  SETTINGS,
  WIDGET,
  START_COURSE_DIALOG,
  SUBMISSIONS_TAB,

  /** A check or sending a solution needed the learner to log in */
  CHECK,

  /** A notification that needed the learner to log in, e.g. to go to the next task */
  NOTIFICATION,

  /** The website asked the IDE to open a task while the learner wasn't logged in */
  WEBSITE,

  UNKNOWN
}
