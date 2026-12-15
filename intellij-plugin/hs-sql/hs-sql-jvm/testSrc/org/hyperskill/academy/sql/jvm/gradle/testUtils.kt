package org.hyperskill.academy.sql.jvm.gradle

import com.intellij.sql.psi.SqlLanguage
import org.hyperskill.academy.learning.CourseBuilder
import org.hyperskill.academy.learning.course
import org.hyperskill.academy.learning.courseFormat.Course
import org.hyperskill.academy.learning.courseFormat.CourseMode

/**
 * A SQL course that [SqlGradleConfigurator] sets up.
 *
 * Hyperskill SQL courses get [org.hyperskill.academy.sql.core.SqlHyperskillConfigurator] instead: the server checks
 * their stages, so they need no Gradle. [SqlGradleConfigurator] is registered without a course type, so it only gets
 * courses of the default `PyCharm` type, which the plugin itself never creates.
 */
fun sqlCourse(
  courseMode: CourseMode = CourseMode.STUDENT,
  testLanguage: SqlTestLanguage = SqlTestLanguage.KOTLIN,
  buildCourse: CourseBuilder.() -> Unit
): Course {
  return course(
    language = SqlLanguage.INSTANCE,
    courseMode = courseMode,
    courseProducer = ::SqlGradleCourse,
    buildCourse = buildCourse
  ).apply {
    sqlTestLanguage = testLanguage
  }
}

/** [Course] is abstract, and its only subclass in the course format is `HyperskillCourse`. */
private class SqlGradleCourse : Course()
