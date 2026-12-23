package org.hyperskill.academy.cpp

import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.jetbrains.cidr.cpp.cmake.projectWizard.CLionProjectWizardUtils
import com.jetbrains.cidr.cpp.toolchains.CMakeExecutableTool
import com.jetbrains.cidr.cpp.toolchains.CPPToolchains
import org.hyperskill.academy.cpp.messages.EduCppBundle
import org.hyperskill.academy.learning.isUnitTestMode

const val CMAKE_MINIMUM_REQUIRED_LINE_KEY: String = "CMAKE_MINIMUM_REQUIRED_LINE"
val CMAKE_MINIMUM_REQUIRED_LINE_VALUE: String by lazy {
  val cMakeVersionExtractor = {
    if (isUnitTestMode) {
      // Manually provide `cmake` executable permissions to avoid https://youtrack.jetbrains.com/issue/CPP-28466
      // and make tests work
      makeCmakeExecutable()
    }
    CLionProjectWizardUtils.getCMakeMinimumRequiredLine(CMakeExecutableTool.readCMakeVersion(CPPToolchains.getInstance().defaultToolchain))
  }

  val progressManager = ProgressManager.getInstance()
  if (progressManager.isUnderProgress) {
    progressManager.runProcess(cMakeVersionExtractor, null)
  }
  else {
    progressManager.run(object : Task.WithResult<String, Nothing>(null, EduCppBundle.message("progress.getting.c.make.version"), false) {
      override fun compute(indicator: ProgressIndicator) = cMakeVersionExtractor()
    })
  }
}

const val CMAKE_PROJECT_NAME_KEY: String = "PROJECT_NAME"

const val CMAKE_CPP_STANDARD_KEY: String = "CPP_STANDARD"

private val ProgressManager.isUnderProgress: Boolean
  get() = hasProgressIndicator() || hasModalProgressIndicator() || hasUnsafeProgressIndicator()
