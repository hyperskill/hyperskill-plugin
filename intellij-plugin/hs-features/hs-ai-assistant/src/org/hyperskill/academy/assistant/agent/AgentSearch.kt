package org.hyperskill.academy.assistant.agent

import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.util.io.NioFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.getLastModifiedTime
import kotlin.io.path.isDirectory
import kotlin.io.path.isExecutable
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries

/**
 * Looks for the programs of the agents.
 */
internal fun interface AgentSearch {
  /** @param path where the program is, if the person has said it. `null`: look in the usual places */
  fun find(type: AgentType, path: String?): AgentProgram?
}

/** All the agents that are there, also those that can't answer now. */
internal suspend fun AgentSearch.findAll(pathOf: (AgentType) -> String?): List<InstalledAgent> = coroutineScope {
  AgentType.entries.map { type -> async(Dispatchers.IO) { find(type, pathOf(type))?.inspect() } }.awaitAll().filterNotNull()
}

/** Looks in `PATH` and where the installers put the programs. */
internal object AgentsOfThisMachine : AgentSearch by AgentsInFolders({ foldersInPath() + otherFolders(it) })

internal class AgentsInFolders(private val foldersOf: (AgentType) -> List<Path>) : AgentSearch {
  override fun find(type: AgentType, path: String?): AgentProgram? {
    val file = if (path != null) NioFiles.toPath(path)?.takeIf { it.isAbsolute && it.isRegularFile() } else findFile(type)
    return file?.let { AgentProgram(type, listOf(it.toString())) }
  }

  private fun findFile(type: AgentType): Path? {
    val names = if (SystemInfo.isWindows) listOf("${type.programName}.exe", "${type.programName}.cmd") else listOf(type.programName)
    return foldersOf(type).firstNotNullOfOrNull { folder ->
      names.map(folder::resolve).firstOrNull { it.isRegularFile() && it.isExecutable() && isAgent(type, it) }
    }
  }

  /** Whether a file with the right name is the program. */
  private fun isAgent(type: AgentType, file: Path): Boolean = when (type) {
    // VS Code adds a launcher with the same name to `PATH`. It works for an extension of VS Code and may offer to install the program
    AgentType.COPILOT -> file.none { it.toString() == "copilot-shim" || it.toString().startsWith("github.copilot") }
    else -> true
  }
}

private fun foldersInPath(): List<Path> {
  val path = PathEnvironmentVariableUtil.getPathVariableValue() ?: return emptyList()
  return PathEnvironmentVariableUtil.getPathDirs(path).mapNotNull(NioFiles::toPath).filter { it.isAbsolute }
}

/**
 * An IDE started from the dock or the start menu may have a shorter `PATH` than a terminal has, and the desktop app of Codex
 * doesn't add its program to `PATH` at all.
 */
private fun otherFolders(type: AgentType): List<Path> {
  val localAppData = folderFromEnvironment("LOCALAPPDATA")
  val ownFolders = when (type) {
    AgentType.ANTIGRAVITY -> listOf(localAppData?.resolve("agy/bin"))
    AgentType.CODEX -> listOf(localAppData?.resolve("Programs/OpenAI/Codex/bin")) + versionsIn(localAppData?.resolve("OpenAI/Codex/bin"))
    AgentType.CLAUDE, AgentType.COPILOT -> emptyList()
  }
  val commonFolders = buildList {
    add(Path.of(System.getProperty("user.home"), ".local", "bin"))
    if (SystemInfo.isWindows) add(folderFromEnvironment("APPDATA")?.resolve("npm"))
    if (SystemInfo.isMac) {
      add(Path.of("/opt/homebrew/bin"))
      add(Path.of("/usr/local/bin"))
    }
  }
  return (ownFolders + commonFolders).filterNotNull()
}

private fun folderFromEnvironment(variable: String): Path? =
  if (SystemInfo.isWindows) System.getenv(variable)?.let(NioFiles::toPath) else null

/** The folders inside [parent], the newest first. */
private fun versionsIn(parent: Path?): List<Path> {
  if (parent == null || !parent.isDirectory()) return emptyList()
  return try {
    parent.listDirectoryEntries().filter { it.isDirectory() }.sortedByDescending { it.getLastModifiedTime() }
  }
  catch (_: IOException) {
    emptyList()
  }
}
