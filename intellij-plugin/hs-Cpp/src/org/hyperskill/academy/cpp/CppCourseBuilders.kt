package org.hyperskill.academy.cpp

import com.intellij.openapi.diagnostic.Logger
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
      val workspace = CMakeWorkspace.getInstance(project)
      // An initialized workspace is reloaded, which fails until its watcher is ready.
      // That happens while CLion is still loading the just opened project, and the loading picks up the current files anyway
      if (workspace.isInitialized && !workspace.isWatcherInitialized) {
        LOG.info("Skipping CMake project refresh: CMake workspace is still being initialized")
        return@runInBackground
      }
      //TODO(launch coroutine properly)
      runBlockingCancellable {
        // if it is a new project it will be initialized, else it will be reloaded only.
        workspace.linkCMakeProject(VfsUtil.virtualToIoFile(project.courseDir))
      }
    }
  }

  companion object {
    private val LOG: Logger = Logger.getInstance(CppCourseBuilder::class.java)
  }
}
