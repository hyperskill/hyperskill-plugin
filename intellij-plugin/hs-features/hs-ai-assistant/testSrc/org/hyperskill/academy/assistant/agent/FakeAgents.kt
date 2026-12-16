package org.hyperskill.academy.assistant.agent

import com.intellij.openapi.application.PathManager
import com.intellij.openapi.util.SystemInfo
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

/**
 * A machine with the programs that a test has put on it.
 */
internal class FakeAgents : AgentSearch {
  private val programs: MutableMap<AgentType, AgentProgram> = ConcurrentHashMap()

  /** @param mode what the program does, see [FakeAgent] */
  fun install(type: AgentType, mode: String = "reply"): AgentProgram = program(type, mode).also { programs[type] = it }

  fun uninstall(type: AgentType) {
    programs.remove(type)
  }

  /** The person may also have said where the program is. */
  override fun find(type: AgentType, path: String?): AgentProgram? = if (path == WRONG_PATH) null else programs[type]

  companion object {
    const val WRONG_PATH = "wrong"

    fun program(type: AgentType, mode: String = "reply") = AgentProgram(type, command(type, mode))

    private fun command(type: AgentType, mode: String): List<String> {
      val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
      val classes = PathManager.getJarPathForClass(FakeAgent::class.java) ?: error("Cannot find the fake program")
      return listOf(java, "-cp", classes, FakeAgent::class.java.name, type.id, mode)
    }

    /** Puts the program into [folder] the way an installer does it: npm makes a script that passes the arguments on. */
    fun createScript(folder: Path, type: AgentType, mode: String = "reply"): Path {
      folder.createDirectories()
      val command = command(type, mode).joinToString(" ") { "\"$it\"" }
      if (SystemInfo.isWindows) {
        val file = folder.resolve("${type.programName}.cmd")
        file.writeText("@ECHO off\r\nSETLOCAL\r\nendLocal & $command %*\r\n")
        return file
      }
      val file = folder.resolve(type.programName)
      file.writeText("#!/bin/sh\nexec $command \"$@\"\n")
      file.toFile().setExecutable(true)
      return file
    }
  }
}
