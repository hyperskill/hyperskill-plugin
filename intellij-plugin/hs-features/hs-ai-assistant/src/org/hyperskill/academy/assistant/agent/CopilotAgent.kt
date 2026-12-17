package org.hyperskill.academy.assistant.agent

import java.io.OutputStream

/**
 * GitHub Copilot CLI with a request from the pipe. Written by its
 * [reference](https://docs.github.com/en/copilot/reference/copilot-cli-reference/cli-command-reference) and never started.
 *
 * Its system prompt can't be replaced, so the rules go before the request. It prints the text of the reply and nothing else.
 */
internal class CopilotAgent(program: AgentProgram, options: AgentOptions) : Agent(program, options) {
  override fun start(): Process {
    val arguments = buildList {
      add("--silent")
      // An empty list: the model gets no tools
      add("--available-tools=")
      add("--disable-builtin-mcps")
      add("--no-custom-instructions")
      add("--no-ask-user")
      add("--no-auto-update")
      add("--no-color")
      options.model?.let { add("--model=$it") }
      options.effort?.let { add("--effort=$it") }
    }
    return program.commandLine(arguments)
      .withEnvironment("COPILOT_ALLOW_ALL", "false")
      .withEnvironment("COPILOT_ASSISTED_APPROVAL", "false")
      .createProcess()
  }

  override fun send(request: String, input: OutputStream) = input.use { it.write(withRules(request).toByteArray()) }

  override fun newOutput(): AgentOutput = PlainOutput()
}
