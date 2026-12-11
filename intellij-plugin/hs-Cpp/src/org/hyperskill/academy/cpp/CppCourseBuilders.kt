package org.hyperskill.academy.cpp

import com.intellij.openapi.progress.runBlockingCancellable
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VfsUtil
import com.jetbrains.cidr.cpp.cmake.workspace.CMakeWorkspace
import org.hyperskill.academy.learning.*
import org.hyperskill.academy.learning.courseFormat.Course
import org.hyperskill.academy.learning.courseFormat.ext.project
import org.hyperskill.academy.learning.newproject.CourseProjectGenerator

class CppGTestCourseBuilder : CppCourseBuilder()

class CppCatchCourseBuilder : CppCourseBuilder()

open class CppCourseBuilder : EduCourseBuilder<CppProjectSettings> {
  override fun taskTemplateName(course: Course): String = CppConfigurator.TASK_CPP
  override fun mainTemplateName(course: Course): String = CppConfigurator.MAIN_CPP

  override fun getCourseProjectGenerator(course: Course): CourseProjectGenerator<CppProjectSettings>? =
    CppCourseProjectGenerator(this, course)

  override fun getLanguageSettings(): LanguageSettings<CppProjectSettings> = CppLanguageSettings()

  override fun getSupportedLanguageVersions(): List<String> = getLanguageVersions()

  override fun refreshProject(project: Project, cause: RefreshCause) {
    runInBackground(project, "Refreshing CMake project") {
      //TODO(launch coroutine properly)
      runBlockingCancellable {
        // if it is a new project it will be initialized, else it will be reloaded only.
        CMakeWorkspace.getInstance(project).linkCMakeProject(VfsUtil.virtualToIoFile(project.courseDir))
      }
    }
  }
}
