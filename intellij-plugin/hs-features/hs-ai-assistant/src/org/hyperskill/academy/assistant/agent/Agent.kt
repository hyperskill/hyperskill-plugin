package org.hyperskill.academy.assistant.agent

import com.intellij.execution.ExecutionException
import java.io.IOException
import java.io.OutputStream

/**
 * @param rules who the model is here and how it behaves
 * @param effort `low`, `medium` or `high`, `null` for the default of the program
 * @param role names the file with the [rules]: the assistant and its judge are started side by side with different ones
 */
internal class AgentOptions(val rules: String, val model: String?, val effort: String?, val role: String = "rules")

/**
 * Knows how to ask one of the programs from [AgentType]: each has its own arguments and its own format of a request and of a reply.
 * One process writes one reply.
 */
internal abstract class Agent(protected val program: AgentProgram, protected val options: AgentOptions) {
  val type: AgentType get() = program.type

  /** Whether it makes replies faster to start a process in advance and let it wait for the request. */
  open val canWait: Boolean get() = false

  /** What can be found out before the first [start]. Called in advance, in the background. */
  open fun prepare() {}

  /**
   * Starts the program in the mode where it takes a request from its input and prints the reply. It gets no tools,
   * none of the person's own settings that can be left out, and an empty working directory.
   */
  @Throws(ExecutionException::class, IOException::class)
  abstract fun start(): Process

  /** Gives the request to a process that was started by [start]. */
  @Throws(IOException::class)
  abstract fun send(request: String, input: OutputStream)

  abstract fun newOutput(): AgentOutput

  /** The request for a program whose own system prompt can't be replaced. */
  protected fun withRules(request: String): String = options.rules.trimEnd() + "\n\n" + request
}
