package org.hyperskill.academy.assistant.context

import com.intellij.openapi.project.Project
import com.intellij.openapi.util.SystemInfo

/**
 * Takes the paths of this machine out of a text that leaves it. A stack trace or a compiler message holds full paths,
 * and these contain the name of the user.
 */
internal class PathCleaner(projectPath: String?, homePath: String?) {
  private val replacements: List<Pair<Regex, String>> = buildList {
    // The project usually lies in the home directory, so it goes first
    if (!projectPath.isNullOrBlank()) add(pathRegex(projectPath, withSeparator = true) to "")
    if (!homePath.isNullOrBlank()) add(pathRegex(homePath, withSeparator = false) to "~")
  }

  fun clean(text: String): String = replacements.fold(text) { result, (path, replacement) -> path.replace(result, replacement) }

  private fun pathRegex(path: String, withSeparator: Boolean): Regex {
    val separator = """[/\\]+"""
    val parts = path.split('/', '\\').filter { it.isNotEmpty() }.joinToString(separator) { Regex.escape(it) }
    val start = if (path.startsWith("/")) separator else ""
    // `file:///C:/...` is how Kotlin names a file in its messages
    val pattern = """(?:file:/*(?=[A-Za-z/]))?$start$parts""" + if (withSeparator) """(?:$separator|(?![\w.-]))""" else """(?![\w.-])"""
    return if (SystemInfo.isFileSystemCaseSensitive) Regex(pattern) else Regex(pattern, RegexOption.IGNORE_CASE)
  }

  companion object {
    fun create(project: Project): PathCleaner = PathCleaner(project.basePath, System.getProperty("user.home"))
  }
}
