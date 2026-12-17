package org.hyperskill.academy.assistant.agent

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.OSProcessUtil
import com.intellij.execution.util.ExecUtil
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.io.NioFiles
import com.intellij.util.text.VersionComparatorUtil
import java.nio.file.Files
import java.nio.file.Path

/**
 * The program of an agent on this machine.
 *
 * @param command the program with the arguments that go before all the others. One element, unless it is a test
 */
internal class AgentProgram(val type: AgentType, private val command: List<String>) {
  val path: String get() = command.first()

  /** A program may disappear while the IDE is open: the desktop app of Codex puts every new version into a folder of its own. */
  val exists: Boolean get() = NioFiles.toPath(path)?.let(Files::exists) == true

  fun commandLine(arguments: List<String>): GeneralCommandLine {
    val commandLine = GeneralCommandLine(command + arguments)
      .withWorkingDirectory(emptyDirectory())
      .withCharset(Charsets.UTF_8)
    val inherited = commandLine.parentEnvironment
    if (inherited.keys.any { it.equals(CLAUDE_SESSION, ignoreCase = true) }) {
      // The IDE was started from a session of Claude Code. Its variables describe that session and would make the program
      // take itself for a part of it
      commandLine
        .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.NONE)
        .withEnvironment(inherited.filterKeys { !isSessionVariable(it) })
    }
    return commandLine
  }

  /**
   * Runs a command that ends by itself and doesn't ask the model.
   *
   * @return `null` if the program didn't start or didn't end in time
   */
  fun run(arguments: List<String>): Outcome? {
    val output = try {
      ExecUtil.execAndGetOutput(commandLine(arguments), RUN_TIMEOUT_MILLIS)
    }
    catch (e: ExecutionException) {
      LOG.warn("Failed to start ${type.title}: ${e.message}")
      return null
    }
    if (output.isTimeout) {
      LOG.warn("${type.title} gave no answer to $arguments in time")
      return null
    }
    return Outcome(output.exitCode, output.stdout + output.stderr)
  }

  /** Finds out whether the program can answer. It takes a fraction of a second. */
  fun inspect(): InstalledAgent {
    val version = run(listOf("--version"))?.let { VERSION.find(it.text)?.value }
    val isTooOld = version != null && type.minVersion != null && VersionComparatorUtil.compare(version, type.minVersion) < 0
    val problem = when {
      isTooOld -> AgentProblem.TOO_OLD
      type.statusArguments != null && run(type.statusArguments)?.exitCode != 0 -> AgentProblem.NOT_SIGNED_IN
      else -> null
    }
    return InstalledAgent(this, version, problem)
  }

  class Outcome(val exitCode: Int, val text: String)

  companion object {
    private val LOG = logger<AgentProgram>()
    private const val CLAUDE_SESSION = "CLAUDECODE"
    private const val RUN_TIMEOUT_MILLIS = 10_000
    private val VERSION = Regex("""\d+(?:\.\d+)+(?:-[\w.]+)?""")

    private val directory: Path get() = PathManager.getSystemDir().resolve("hyperskill-assistant")

    private fun isSessionVariable(name: String): Boolean =
      name.startsWith("CLAUDE", ignoreCase = true) || name.equals("ANTHROPIC_BASE_URL", ignoreCase = true)

    /** Where there are no files, there is nothing to read. */
    private fun emptyDirectory(): Path = NioFiles.createDirectories(directory.resolve("empty"))

    /** The rules are too long for a command line on Windows, so a program reads them from a file. */
    fun writeRules(type: AgentType, role: String, rules: String): Path {
      val file = NioFiles.createDirectories(directory).resolve("$role-${type.id}.md")
      if (!Files.exists(file) || Files.readString(file) != rules) {
        Files.writeString(file, rules)
      }
      return file
    }

    fun kill(process: Process) {
      if (process.isAlive && !OSProcessUtil.killProcessTree(process)) {
        process.destroyForcibly()
      }
    }
  }
}

/** Why an agent can't answer. */
internal enum class AgentProblem { NOT_FOUND, TOO_OLD, NOT_SIGNED_IN }

/**
 * An agent that was found on this machine.
 *
 * @param version `null` if the program didn't tell it
 * @param problem `null` if nothing is known that keeps the agent from answering
 */
internal class InstalledAgent(val program: AgentProgram, val version: String?, val problem: AgentProblem?) {
  val type: AgentType get() = program.type
}
