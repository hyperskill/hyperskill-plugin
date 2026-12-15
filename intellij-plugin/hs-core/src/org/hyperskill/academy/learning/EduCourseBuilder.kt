package org.hyperskill.academy.learning

import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.util.concurrency.annotations.RequiresBlockingContext
import com.intellij.util.concurrency.annotations.RequiresEdt
import org.hyperskill.academy.learning.courseFormat.*
import org.hyperskill.academy.learning.courseFormat.tasks.*
import org.hyperskill.academy.learning.newproject.CourseProjectGenerator
import org.hyperskill.academy.learning.newproject.EduProjectSettings

/**
 * The main interface provides courses creation for some language.
 *
 * @param Settings container type holds course project settings state
 *
 * If you add any new methods here, please do not forget to add it also to
 * @see org.hyperskill.academy.learning.stepik.hyperskill.HyperskillCourseBuilder
 */
interface EduCourseBuilder<Settings : EduProjectSettings> {

  /**
   * Allows to update project modules and the whole project structure
   */
  @RequiresEdt
  @RequiresBlockingContext
  fun refreshProject(project: Project, cause: RefreshCause) {
  }

  fun taskTemplateName(course: Course): String? = null
  fun mainTemplateName(course: Course): String? = taskTemplateName(course)

  /**
   * @return object responsible for language settings
   * @see LanguageSettings
   */
  fun getLanguageSettings(): LanguageSettings<Settings>

  fun getSupportedLanguageVersions(): List<String> = emptyList()

  fun getCourseProjectGenerator(course: Course): CourseProjectGenerator<Settings>? = null

  companion object {
    val LOG = Logger.getInstance(EduCourseBuilder::class.java)
  }
}
