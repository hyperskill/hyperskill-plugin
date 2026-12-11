package org.hyperskill.academy.python.learning

import org.hyperskill.academy.learning.*
import org.hyperskill.academy.learning.courseFormat.Course
import org.hyperskill.academy.learning.newproject.CourseProjectGenerator
import org.hyperskill.academy.python.learning.PyConfigurator.Companion.MAIN_PY
import org.hyperskill.academy.python.learning.PyConfigurator.Companion.TASK_PY
import org.hyperskill.academy.python.learning.newproject.PyCourseProjectGenerator
import org.hyperskill.academy.python.learning.newproject.PyLanguageSettings
import org.hyperskill.academy.python.learning.newproject.PyProjectSettings

class PyNewCourseBuilder : EduCourseBuilder<PyProjectSettings> {
  override fun taskTemplateName(course: Course): String = TASK_PY
  override fun mainTemplateName(course: Course): String = MAIN_PY
  override fun getLanguageSettings(): LanguageSettings<PyProjectSettings> = PyLanguageSettings()

  override fun getSupportedLanguageVersions(): List<String> = getSupportedVersions()

  override fun getCourseProjectGenerator(course: Course): CourseProjectGenerator<PyProjectSettings> {
    return object : PyCourseProjectGenerator(this@PyNewCourseBuilder, course) {
      override fun createAdditionalFiles(holder: CourseInfoHolder<Course>) {
        // do nothing, independently of what could a base PyCourseProjectGenerator create
      }
    }
  }

  companion object {
  }
}
