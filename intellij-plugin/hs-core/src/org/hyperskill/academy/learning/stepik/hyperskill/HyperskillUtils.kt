package org.hyperskill.academy.learning.stepik.hyperskill

import com.intellij.ide.projectView.ProjectView
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationType.ERROR
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.runInEdt
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.ui.HyperlinkAdapter
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import org.hyperskill.academy.learning.*
import org.hyperskill.academy.learning.authUtils.AuthorizationPlace
import org.hyperskill.academy.learning.configuration.EduConfiguratorManager
import org.hyperskill.academy.learning.courseFormat.*
import org.hyperskill.academy.learning.courseFormat.EduFormatNames.DEFAULT_ENVIRONMENT
import org.hyperskill.academy.learning.courseFormat.EduFormatNames.HYPERSKILL
import org.hyperskill.academy.learning.courseFormat.EduFormatNames.HYPERSKILL_PROJECTS_URL
import org.hyperskill.academy.learning.courseFormat.EduFormatNames.HYPERSKILL_TOPICS
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillProject
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillTopic
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.courseFormat.tasks.TheoryTask
import org.hyperskill.academy.learning.courseGeneration.ProjectOpener
import org.hyperskill.academy.learning.framework.FrameworkLessonManager
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.hyperskill.academy.learning.navigation.NavigationUtils
import org.hyperskill.academy.learning.notification.EduNotificationManager
import org.hyperskill.academy.learning.projectView.ProgressUtil
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillAccount
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillConnector
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillLearningActivity
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillStepSource
import org.hyperskill.academy.learning.stepik.hyperskill.api.WithPaginationMetaData
import org.hyperskill.academy.learning.stepik.hyperskill.courseGeneration.HyperskillOpenInIdeRequestHandler
import org.hyperskill.academy.learning.stepik.hyperskill.courseGeneration.HyperskillOpenProjectStageRequest
import org.hyperskill.academy.learning.stepik.hyperskill.courseGeneration.HyperskillOpenRequest
import org.hyperskill.academy.learning.stepik.hyperskill.courseGeneration.HyperskillOpenStepRequest
import org.hyperskill.academy.learning.stepik.hyperskill.settings.HyperskillSettings
import org.hyperskill.academy.learning.yaml.YamlFormatSynchronizer
import javax.swing.event.HyperlinkEvent

private val LOG: Logger = Logger.getInstance("HyperskillUtils")

fun openSelectedStage(course: Course, project: Project) {
  if (course !is HyperskillCourse) {
    return
  }
  val stageId = findSelectedStage(course)
  // We may want to select something other in the same project
  if (course.selectedStage != null) course.selectedStage = null else course.selectedProblem = null
  if (stageId != null) {
    val index = course.stages.indexOfFirst { stage -> stage.id == stageId }
    if (course.lessons.isNotEmpty()) {
      val lesson = course.lessons[0]
      val taskList = lesson.taskList
      if (taskList.size > index) {
        var showDialogIfConflict = true
        val fromTask = if (lesson is FrameworkLesson) {
          val taskOnDisk = lesson.currentTask()
          val syncedFromHead = FrameworkLessonManager.getInstance(project).syncCurrentTaskIndexFromStorage(lesson)
          showDialogIfConflict = syncedFromHead
          if (syncedFromHead) {
            lesson.currentTask()
          }
          else {
            taskOnDisk?.also { lesson.currentTaskIndex = it.index - 1 }
          }
        }
        else {
          taskList[0]
        }
        // Show Keep/Replace dialog if there's a merge conflict when opening project.
        // This lets user decide whether to propagate their changes or keep target's content.
        NavigationUtils.navigateToTask(project, taskList[index], fromTask, showDialogIfConflict = showDialogIfConflict)
      }
    }
  }
}

/** The stages [openSelectedStage] goes through: from the current one to the selected one. Empty if it's the same stage */
fun findStagesOnWayToSelected(course: HyperskillCourse): List<Task> {
  val lesson = course.getProjectLesson() ?: return emptyList()
  val stageId = findSelectedStage(course) ?: return emptyList()
  val selectedTask = lesson.taskList.getOrNull(course.stages.indexOfFirst { it.id == stageId }) ?: return emptyList()
  val currentTask = lesson.currentTask() ?: return emptyList()
  if (currentTask == selectedTask) return emptyList()
  val indices = minOf(currentTask.index, selectedTask.index)..maxOf(currentTask.index, selectedTask.index)
  return lesson.taskList.filter { it.index in indices }
}

