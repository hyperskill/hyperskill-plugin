package org.hyperskill.academy.mcp

import com.intellij.mcpserver.McpToolset
import com.intellij.mcpserver.annotations.McpDescription
import com.intellij.mcpserver.annotations.McpTool
import com.intellij.mcpserver.mcpFail
import com.intellij.mcpserver.project
import com.intellij.openapi.application.readAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext

/**
 * Tools of the IDE's MCP server that let an agent connected to the IDE act as a mentor on a Hyperskill task.
 *
 * The MCP server finds the tools by their annotations and serializes the results with kotlinx.serialization.
 * The same source works with the MCP Server plugin of 2025.2 to 2026.3: only `@McpTool(name)`, `@McpDescription`,
 * `CoroutineContext.project` and `mcpFail` are used, and they are the same there.
 */
class HyperskillMcpToolset : McpToolset {
  @McpTool(name = "hyperskill_current_task")
  @McpDescription(
    """
    |Returns the Hyperskill task the learner has open in the IDE: the course, lesson and task names, the kind and type
    |of the task, its status, its description as text, the files the learner works in (paths relative to the project
    |root) and what the last check said.
    |The learner is studying. Act as a mentor: explain, ask questions and give hints, and let the learner write the code.
    """
  )
  suspend fun hyperskillCurrentTask(): CurrentTaskInfo {
    val project = currentCoroutineContext().project
    val task = currentTask(project) ?: mcpFail(NO_TASK)
    return readAction { readCurrentTask(project, task) }
  }

  @McpTool(name = "hyperskill_check_task")
  @McpDescription(
    """
    |Checks the learner's solution of the current Hyperskill task, as the Check button of the IDE does: it saves the
    |files, runs the tests of the task and sends the solution to Hyperskill. Returns the status, the message, the name
    |of the failed test and the expected and actual output. A check can take minutes, e.g. in a Gradle project.
    |Use the result to guide the learner to the fix instead of writing it.
    """
  )
  suspend fun hyperskillCheckTask(): CheckOutcome {
    val project = currentCoroutineContext().project
    val (task, result) = try {
      TaskCheckRunner.getInstance(project).check()
    }
    catch (e: TaskCheckRunner.CheckRefusedException) {
      mcpFail(e.message ?: "The check did not start")
    }
    result ?: mcpFail(
      "The check did not finish in ${TaskCheckRunner.CHECK_TIMEOUT}. It may have been cancelled or have failed: see the IDE"
    )
    return CheckOutcome.of(task, result)
  }

  @McpTool(name = "hyperskill_next_step")
  @McpDescription(
    """
    |Tells what comes after the current Hyperskill task: the next stage of the project, the next problem or theory of
    |the topic, or the next activity of the learner's study plan. Nothing is opened.
    """
  )
  suspend fun hyperskillNextStep(): NextStepInfo {
    val project = currentCoroutineContext().project
    val task = currentTask(project) ?: mcpFail(NO_TASK)
    return withContext(Dispatchers.IO) { findNextStep(task) }
  }

  private companion object {
    const val NO_TASK = "No Hyperskill task is open in this project"
  }
}
