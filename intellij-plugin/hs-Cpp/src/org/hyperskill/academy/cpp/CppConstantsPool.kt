package org.hyperskill.academy.cpp

import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.util.Version
import com.jetbrains.cidr.cpp.toolchains.CMakeExecutableTool
import com.jetbrains.cidr.cpp.toolchains.CPPToolchains
import org.hyperskill.academy.cpp.messages.EduCppBundle
import org.hyperskill.academy.learning.isUnitTestMode

const val GTEST_VERSION_KEY: String = "GTEST_VERSION"
const val GTEST_VERSION_VALUE: String = "release-1.12.0"

const val GTEST_SOURCE_DIR_KEY: String = "GTEST_SOURCE_DIR"
const val GTEST_SOURCE_DIR_VALUE: String = "googletest-src"

const val GTEST_BUILD_DIR_KEY: String = "GTEST_BUILD_DIR"
const val GTEST_BUILD_DIR_VALUE: String = "googletest-build"

const val CATCH_HEADER_URL_KEY: String = "CATCH_URL"
const val CATCH_HEADER_URL_VALUE: String =
  "https://raw.githubusercontent.com/catchorg/Catch2/de6fe184a9ac1a06895cdd1c9b437f0a0bdf14ad/single_include/catch2/catch.hpp"

const val TEST_FRAMEWORKS_BASE_DIR_KEY: String = "TEST_FRAMEWORK_DIR"
const val TEST_FRAMEWORKS_BASE_DIR_VALUE: String = "test-framework"

const val CMAKE_MINIMUM_REQUIRED_LINE_KEY: String = "CMAKE_MINIMUM_REQUIRED_LINE"
val CMAKE_MINIMUM_REQUIRED_LINE_VALUE: String by lazy {
  val cMakeVersionExtractor = {
    if (isUnitTestMode) {
      // Manually provide `cmake` executable permissions to avoid https://youtrack.jetbrains.com/issue/CPP-28466
      // and make tests work
      makeCmakeExecutable()
    }
    cMakeMinimumRequiredLine(CMakeExecutableTool.readCMakeVersion(CPPToolchains.getInstance().defaultToolchain))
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

/**
 * The same line as in the projects that CLion creates. `CLionProjectWizardUtils` of CLion makes it too, but on 2025.3
 * this class is in a module that other plugins can't depend on
 */
internal fun cMakeMinimumRequiredLine(cMakeVersion: String?): String {
  val version = cMakeVersion?.let { Version.parseVersion(it) }
                ?: return "# cmake_minimum_required(VERSION <specify CMake version here>)\n"
  return "cmake_minimum_required(VERSION ${version.major}.${version.minor})\n"
}

const val CMAKE_PROJECT_NAME_KEY: String = "PROJECT_NAME"

const val CMAKE_CPP_STANDARD_KEY: String = "CPP_STANDARD"

private val ProgressManager.isUnderProgress: Boolean
  get() = hasProgressIndicator() || hasModalProgressIndicator() || hasUnsafeProgressIndicator()