private fun findSelectedStage(course: HyperskillCourse): Int? {
  course.selectedStage?.let { return it }
  // do not switch selected stage if a user opened only a single problem
  if (course.selectedProblem != null) return null
  val projectLesson = course.getProjectLesson() ?: return null
  val firstUnsolvedTask = projectLesson.taskList.indexOfFirst { task -> task.status != CheckStatus.Solved }
  if (firstUnsolvedTask == -1 && projectLesson.taskList.isEmpty()) return null
  return course.stages[if (firstUnsolvedTask != -1) firstUnsolvedTask else projectLesson.taskList.size - 1].id
}

fun markStageAsCompleted(task: Task) {
  val course = task.course as HyperskillCourse
  val stage = course.stages.getOrNull(task.index - 1) ?: error("No stage for stage ${task.name} in course ${course.name}")
  if (stage.isCompleted) return
  stage.isCompleted = true
  YamlFormatSynchronizer.saveRemoteInfo(course)
}

fun hyperskillTaskLink(task: Task): String {
  val course = task.course as? HyperskillCourse ?: error("Course is not a Hyperskill course")
  return if (course.isTaskInProject(task)) stageLink(task) else stepLink(task.id)
}

fun stageLink(task: Task): String {
  val course = task.course as? HyperskillCourse ?: error("Course is not a Hyperskill course")
  val projectId = course.hyperskillProject?.id ?: error("Course doesn't have Hyperskill project")
  val stageId = course.stages[task.index - 1].id
  return stageLink(projectId, stageId)
}

fun stageLink(projectId: Int, stageId: Int) = "$HYPERSKILL_PROJECTS_URL/$projectId/stages/$stageId/implement"

fun stepLink(stepId: Int) = "${HYPERSKILL_URL}/learn/step/$stepId"

/**
 * If lesson is not complete when next step appear
 */
fun topicCompletedLink(topicId: Int) = "${HYPERSKILL_URL}/learn/topic/${topicId}"

fun isHyperskillSupportAvailable(): Boolean = EduConfiguratorManager.allExtensions().any { it.courseType == HYPERSKILL }

fun getSelectedProjectIdUnderProgress(): Int? {
  return computeUnderProgress(null, EduCoreBundle.message("hyperskill.synchronizing.account"), false) {
    val currentUser = HyperskillConnector.getInstance().getCurrentUserInfo() ?: return@computeUnderProgress null
    currentUser.hyperskillProjectId
  }
}

object HyperskillLoginListener : HyperlinkAdapter() {
  override fun hyperlinkActivated(e: HyperlinkEvent) {
    doLogin()
  }

  fun doLogin(place: AuthorizationPlace = AuthorizationPlace.CHECK) {
    HyperskillConnector.getInstance().doAuthorize(Runnable {
      val fullName = HyperskillSettings.INSTANCE.account?.userInfo?.getFullName() ?: return@Runnable
      EduNotificationManager.showInfoNotification(
        title = EduCoreBundle.message("login.successful"),
        content = EduCoreBundle.message("logged.in.as", fullName)
      )
    }, authorizationPlace = place)
  }
}

val HyperskillProject.eduEnvironment: String?
  get() {
    val hyperskillEnvironment = environment
    if (hyperskillEnvironment.isNullOrEmpty()) {
      return DEFAULT_ENVIRONMENT
    }
    return HYPERSKILL_ENVIRONMENTS[hyperskillEnvironment]
  }

val HyperskillAccount.profileUrl: String get() = "$HYPERSKILL_PROFILE_PATH${userInfo?.id ?: ""}"

fun Task.getRelatedTheoryTask(): TheoryTask? {
  if (course !is HyperskillCourse) return null
  if (this is TheoryTask) {
    LOG.warn("Function is called for Theory task itself")
    return null
  }
  return lesson.taskList.find { it is TheoryTask } as? TheoryTask
}

fun notifyJBAUnauthorized(project: Project, specificMessage: String) {
  EduNotificationManager
    .create(ERROR, specificMessage, EduCoreBundle.message("notification.hyperskill.no.next.activity.login.content"))
    .addAction(NotificationAction.createSimpleExpiring(EduCoreBundle.message("notification.hyperskill.no.next.activity.login.action")) {
      HyperskillLoginListener.doLogin(AuthorizationPlace.NOTIFICATION)
    })
    .notify(project)
}

fun openNextActivity(project: Project, task: Task) {
  if (HyperskillSettings.INSTANCE.account == null) {
    notifyJBAUnauthorized(project, EduCoreBundle.message("notification.hyperskill.no.next.activity.title"))
    return
  }

  val nextActivityInfo = computeUnderProgress(project, EduCoreBundle.message("hyperskill.next.activity"), true) {
    completeTheoryStep(project, task)
    getNextStep(task.id)
  }

  openStep(project, task, nextActivityInfo)
}

