package org.hyperskill.academy.learning.stepik.hyperskill.checker

import com.intellij.ide.projectView.ProjectView
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationType.ERROR
import com.intellij.openapi.application.runInEdt
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil
import com.intellij.util.text.nullize
import org.hyperskill.academy.learning.*
import org.hyperskill.academy.learning.courseFormat.CheckFeedback
import org.hyperskill.academy.learning.courseFormat.CheckResult
import org.hyperskill.academy.learning.courseFormat.CheckStatus
import org.hyperskill.academy.learning.courseFormat.attempts.Attempt
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillTaskType
import org.hyperskill.academy.learning.courseFormat.tasks.CodeTask
import org.hyperskill.academy.learning.courseFormat.tasks.QuizTask
import org.hyperskill.academy.learning.courseFormat.tasks.RemoteEduTask
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.courseFormat.tasks.UnsupportedTask
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.hyperskill.academy.learning.messages.EduFormatBundle
import org.hyperskill.academy.learning.notification.EduNotificationManager
import org.hyperskill.academy.learning.projectView.ProgressUtil.updateCourseProgress
import org.hyperskill.academy.learning.stepik.api.StepikBasedConnector.Companion.getStepikBasedConnector
import org.hyperskill.academy.learning.stepik.api.StepikBasedSubmission
import org.hyperskill.academy.learning.stepik.hyperskill.HYPERSKILL_DEFAULT_HOST
import org.hyperskill.academy.learning.stepik.hyperskill.HYPERSKILL_URL
import org.hyperskill.academy.learning.stepik.hyperskill.HyperskillLoginListener
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillConnector
import org.hyperskill.academy.learning.stepik.hyperskill.markStageAsCompleted
import org.hyperskill.academy.learning.stepik.hyperskill.quiz.QuizFormService
import org.hyperskill.academy.learning.stepik.hyperskill.quiz.isDataset
import org.hyperskill.academy.learning.stepik.hyperskill.quiz.readHtmlSources
import org.hyperskill.academy.learning.stepik.hyperskill.quiz.readSqlReply
import org.hyperskill.academy.learning.stepik.hyperskill.quiz.toHtmlReply
import org.hyperskill.academy.learning.stepik.hyperskill.submissions.HyperskillSubmissionFactory
import org.hyperskill.academy.learning.submissions.SolutionFile
import org.hyperskill.academy.learning.submissions.SubmissionsManager
import org.hyperskill.academy.learning.submissions.getSolutionFiles
import org.hyperskill.academy.learning.taskToolWindow.ui.TaskToolWindowView
import org.hyperskill.academy.learning.yaml.YamlFormatSynchronizer
import java.net.URI
import java.net.URISyntaxException
import java.util.Date
import java.util.concurrent.TimeUnit

object HyperskillCheckConnector {
  const val EVALUATION_STATUS = "evaluation"
  private const val REJECTED_STATUS = "rejected"

  private val LOG = Logger.getInstance(HyperskillCheckConnector::class.java)
  private val CODE_TASK_CHECK_TIMEOUT = TimeUnit.MINUTES.toSeconds(2)

  private val loginListener: HyperskillLoginListener
    get() = HyperskillLoginListener

  fun isRemotelyChecked(task: Task): Boolean = when (task) {
    is CodeTask,
    is QuizTask,
    is RemoteEduTask,
    is UnsupportedTask -> true

    else -> false
  }

  private fun periodicallyCheckSubmissionResult(project: Project, submission: StepikBasedSubmission, task: Task): CheckResult {
    require(isRemotelyChecked(task)) { "Task is not checked remotely" }

    val submissionId = submission.id ?: error("Submission must have id")
    val connector = task.getStepikBasedConnector()

    var lastSubmission = submission
    var delay = 1L
    val timeout = if (isUnitTestMode) 5L else CODE_TASK_CHECK_TIMEOUT
    while (delay < timeout && lastSubmission.status == EVALUATION_STATUS) {
      TimeUnit.SECONDS.sleep(delay)
      delay *= 2
      lastSubmission = connector.getSubmission(submissionId).onError { return it.toCheckResult() }
    }

    if (lastSubmission.status != EVALUATION_STATUS) {
      // Not only for tasks with the Submissions tab: when the solutions are loaded again, e.g. a new step of the topic is
      // opened, a task gets the status of its newest known submission. Without this one, a quiz solved after the project
      // was opened got the status of an earlier wrong answer again.
      SubmissionsManager.getInstance(project).addToSubmissions(task.id, lastSubmission)
      return lastSubmission.toCheckResult()
    }

    return CheckResult(CheckStatus.Unchecked, EduCoreBundle.message("error.failed.to.get.check.result.from", connector.platformName))
  }

