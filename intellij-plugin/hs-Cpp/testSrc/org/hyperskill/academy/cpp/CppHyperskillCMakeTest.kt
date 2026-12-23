package org.hyperskill.academy.cpp

import com.intellij.ide.fileTemplates.FileTemplateManager
import com.jetbrains.cmake.CMakeListsFileType
import org.hyperskill.academy.cpp.CMakeConstants.CMAKE_DIRECTORY
import org.hyperskill.academy.cpp.CMakeConstants.CMAKE_UTILS
import org.hyperskill.academy.learning.EduTestCase
import org.hyperskill.academy.learning.course
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.courseGeneration.GeneratorUtils
import org.junit.Test

/**
 * Hyperskill code tasks, including stages of some projects, come with `src/main.cpp` only (ALT-11074),
 * so the course CMake project has to build them without a task `CMakeLists.txt`.
 *
 * Templates aren't rendered and the course isn't created on disk: both start Nova machinery that breaks the next tests
 */
class CppHyperskillCMakeTest : EduTestCase() {

  override fun tearDown() {
    try {
      revertNovaCodeInsightSettings()
    }
    finally {
      super.tearDown()
    }
  }

  @Test
  fun `test course CMake project builds tasks without CMakeLists`() {
    val templates = getCppTemplates(course(courseProducer = ::HyperskillCourse, language = cppLanguage) {})

    assertEquals(TemplateInfo(MAIN_CMAKE_LIST_TEMPLATE, CMakeListsFileType.FILE_NAME), templates.mainCMakeList)
    assertEquals(
      listOf(TemplateInfo(CMAKE_UTILS_TEMPLATE, GeneratorUtils.joinPaths(CMAKE_DIRECTORY, CMAKE_UTILS))),
      templates.extraTopLevelFiles
    )

    val mainCMakeList = templateText(MAIN_CMAKE_LIST_TEMPLATE)
    assertTrue("add_subprojects(" in mainCMakeList)
    assertTrue("add_code_tasks(" in mainCMakeList)

    val utils = templateText(CMAKE_UTILS_TEMPLATE)
    assertTrue("macro(add_subprojects" in utils)
    assertTrue("macro(add_code_tasks" in utils)
  }

  @Test
  fun `test required CMake version is the one of the toolchain`() {
    assertEquals("cmake_minimum_required(VERSION 4.1)\n", cMakeMinimumRequiredLine("4.1.2"))
    assertEquals("# cmake_minimum_required(VERSION <specify CMake version here>)\n", cMakeMinimumRequiredLine(null))
  }

  private fun templateText(name: String): String = FileTemplateManager.getDefaultInstance().getInternalTemplate(name).text

  companion object {
    private const val MAIN_CMAKE_LIST_TEMPLATE = "hyperskill.CMakeLists.txt"
    private const val CMAKE_UTILS_TEMPLATE = "hyperskill.cmake.utils.cmake"
  }
}