/**
 * Like on the website, a theory step becomes completed when the learner moves on from it.
 * Until then the server keeps it as the next step of the topic, and the topic can't be completed.
 */
fun completeTheoryStepInBackground(project: Project, task: Task) {
  if (isUnitTestMode) {
    completeTheoryStep(project, task)
  }
  else {
    ApplicationManager.getApplication().executeOnPooledThread { completeTheoryStep(project, task) }
  }
}

private fun completeTheoryStep(project: Project, task: Task) {
  if (task !is TheoryTask || task.status == CheckStatus.Solved) return
  val course = task.course as? HyperskillCourse ?: return
  if (course.isTaskInProject(task) || HyperskillSettings.INSTANCE.account == null) return

  HyperskillConnector.getInstance().completeTheoryStep(task.id).onError { error ->
    LOG.warn("Failed to complete the theory step ${task.id}: $error")
    return
  }

  task.status = CheckStatus.Solved
  YamlFormatSynchronizer.saveItem(task)
  runInEdt {
    if (project.isDisposed) return@runInEdt
    ProgressUtil.updateCourseProgress(project)
    ProjectView.getInstance(project).refresh()
  }
}

fun openTopic(project: Project, topic: HyperskillTopic) {
  if (HyperskillSettings.INSTANCE.account == null) {
    notifyJBAUnauthorized(project, EduCoreBundle.message("notification.hyperskill.no.next.activity.title"))
    return
  }

  val nextActivityInfo = computeUnderProgress(project, EduCoreBundle.message("hyperskill.topics.fetch"), true) {
    getNextStepInTopic(topic.id, null)
  }

  openStep(project, null, nextActivityInfo)
}

private fun openStep(project: Project, task: Task?, nextActivityInfo: NextActivityInfo) {
  when (nextActivityInfo) {
    is NextActivityInfo.TopicCompleted -> {
      val nextTask = task?.lesson?.let { NavigationUtils.nextLesson(it)?.taskList?.firstOrNull() }
      if (nextTask != null) {
        NavigationUtils.navigateToTask(project, nextTask)
      }
      else {
        EduBrowser.getInstance().browse(topicCompletedLink(nextActivityInfo.topicId))
      }
    }

    NextActivityInfo.NoTopic, NextActivityInfo.NoActivity -> showNoNextActivityNotification(task, project)
    is NextActivityInfo.NotCalculated -> {
      showNoNextActivityNotification(task, project)
      LOG.warn(
        "Next step for taskId=${task?.id}, topicId=${nextActivityInfo.topicId} isn't calculated yet: current step with not " +
        "completed state is returned"
      )
    }

    is NextActivityInfo.Next -> {
      val nextStep = nextActivityInfo.stepSource
      val topicId = nextActivityInfo.topicId
      if (!HyperskillCourse.isStepSupported(nextStep.block?.name)) {
        EduBrowser.getInstance().browse(stepLink(nextStep.id))
        LOG.warn("Step is not supported: next stepId ${nextStep.id}, current task: ${task?.id} topic: $topicId ")
      }

      val course = project.course ?: return
      val language = HyperskillLanguages.getRequestLanguage(course.languageId) ?: return
      openNextActivityRequest(HyperskillOpenStepRequest(nextStep.id, language))
    }

    is NextActivityInfo.ProjectStage -> {
      openNextActivityRequest(HyperskillOpenProjectStageRequest(nextActivityInfo.projectId, nextActivityInfo.stageId))
    }
  }
}

/**
 * Problems open in the `<Language> Problems` IDE project, and a stage opens in the IDE project of the Hyperskill project:
 * [HyperskillOpenInIdeRequestHandler] finds the right one by the type of the request.
 */
private fun openNextActivityRequest(request: HyperskillOpenRequest) {
  ProjectOpener.getInstance().open(HyperskillOpenInIdeRequestHandler, request).onError {
    logger<ProjectOpener>().warn("Opening the next activity resulted in an error: ${it.message}. The error was ignored and not displayed for the user.")
  }
}

private fun getTopic(taskId: Int): Int? {
  val stepSource = HyperskillConnector.getInstance().getStepSource(taskId).onError {
    LOG.warn(it)
    null
  }

  return stepSource?.topic
}

/**
 * What [openNextActivity] would open after [task], without opening it and without completing a theory step.
 * Asks Hyperskill, so call it on a background thread
 */
@RequiresBackgroundThread
fun findNextActivity(task: Task): NextActivityInfo = getNextStep(task.id)