  fun postEduTaskSolution(task: Task, project: Project, result: CheckResult) {
    val attempt = HyperskillConnector.getInstance().postAttempt(task).onError { error ->
      solutionNotAccepted(project, task, error)
      return
    }
    val feedback = if (result.details == null) result.message.xmlUnescaped else "${result.message.xmlUnescaped}\n${result.details}"
    val submission = postEduSubmission(attempt, project, task, feedback).onError { error ->
      solutionNotAccepted(project, task, error)
      return
    }
    val rejectionMessage = submission.rejectionMessage(task)
    if (rejectionMessage != null) {
      solutionNotAccepted(project, task, rejectionMessage)
      return
    }
    SubmissionsManager.getInstance(project).addToSubmissionsWithStatus(task.id, task.status, submission)
    checkStageToBeCompleted(task)
  }

  private fun postEduSubmission(
    attempt: Attempt,
    project: Project,
    task: Task,
    feedback: String
  ): Result<StepikBasedSubmission, String> {
    val files = getSolutionFilesResult(project, task).onError { error ->
      LOG.error(error)
      return Err(EduCoreBundle.message("error.failed.to.collect.files", task.name))
    }
    val submission = HyperskillSubmissionFactory.createEduTaskSubmission(task, attempt, files, feedback)
    return HyperskillConnector.getInstance().postSubmission(submission)
  }

  /**
   * A submission for an edu task carries the score the IDE has determined itself, so the status sent back by the server
   * is only meaningful as an objection to it: the server either disagrees with a solved local check or explains why it
   * did not accept the solution at all, e.g. because the stage is locked behind a subscription.
   */
  private fun StepikBasedSubmission.rejectionMessage(task: Task): String? {
    val submissionStatus = status ?: return null
    if (submissionStatus == EVALUATION_STATUS || submissionStatus == CheckStatus.Solved.rawStatus) return null

    val explanation = hint.nullize() ?: feedback?.message.nullize()
    if (explanation != null) return explanation
    return if (task.status == CheckStatus.Solved) EduCoreBundle.message("error.solution.rejected", EduNames.JBA) else null
  }

  /**
   * The local check result is shown and saved before the solution is posted
   * (see `CheckAction.StudyCheckTask.onSuccess`), so a solution the server did not accept has to be rolled back here:
   * otherwise the task keeps the solved status it was given by the local tests only.
   */
  private fun solutionNotAccepted(project: Project, task: Task, error: String) {
    showErrorDetails(project, error)
    if (task.status != CheckStatus.Solved) return

    task.status = CheckStatus.Unchecked
    task.feedback = CheckFeedback(Date(), CheckResult(CheckStatus.Unchecked, error))
    YamlFormatSynchronizer.saveItem(task)
    runInEdt {
      if (project.isDisposed) return@runInEdt
      val taskToolWindow = TaskToolWindowView.getInstance(project)
      if (taskToolWindow.currentTask?.id == task.id) {
        taskToolWindow.updateCheckPanel(task)
      }
      updateCourseProgress(project)
      ProjectView.getInstance(project).refresh()
    }
  }

  private fun getSolutionFilesResult(project: Project, task: Task): Result<List<SolutionFile>, String> {
    val files = try {
      getSolutionFiles(project, task)
    }
    catch (e: IllegalStateException) {
      return Err("Unable to create submission for the task ${task.name}: ${e.message}")
    }
    return Ok(files)
  }

