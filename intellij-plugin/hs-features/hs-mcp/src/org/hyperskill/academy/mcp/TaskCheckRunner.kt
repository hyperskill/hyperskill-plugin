package org.hyperskill.academy.mcp

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUiKind
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.WriteIntentReadAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.util.concurrency.annotations.RequiresEdt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import org.hyperskill.academy.learning.checker.CheckListener
import org.hyperskill.academy.learning.courseFormat.CheckResult
import org.hyperskill.academy.learning.courseFormat.EduTestInfo.Companion.firstFailed
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.taskToolWindow.ui.TaskToolWindowView
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** What the Check action said about a task */
@Serializable
data class CheckOutcome(
  val task: String,
  /** `solved`, `failed`, or `unchecked` when the check gave no verdict */
  val status: String,
  val message: String,
  val failedTest: String?,
  val expected: String?,
  val actual: String?,
  /** More output of the failed test, such as a stack trace */
  val details: String?,
) {
  companion object {
    fun of(task: Task, result: CheckResult): CheckOutcome = CheckOutcome(
      task = task.presentableName,
      status = result.status.presentableName,
      message = plainText(result.message),
      failedTest = result.executedTestsInfo.firstFailed()?.name,
      expected = result.diff?.expected?.limited(),
      actual = result.diff?.actual?.limited(),
      details = result.details?.takeIf { it.isNotBlank() }?.limited(),
    )
  }
}

/**
 * Runs the Check action of the Task tool window, the same one the learner clicks, and waits for its result.
 *
 * So the agent's check does everything the button does: it saves the files, restores the tests, runs them, sends the
 * solution to Hyperskill and shows the result in the IDE.
 */
@Service(Service.Level.PROJECT)
class TaskCheckRunner(private val project: Project) {
  private val pending = AtomicReference<PendingCheck?>(null)

  class PendingCheck internal constructor(val task: Task) {
    @Volatile
    internal var started: Boolean = false
    internal val result: CompletableDeferred<CheckResult> = CompletableDeferred()
  }

  sealed class Start {
    class Started(val check: PendingCheck) : Start()
    class Refused(val reason: String) : Start()
  }

  /**
   * Checks the current task and returns it with the result, or `null` result when the check didn't finish in [timeout].
   * A cancelled check, or one that failed with an exception, reports no result either, so it ends with the timeout.
   *
   * @throws CheckRefusedException when the check could not start
   */
  suspend fun check(timeout: Duration = CHECK_TIMEOUT): Pair<Task, CheckResult?> {
    val start = withContext(Dispatchers.EDT) {
      var outcome: Start? = null
      WriteIntentReadAction.run { outcome = start() }
      checkNotNull(outcome)
    }
    val check = when (start) {
      is Start.Refused -> throw CheckRefusedException(start.reason)
      is Start.Started -> start.check
    }
    try {
      return check.task to withTimeoutOrNull(timeout) { check.result.await() }
    }
    finally {
      pending.compareAndSet(check, null)
    }
  }

  @RequiresEdt
  fun start(): Start {
    val task = TaskToolWindowView.getInstance(project).currentTask
               ?: return Start.Refused("No task is open in the Task tool window of the IDE")
    if (DumbService.isDumb(project)) {
      return Start.Refused("The IDE is indexing the project. Check again when indexing has finished")
    }
    val action = ActionManager.getInstance().getAction(CHECK_ACTION_ID) ?: error("No action `$CHECK_ACTION_ID`")

    val check = PendingCheck(task)
    pending.set(check)
    val event = AnActionEvent.createEvent(action, SimpleDataContext.getProjectContext(project), null, PLACE, ActionUiKind.NONE, null)
    ActionUtil.performAction(action, event)

    // The action calls `beforeCheck` before it returns when it starts a check
    if (!check.started) {
      pending.compareAndSet(check, null)
      return Start.Refused("The check did not start. Another check of this project may be running")
    }
    return Start.Started(check)
  }

  private fun onStarted(task: Task) {
    val check = pending.get() ?: return
    if (check.task === task) check.started = true
  }

  private fun onFinished(task: Task, result: CheckResult) {
    val check = pending.get() ?: return
    if (check.task !== task || !check.started) return
    pending.compareAndSet(check, null)
    check.result.complete(result)
  }

  class Listener : CheckListener {
    override fun beforeCheck(project: Project, task: Task) = getInstance(project).onStarted(task)

    override fun afterCheck(project: Project, task: Task, result: CheckResult) = getInstance(project).onFinished(task, result)
  }

  class CheckRefusedException(message: String) : Exception(message)

  companion object {
    private const val CHECK_ACTION_ID = "HyperskillEducational.Check"
    private const val PLACE = "HyperskillMcpServer"

    /** A check of a Gradle project can take minutes when the build is cold */
    val CHECK_TIMEOUT: Duration = 10.minutes

    fun getInstance(project: Project): TaskCheckRunner = project.service()
  }
}
