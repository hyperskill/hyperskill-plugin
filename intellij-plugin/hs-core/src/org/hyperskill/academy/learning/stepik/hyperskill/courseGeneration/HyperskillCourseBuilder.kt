package org.hyperskill.academy.learning.stepik.hyperskill.courseGeneration

import com.intellij.openapi.project.Project
import org.hyperskill.academy.learning.*
import org.hyperskill.academy.learning.courseFormat.Course
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.newproject.CourseProjectGenerator
import org.hyperskill.academy.learning.newproject.EduProjectSettings

open class HyperskillCourseBuilder<T : EduProjectSettings>(private val baseCourseBuilder: EduCourseBuilder<T>) : EduCourseBuilder<T> {
  override fun getCourseProjectGenerator(course: Course): CourseProjectGenerator<T>? {
    if (course !is HyperskillCourse) return null
    val generatorBase = baseCourseBuilder.getCourseProjectGenerator(course) ?: return null
    return HyperskillCourseProjectGenerator(generatorBase, this, course)
  }

  /**
   * We have to do this stuff because implementation by delegation still works unstable
   */
  override fun getLanguageSettings(): LanguageSettings<T> = baseCourseBuilder.getLanguageSettings()

  override fun getSupportedLanguageVersions(): List<String> = baseCourseBuilder.getSupportedLanguageVersions()

  override fun refreshProject(project: Project, cause: RefreshCause) = baseCourseBuilder.refreshProject(project, cause)

  override fun taskTemplateName(course: Course): String? = baseCourseBuilder.taskTemplateName(course)

  override fun mainTemplateName(course: Course): String? = baseCourseBuilder.mainTemplateName(course)
}