  private fun checkCodeTaskWithWebSockets(project: Project, task: CodeTask): Result<CheckResult, SubmissionError> {
    val connector = HyperskillConnector.getInstance()
    val webSocketConfiguration = connector.getWebSocketConfiguration().onError { error ->
      return Err(SubmissionError.NoSubmission(error))
    }

    val initialState = InitialState(project, task, webSocketConfiguration.token)
    // TODO: remove `cf_protocol_version=v2` after full transfer to the cf protocol version 2 (~Summer 2023).
    val finalState = connector.connectToWebSocketWithTimeout(
      CODE_TASK_CHECK_TIMEOUT,
      "wss://${getWebsocketHostName()}/ws/connection/websocket?cf_protocol_version=v2",
      initialState
    )

    return finalState.getResult()
  }

  private fun getWebsocketHostName(): String {
    return try {
      URI(HYPERSKILL_URL).host
    }
    catch (_: URISyntaxException) {
      return HYPERSKILL_DEFAULT_HOST
    }
  }

  fun checkCodeTask(project: Project, task: CodeTask): CheckResult {
    val checkIdResult = task.checkId()
    if (checkIdResult != null) {
      return checkIdResult
    }

    return checkCodeTaskWithWebSockets(project, task).onError { submissionError ->
      LOG.info(submissionError.error)
      val submission = when (submissionError) {
        is SubmissionError.NoSubmission -> HyperskillSubmitConnector.submitCodeTask(project, task).onError { error ->
          return failedToSubmit(project, task, error)
        }

        is SubmissionError.WithSubmission -> submissionError.submission
      }

      return periodicallyCheckSubmissionResult(project, submission, task)
    }
  }

  fun checkRemoteEduTask(project: Project, task: RemoteEduTask): CheckResult {
    val checkIdResult = task.checkId()
    if (checkIdResult != null) {
      return checkIdResult
    }

    val files = getSolutionFilesResult(project, task).onError {
      LOG.error(it)
      return CheckResult.failedToCheck
    }

    val submission = HyperskillSubmitConnector.submitRemoteEduTask(task, files).onError { error ->
      return failedToSubmit(project, task, error)
    }

    val result = periodicallyCheckSubmissionResult(project, submission, task)
    checkStageToBeCompleted(task)
    return result
  }

  private fun checkStageToBeCompleted(task: Task) {
    val course = task.course as HyperskillCourse
    if (course.isTaskInProject(task) && task.status == CheckStatus.Solved) {
      markStageAsCompleted(task)
    }
  }

  /**
   * An attempt appears when the quiz form has been loaded. Without it (there is no JCEF, or the attempt could not be
   * requested) the learner can only solve the quiz on the website, so all the check can do is find out how that went.
   *
   * A `sql` step is answered with its query file, so it is checked without the form too. An `html` step is answered
   * with its files as well, but the score comes from the checklist, which only the form can run.
   */
  fun checkQuizTask(project: Project, task: QuizTask): CheckResult {
    val noAnswer = CheckResult(CheckStatus.Unchecked, EduCoreBundle.message("hyperskill.quiz.no.answer"))
    val reply = when (task.blockName) {
      HyperskillTaskType.SQL.type -> readSqlReply(project, task) ?: return noAnswer
      HyperskillTaskType.HTML.type -> {
        val sources = readHtmlSources(project, task) ?: return noAnswer
        val score = QuizFormService.getInstance(project).form?.score(task, sources) ?: return checkBySubmissions(project, task)
        toHtmlReply(sources, score)
      }

      else -> {
        if (task.attempt == null) {
          return if (task.isDataset) CheckResult(CheckStatus.Unchecked, EduCoreBundle.message("hyperskill.dataset.download.first"))
          else checkBySubmissions(project, task)
        }
        task.reply ?: return noAnswer
      }
    }

    val attempt = task.attempt ?: HyperskillConnector.getInstance().postAttempt(task).onError { error ->
      return failedToSubmit(project, task, error)
    }
    val submission = HyperskillSubmitConnector.submitQuizTask(attempt, reply).onError { error ->
      return failedToSubmit(project, task, error)
    }
    return periodicallyCheckSubmissionResult(project, submission, task)
  }

