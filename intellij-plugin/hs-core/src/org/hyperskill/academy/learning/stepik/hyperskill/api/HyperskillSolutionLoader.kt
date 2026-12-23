package org.hyperskill.academy.learning.stepik.hyperskill.api

import com.intellij.openapi.application.ex.ApplicationUtil
import com.intellij.openapi.application.runInEdt
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.project.Project
import org.hyperskill.academy.learning.SolutionLoaderBase
import org.hyperskill.academy.learning.courseFormat.CheckStatus
import org.hyperskill.academy.learning.courseFormat.CheckStatus.Companion.toCheckStatus
import org.hyperskill.academy.learning.courseFormat.Course
import org.hyperskill.academy.learning.courseFormat.EduFormatNames.CORRECT
import org.hyperskill.academy.learning.courseFormat.ext.configurator
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.courseFormat.tasks.CodeTask
import org.hyperskill.academy.learning.courseFormat.tasks.EduTask
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.courseFormat.tasks.QuizTask
import org.hyperskill.academy.learning.courseFormat.tasks.UnsupportedTask
import org.hyperskill.academy.learning.framework.FrameworkLessonManager
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.hyperskill.academy.learning.stepik.api.CodeTaskReply
import org.hyperskill.academy.learning.stepik.api.StepikBasedSubmission
import org.hyperskill.academy.learning.stepik.hyperskill.HyperskillConfigurator
import org.hyperskill.academy.learning.stepik.hyperskill.findStagesOnWayToSelected
import org.hyperskill.academy.learning.stepik.hyperskill.markStageAsCompleted
import org.hyperskill.academy.learning.stepik.hyperskill.openSelectedStage
import org.hyperskill.academy.learning.submissions.Submission
import java.util.concurrent.TimeUnit

@Service(Service.Level.PROJECT)
class HyperskillSolutionLoader(project: Project) : SolutionLoaderBase(project) {

  override fun loadSolution(task: Task, submissions: List<Submission>): TaskSolutions {
    // submission.taskId can differ from task.id because some hyperskill submissions were stored on stepik and got stepik step ID instead
    // of hyperskill task ID, see EDU-5186
    val lastSubmission: Submission = submissions.firstOrNull { it.taskId == task.id }
                                     ?: return TaskSolutions.EMPTY
    if (lastSubmission !is StepikBasedSubmission)
      error(
        "Hyperskill submission ${lastSubmission.id} for task ${task.name} is not instance of ${StepikBasedSubmission::class.simpleName} class"
      )

    val allFiles: Map<String, Solution> = when (task) {
      is EduTask -> lastSubmission.eduTaskFiles
      is CodeTask -> lastSubmission.codeTaskFiles(task)
      // Only the status is synchronized: the quiz form takes the answer from the last submission when it is opened
      is QuizTask, is UnsupportedTask -> emptyMap()
      else -> {
        LOG.warn("Solutions for task ${task.name} of type ${task::class.simpleName} not loaded")
        emptyMap()
      }
    }

    LOG.info(
      "loadSolution: task='${task.name}' (id=${task.id}), submissionId=${lastSubmission.id}, status=${lastSubmission.status}, " +
             "allFiles=${allFiles.size} [${allFiles.entries.joinToString { "${it.key}:${it.value.text.length}chars,visible=${it.value.isVisible}" }}]"
    )

    val files = allFiles.filter { (_, solution) -> solution.isVisible }
    if (files.size != allFiles.size) {
      LOG.warn("loadSolution: task='${task.name}' - filtered out ${allFiles.size - files.size} invisible files!")
    }

    return TaskSolutions(lastSubmission.time, lastSubmission.status?.toCheckStatus() ?: CheckStatus.Unchecked, files, submissionId = lastSubmission.id?.toLong())
  }

  private val StepikBasedSubmission.eduTaskFiles: Map<String, Solution>
    get() = solutionFiles?.associate { it.name to Solution(it.text, it.isVisible) } ?: emptyMap()

  private fun StepikBasedSubmission.codeTaskFiles(task: CodeTask): Map<String, Solution> {
    val codeFromServer = (reply as? CodeTaskReply)?.code ?: return emptyMap()
    val configurator = task.course.configurator as? HyperskillConfigurator ?: return emptyMap()
    val taskFile = configurator.getCodeTaskFile(project, task) ?: return emptyMap()
    return mapOf(taskFile.name to Solution(codeFromServer, true))
  }

  override fun updateTasks(
    course: Course,
    tasks: List<Task>,
    submissions: List<Submission>,
    progressIndicator: ProgressIndicator?,
    force: Boolean
  ) {
    super.updateTasks(course, tasks, submissions, progressIndicator, force)
    progressIndicator?.text = EduCoreBundle.message("update.setting.stage")
    if (course is HyperskillCourse && !canOpenSelectedStage(course, progressIndicator)) return
    runInEdt {
      openSelectedStage(course, project)
    }
  }

  /**
   * Going to a stage that the learner hasn't visited needs the author's files from the server. This waits for them here, in the
   * background: [openSelectedStage] would show a modal dialog, and in a project that has just been opened it also holds the import
   * and indexing.
   *
   * @return false if the learner should stay on the current stage. If they haven't asked for the selected one, a slow server
   * must neither stop them nor move them in the middle of their work: Next leads there when they want it
   */
  private fun canOpenSelectedStage(course: HyperskillCourse, progressIndicator: ProgressIndicator?): Boolean {
    val lesson = course.getProjectLesson() ?: return true
    val frameworkLessonManager = FrameworkLessonManager.getInstance(project)
    val stages = findStagesOnWayToSelected(course)
    if (frameworkLessonManager.areOriginalTestFilesAvailable(stages)) return true

    val isStageRequested = course.selectedStage != null
    val loading = frameworkLessonManager.preloadOriginalTestFiles(lesson)
    if (!isStageRequested) loading.completeOnTimeout(null, NEXT_STAGE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    if (progressIndicator != null) ApplicationUtil.runWithCheckCanceled(loading, progressIndicator) else loading.join()
    if (isStageRequested || frameworkLessonManager.areOriginalTestFilesAvailable(stages)) return true

    LOG.info("Staying on the current stage: the author's files of the next one aren't loaded")
    return false
  }

  override fun updateTask(project: Project, task: Task, submissions: List<Submission>, force: Boolean): Boolean {
    val course = task.course as HyperskillCourse
    if (task.lesson == course.getProjectLesson() && submissions.any { it.taskId == task.id && it.status == CORRECT }) {
      markStageAsCompleted(task)
    }
    return super.updateTask(project, task, submissions, force)
  }

  companion object {
    fun getInstance(project: Project): HyperskillSolutionLoader = project.service()

    private val LOG = Logger.getInstance(HyperskillSolutionLoader::class.java)

    private const val NEXT_STAGE_TIMEOUT_SECONDS = 10L
  }
}

