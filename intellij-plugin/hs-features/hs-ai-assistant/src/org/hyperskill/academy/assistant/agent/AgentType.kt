package org.hyperskill.academy.assistant.agent

import org.jetbrains.annotations.NonNls

/**
 * The command-line programs that can answer for the assistant. The person has installed one of them and signed in to it,
 * so the plugin holds no key and knows nothing about the account.
 *
 * Each of them is an agent by default: it reads files, runs commands and follows the person's own settings. Here it must do
 * nothing but write a text, so only a program that can be started without tools may be in this list.
 *
 * [CLAUDE] and [CODEX] were checked on live models. [ANTIGRAVITY] and [COPILOT] are written by their documentation
 * and have never been started.
 *
 * @param id how the choice is stored, and the option of the registry key `hyperskill.assistant.backend`
 * @param programName what is typed in a terminal to start the program
 * @param signInCommand what is typed there to sign in
 * @param statusArguments with these arguments the exit code of the program says whether the person is signed in.
 * `null` if there is no such command
 * @param defaultModel the model that answers while the person has not named another one. `null` leaves it to the program
 * @param minVersion the first version that can be started without tools, `null` if it isn't known
 */
internal enum class AgentType(
  @NonNls val id: String,
  @NonNls val title: String,
  @NonNls val programName: String,
  @NonNls val signInCommand: String,
  val statusArguments: List<String>?,
  @NonNls val defaultModel: String? = null,
  @NonNls val minVersion: String? = null
) {
  ANTIGRAVITY("antigravity", "Antigravity", "agy", "agy login", statusArguments = listOf("login", "--status")),
  CLAUDE("claude", "Claude Code", "claude", "claude auth login", statusArguments = listOf("auth", "status"), defaultModel = "sonnet"),
  CODEX("codex", "Codex", "codex", "codex login", statusArguments = listOf("login", "status")),

  /** Versions before 1.0.115 take an empty list of tools for no list at all and give the model every tool. */
  COPILOT("copilot", "GitHub Copilot", "copilot", "copilot login", statusArguments = null, minVersion = "1.0.115");

  fun createAgent(program: AgentProgram, options: AgentOptions): Agent = when (this) {
    ANTIGRAVITY -> AntigravityAgent(program, options)
    CLAUDE -> ClaudeAgent(program, options)
    CODEX -> CodexAgent(program, options)
    COPILOT -> CopilotAgent(program, options)
  }

  companion object {
    fun byId(id: String?): AgentType? = entries.find { it.id == id }
  }
}