  fun checkUnsupportedTask(project: Project, task: UnsupportedTask): CheckResult = checkBySubmissions(project, task)

  private fun checkBySubmissions(project: Project, task: Task): CheckResult {
    val checkIdResult = task.checkId()
    if (checkIdResult != null) {
      return checkIdResult
    }

    val connector = task.getStepikBasedConnector()
    val submissions = connector.getSubmissions(task.id)

    if (submissions.isEmpty()) {
      return CheckResult(CheckStatus.Unchecked, EduCoreBundle.message("hyperskill.unsupported.check.task.no.submissions"))
    }
    // Keeps the status when the solutions are loaded again, see `periodicallyCheckSubmissionResult`. An empty list may be a
    // failed request, so it doesn't replace the known submissions.
    SubmissionsManager.getInstance(project).setSubmissions(task.id, submissions)

    if (submissions.any { it.toCheckResult().isSolved }) {
      return CheckResult.SOLVED
    }

    return submissions.first().toCheckResult()
  }

  private fun showErrorDetails(project: Project, error: String) {
    if (error == EduFormatBundle.message("error.access.denied") || error == EduCoreBundle.message("error.failed.to.refresh.tokens")) {
      EduNotificationManager
        .create(ERROR, EduCoreBundle.message("error.failed.to.post.solution"), EduCoreBundle.message("error.access.denied.with.link"))
        .apply {
          addAction(NotificationAction.createSimpleExpiring(EduCoreBundle.message("notification.hyperskill.no.next.activity.login.action")) {
            this@apply.expire()
            loginListener.doLogin()
          })
        }
        .notify(project)
      return
    }

    LOG.warn(error)
    EduNotificationManager.create(
      ERROR,
      EduCoreBundle.message("error.failed.to.post.solution"),
      EduCoreBundle.message("error.failed.to.post.solution.reason", error, EduNames.FAILED_TO_POST_TO_JBA_URL)
    ).addAction(NotificationAction.createSimpleExpiring("Open in Browser") {
      EduBrowser.getInstance().browse(EduNames.FAILED_TO_POST_TO_JBA_URL)
    })
      .notify(project)
  }

  fun failedToSubmit(project: Project, task: Task, error: String): CheckResult {
    LOG.error(error)

    val platformName = task.getStepikBasedConnector().platformName
    val message = EduCoreBundle.message("stepik.base.failed.to.submit.task", task.itemType, platformName)

    showErrorDetails(project, error)

    return CheckResult(CheckStatus.Unchecked, message)
  }

  fun StepikBasedSubmission.toCheckResult(): CheckResult {
    val status = status ?: return CheckResult.failedToCheck
    if (status == REJECTED_STATUS) {
      // The server has not checked the answer at all, e.g. the limit of submissions is reached, so it is not a wrong one
      val explanation = hint.nullize() ?: feedback?.message.nullize()
      return CheckResult(CheckStatus.Unchecked, explanation ?: EduCoreBundle.message("error.solution.rejected", EduNames.JBA))
    }
    val isSolved = status != "wrong"
    var message = hint.nullize() ?: "${StringUtil.capitalize(status)} solution"
    if (isSolved) {
      message = "<html>$message</html>"
    }
    return CheckResult(if (isSolved) CheckStatus.Solved else CheckStatus.Failed, message)
  }

  private fun String.toCheckResult(): CheckResult {
    return if (this == EduFormatBundle.message("error.access.denied")) {
      CheckResult(
        CheckStatus.Unchecked,
        EduCoreBundle.message("error.access.denied.with.link"),
        hyperlinkAction = { loginListener.doLogin() }
      )
    }
    else CheckResult(CheckStatus.Unchecked, this)
  }

  private fun Task.checkId(): CheckResult? {
    if (id == 0) {
      val link = feedbackLink ?: return CheckResult.failedToCheck
      return CheckResult(CheckStatus.Unchecked, EduCoreBundle.message("check.result.corrupted.task", link))
    }
    return null
  }
}
