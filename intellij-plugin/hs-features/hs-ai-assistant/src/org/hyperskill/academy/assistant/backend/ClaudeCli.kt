package org.hyperskill.academy.assistant.backend

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.execution.process.OSProcessUtil
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.util.io.NioFiles
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.hyperskill.academy.assistant.AssistantSettings
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * The command-line program of Claude Code on this machine. It is signed in with the person's own subscription,
 * so the plugin holds no key and knows nothing about the account.
 *
 * @param command the program with the arguments that go before all the others. One element, unless it is a test
 */
internal class ClaudeCli(private val command: List<String>, private val model: String?, private val effort: String?) {

  /**
   * Starts the program in the mode where it waits for a message on its input and prints the reply.
   *
   * The program is an agent by default; here it must not do anything but write a text. It gets no tools and no MCP servers,
   * our own rules instead of its system prompt, and none of the person's settings, plugins, hooks and instructions.
   * The working directory is empty, so it sees no files either.
   */
  fun start(rules: Path): Process {
    val arguments = buildList {
      add("-p")
      add("--input-format"); add("stream-json")
      add("--output-format"); add("stream-json")
      add("--verbose")
      add("--include-partial-messages")
      add("--system-prompt-file"); add(rules.toString())
      add("--tools"); add("")
      add("--strict-mcp-config")
      add("--setting-sources"); add("")
      add("--safe-mode")
      add("--disable-slash-commands")
      add("--no-session-persistence")
      if (model != null) {
        add("--model"); add(model)
      }
      if (effort != null) {
        add("--effort"); add(effort)
      }
    }
    return commandLine(arguments).createProcess()
  }

  /** Whether the person has signed in. The program tells it with its exit code. */
  fun isSignedIn(): Boolean {
    val process = try {
      commandLine(listOf("auth", "status")).createProcess()
    }
    catch (e: ExecutionException) {
      LOG.warn("Failed to start Claude Code", e)
      return false
    }
    process.outputStream.close()
    process.inputStream.use { it.readAllBytes() }
    if (!process.waitFor(STATUS_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
      kill(process)
      return false
    }
    return process.exitValue() == 0
  }

  private fun commandLine(arguments: List<String>): GeneralCommandLine {
    val commandLine = GeneralCommandLine(command + arguments)
      .withWorkingDirectory(emptyDirectory())
      .withCharset(Charsets.UTF_8)
      .withRedirectErrorStream(true)
    val inherited = commandLine.parentEnvironment
    if (inherited.keys.any { it.equals(SESSION_MARK, ignoreCase = true) }) {
      // The IDE was started from a session of Claude Code. Its variables describe that session and would make the program
      // take itself for a part of it
      commandLine
        .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.NONE)
        .withEnvironment(inherited.filterKeys { !isSessionVariable(it) })
    }
    return commandLine
  }

  companion object {
    private val LOG = logger<ClaudeCli>()
    private const val SESSION_MARK = "CLAUDECODE"
    private const val STATUS_TIMEOUT_SECONDS = 10L

    /** @return `null` if the program is not installed */
    fun find(): ClaudeCli? {
      val path = AssistantSettings.claudePath ?: findInPath() ?: return null
      return ClaudeCli(listOf(path), AssistantSettings.claudeModel, AssistantSettings.claudeEffort)
    }

    private fun findInPath(): String? {
      val names = if (SystemInfo.isWindows) listOf("claude.exe", "claude.cmd") else listOf("claude")
      val inPath = names.firstNotNullOfOrNull { PathEnvironmentVariableUtil.findInPath(it)?.path }
      if (inPath != null) return inPath
      // An IDE started from the dock or the start menu may have a shorter PATH than a terminal has
      val inHome = Path.of(System.getProperty("user.home"), ".local", "bin", names.first())
      return inHome.takeIf { Files.isExecutable(it) }?.toString()
    }

    private fun isSessionVariable(name: String): Boolean =
      name.startsWith("CLAUDE", ignoreCase = true) || name.equals("ANTHROPIC_BASE_URL", ignoreCase = true)

    /** A message of the person in the format of `--input-format stream-json`. */
    fun userMessage(text: String): String = buildJsonObject {
      put("type", "user")
      putJsonObject("message") {
        put("role", "user")
        put("content", text)
      }
    }.toString()

    fun kill(process: Process) {
      if (process.isAlive && !OSProcessUtil.killProcessTree(process)) {
        process.destroyForcibly()
      }
    }

    fun emptyDirectory(): Path = NioFiles.createDirectories(PathManager.getSystemDir().resolve("hyperskill-assistant").resolve("empty"))

    /** The rules are too long for a command line on Windows, so the program reads them from a file. */
    fun writeRules(rules: String): Path {
      val file = NioFiles.createDirectories(PathManager.getSystemDir().resolve("hyperskill-assistant")).resolve("rules.md")
      if (!Files.exists(file) || Files.readString(file) != rules) {
        Files.writeString(file, rules)
      }
      return file
    }
  }
}
