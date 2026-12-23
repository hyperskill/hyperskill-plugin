package org.hyperskill.academy.cpp

import com.jetbrains.cmake.CMakeListsFileType
import org.hyperskill.academy.cpp.CMakeConstants.CMAKE_DIRECTORY
import org.hyperskill.academy.cpp.CMakeConstants.CMAKE_UTILS
import org.hyperskill.academy.learning.courseGeneration.GeneratorUtils

object CMakeConstants {
  const val CMAKE_DIRECTORY = "cmake"
  const val CMAKE_UTILS = "utils.cmake"
}

object CppTemplates {
  /**
   * Configures the course project: finds the `CMakeLists.txt` files of the tasks and adds them.
   * Also builds the tasks that come with `src/main.cpp` only, without `CMakeLists.txt` (ALT-11074)
   */
  val mainCMakeList: TemplateInfo = TemplateInfo("hyperskill.CMakeLists.txt", CMakeListsFileType.FILE_NAME)

  /** Files [mainCMakeList] depends on */
  val extraTopLevelFiles: List<TemplateInfo> = listOf(
    TemplateInfo("hyperskill.cmake.utils.cmake", GeneratorUtils.joinPaths(CMAKE_DIRECTORY, CMAKE_UTILS))
  )
}

data class TemplateInfo(private val templateName: String, val generatedFileName: String) {
  private fun getTemplateVariables(projectName: String, cppStandardLine: String) = mapOf(
    CMAKE_MINIMUM_REQUIRED_LINE_KEY to CMAKE_MINIMUM_REQUIRED_LINE_VALUE,
    CMAKE_PROJECT_NAME_KEY to projectName,
    CMAKE_CPP_STANDARD_KEY to cppStandardLine
  )

  fun getText(projectName: String = "", cppStandardLine: String = ""): String =
    GeneratorUtils.getInternalTemplateText(templateName, getTemplateVariables(projectName, cppStandardLine))
}