private fun getNextStep(taskId: Int): NextActivityInfo {
  val topicId = getTopic(taskId)
  if (topicId == null) {
    LOG.warn("Topic id is null for a step $taskId")
    return NextActivityInfo.NoTopic
  }

  val nextStepInTopic = getNextStepInTopic(topicId, taskId)
  if (nextStepInTopic is NextActivityInfo.TopicCompleted) {
    return getNextStudyPlanActivity(topicId) ?: nextStepInTopic
  }
  return nextStepInTopic
}

/**
 * What the website offers to continue with after a completed topic.
 *
 * @return `null` if the IDE can't open it, e.g. when it is time to select a project or to leave a feedback.
 * The page of the completed topic offers it then.
 */
private fun getNextStudyPlanActivity(completedTopicId: Int): NextActivityInfo? {
  val connector = HyperskillConnector.getInstance()
  val activity = connector.getNextLearningActivity().onError { error ->
    LOG.warn("Failed to get the next activity of the study plan: $error")
    return null
  } ?: return null
  val targetId = activity.targetId ?: return null

  return when (activity.type) {
    HyperskillLearningActivity.LEARN_TOPIC -> {
      // The study plan is updated asynchronously, so it can still point to the topic that has just been completed
      if (activity.topicId == completedTopicId) return null
      val step = connector.getStepSource(targetId).onError { error ->
        LOG.warn("Failed to get the step $targetId of the next topic: $error")
        return null
      }
      NextActivityInfo.Next(step, activity.topicId ?: completedTopicId)
    }

    HyperskillLearningActivity.IMPLEMENT_STAGE -> {
      val projectId = connector.getCurrentUserInfo()?.hyperskillProjectId ?: return null
      NextActivityInfo.ProjectStage(projectId, targetId)
    }

    else -> null
  }
}

private fun getNextStepInTopic(topicId: Int, taskId: Int?): NextActivityInfo {
  val steps = HyperskillConnector.getInstance().getStepsForTopic(topicId).onError { error ->
    LOG.warn(error)
    null
  }

  if (steps.isNullOrEmpty()) {
    return NextActivityInfo.NoActivity
  }

  // it can happen as the next task is calculated asynchronously,
  // But as it never happens during testing, I'll log it to see if we need to process this case
  val currentStep = steps.find { it.id == taskId }
  if (currentStep?.isCompleted == false) {
    return NextActivityInfo.NotCalculated(topicId)
  }

  val nextStep = steps.find { it.isNext }

  return if (nextStep == null) {
    NextActivityInfo.TopicCompleted(topicId)
  }
  else {
    NextActivityInfo.Next(nextStep, topicId)
  }
}

private fun showNoNextActivityNotification(task: Task?, project: Project) {
  EduNotificationManager.create(
    ERROR,
    EduCoreBundle.message("notification.hyperskill.no.next.activity.title"),
    task?.let { EduCoreBundle.message("notification.hyperskill.no.next.activity.content", stepLink(task.id)) } ?: "",
  ).addAction(NotificationAction.createSimpleExpiring("Open in Browser") {
    task?.let { EduBrowser.getInstance().browse(stepLink(it.id)) }
  })
    .notify(project)
}

fun <T : WithPaginationMetaData> withPageIteration(fetchData: (Int) -> Result<T, String>): Result<List<T>, String> {
  val acc = mutableListOf<T>()
  var page = 1

  do {
    val result = fetchData(page++).onError { return Err(it) }
    acc.add(result)
  }
  while (result.meta.hasNext)

  return Ok(acc.toList())
}

sealed class NextActivityInfo {
  class TopicCompleted(val topicId: Int) : NextActivityInfo()

  data object NoActivity : NextActivityInfo()

  data object NoTopic : NextActivityInfo()

  class Next(val stepSource: HyperskillStepSource, val topicId: Int) : NextActivityInfo()

  class ProjectStage(val projectId: Int, val stageId: Int) : NextActivityInfo()

  class NotCalculated(val topicId: Int) : NextActivityInfo()
}

fun getUnsupportedTaskDescriptionText(name: String, stepId: Int): String {
  val fixedTaskName = name.lowercase().replaceFirstChar { it.titlecaseChar() }
  return EduCoreBundle.message("hyperskill.unsupported.task.description.text", fixedTaskName, stepLink(stepId), HYPERSKILL)
}

fun HyperskillCourse.createTopicsSection(): Section {
  val section = Section()
  section.name = HYPERSKILL_TOPICS
  section.index = items.size + 1
  section.parent = this
  addSection(section)
  return section
}

fun Section.createTopicLesson(name: String): Lesson {
  val lesson = Lesson()
  lesson.name = name
  lesson.index = this.items.size + 1
  lesson.parent = this
  addLesson(lesson)
  return lesson
}
