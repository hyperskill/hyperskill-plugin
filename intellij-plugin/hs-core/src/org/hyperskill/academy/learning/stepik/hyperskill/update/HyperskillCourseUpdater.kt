package org.hyperskill.academy.learning.stepik.hyperskill.update

import com.intellij.openapi.application.invokeAndWaitIfNeeded
import com.intellij.openapi.application.runInEdt
import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.progress.runBlockingCancellable
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil
import org.hyperskill.academy.learning.*
import org.hyperskill.academy.learning.courseFormat.CheckStatus
import org.hyperskill.academy.learning.courseFormat.EduFile
import org.hyperskill.academy.learning.courseFormat.FrameworkLesson
import org.hyperskill.academy.learning.courseFormat.Lesson
import org.hyperskill.academy.learning.courseFormat.ext.getDescriptionFile
import org.hyperskill.academy.learning.courseFormat.ext.getDir
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillProject
import org.hyperskill.academy.learning.courseFormat.tasks.RemoteEduTask
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.courseFormat.tasks.UnsupportedTask
import org.hyperskill.academy.learning.courseGeneration.GeneratorUtils
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.hyperskill.academy.learning.notification.EduNotificationManager
import org.hyperskill.academy.learning.stepik.hyperskill.HyperskillLanguages
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillConnector
import org.hyperskill.academy.learning.stepik.hyperskill.courseGeneration.HyperskillCourseCreator
import org.hyperskill.academy.learning.stepik.hyperskill.eduEnvironment
import org.hyperskill.academy.learning.stepik.hyperskill.settings.HyperskillSettings
import org.hyperskill.academy.learning.stepik.showUpdateAvailableNotification
import org.hyperskill.academy.learning.submissions.isSignificantlyAfter
import org.hyperskill.academy.learning.update.UpdateUtils
import org.hyperskill.academy.learning.update.UpdateUtils.shouldFrameworkLessonBeUpdated
import org.hyperskill.academy.learning.update.UpdateUtils.updateTaskDescription
import org.hyperskill.academy.learning.yaml.YamlFormatSynchronizer
import org.jetbrains.annotations.VisibleForTesting
import java.io.IOException
import java.util.*

/**
 * Brings what has changed on the server to [course].
 *
 * The course has two independent parts: the project, which [HyperskillProjectUpdater] updates as a whole,
 * and the problems of the topics that the learner has opened, which are updated one by one.
 */
class HyperskillCourseUpdater(private val project: Project, val course: HyperskillCourse) {
  // TODO(rewrite using coroutines)
  private fun HyperskillProject.getCourseFromServer(): HyperskillCourse? {
    val connector = HyperskillConnector.getInstance()
    val hyperskillProject = when (val response = connector.getProject(id)) {
      is Err -> return null
      is Ok -> response.value
    }
    val (languageId, languageVersion) = HyperskillLanguages.getLanguageIdAndVersion(hyperskillProject.language) ?: return null
    val eduEnvironment = hyperskillProject.eduEnvironment ?: return null
    val stagesFromServer = connector.getStages(id) ?: return null
    val topics = connector.getTaskToTopics(course)
    val hyperskillCourse = HyperskillCourseCreator.createHyperskillCourse(hyperskillProject, languageId, languageVersion, eduEnvironment)
    return hyperskillCourse.apply {
      stages = stagesFromServer
      taskToTopics = topics
      val lessonFromServer = connector.getLesson(this) ?: return null
      addLesson(lessonFromServer)
      init(this, false)
    }
  }

  fun updateCourse(onFinish: (isUpdated: Boolean) -> Unit) {
    fun getProblemsUpdate(): List<ProblemUpdate> {
      // Check both legacy problem lesson format and new topics section for backward compatibility
      val legacyProblemLesson = course.getProblemsLesson()
      val newProblemLessons = course.getTopicsSection()?.lessons ?: emptyList()
      val problemLessons = listOfNotNull(legacyProblemLesson, *newProblemLessons.toTypedArray())
      return problemLessons.flatMap { lesson -> lesson.getProblemsUpdates() }
    }
    runInBackground(project, EduCoreBundle.message("update.check")) {
      val projectLesson = course.getProjectLesson()
      val courseFromServer = course.hyperskillProject?.getCourseFromServer()
      val hyperskillProject = course.hyperskillProject
      val projectShouldBeUpdated = hyperskillProject != null && hyperskillProject.shouldBeUpdated(courseFromServer?.hyperskillProject)
      val projectLessonShouldBeUpdated = courseFromServer != null && projectLesson?.shouldBeUpdated(project, courseFromServer) ?: false
      val problemsUpdates = getProblemsUpdate()

      var isUpdated = false
      if (projectShouldBeUpdated || projectLessonShouldBeUpdated || problemsUpdates.isNotEmpty()) {
        if (HyperskillSettings.INSTANCE.updateAutomatically) {
          doUpdate(courseFromServer, problemsUpdates)
          isUpdated = true
        }
        else {
          showUpdateAvailableNotification(project) {
            runInBackground(project, EduCoreBundle.message("update.process"), false) {
              doUpdate(courseFromServer, problemsUpdates)
            }
          }
        }
      }
      invokeAndWaitIfNeeded {
        if (project.isDisposed) return@invokeAndWaitIfNeeded
        course.updateDate = Date()
        YamlFormatSynchronizer.saveRemoteInfo(course)
        onFinish(isUpdated)
      }
    }
  }

  private fun HyperskillProject.shouldBeUpdated(hyperskillProject: HyperskillProject?): Boolean {
    return when {
      hyperskillProject != null && title != hyperskillProject.title -> true
      else -> false
    }
  }

  private fun Lesson.getProblemsUpdates(): List<ProblemUpdate> {
    val tasksFromServer = HyperskillConnector.getInstance().getProblems(this.course, this)
    val localTasks = taskList.associateBy { it.id }

    val result = mutableListOf<ProblemUpdate>()
    for (serverTask in tasksFromServer) {
      val localTask = localTasks[serverTask.id]
      if (localTask != null) {
        val localTaskIsExpired = serverTask.updateDate.isSignificantlyAfter(localTask.updateDate)
        val serverTaskIsDifferent = taskIsDifferent(localTask, serverTask)
        serverTask.parent = localTask.lesson
        if (localTaskIsExpired || serverTaskIsDifferent) {
          result.add(ProblemUpdate(localTask, serverTask))
        }
      }
    }
    return result
  }

  /**
   * Tasks can be different when tasks have different description.
   * It can happen because of bugs
   */
  private fun taskIsDifferent(first: Task, second: Task): Boolean {
    val result = first.savedDescription != StringUtil.convertLineSeparators(second.descriptionText) ||
                 first.feedbackLink != second.feedbackLink ||
                 // `name` of the local task is the name of its directory, which can't have all the symbols of the title
                 first.presentableName != second.presentableName
    if (result) return true

    return when {
      first is UnsupportedTask && second !is UnsupportedTask -> true

      first is RemoteEduTask && second is RemoteEduTask -> {
        first.checkProfile != second.checkProfile
      }

      else -> false
    }
  }

  /** When a project is opened, the descriptions aren't loaded together with its tasks: only their files have them */
  private val Task.savedDescription: String
    get() {
      val description = descriptionText.ifEmpty {
        // BACKCOMPAT: 253. Use `runReadActionBlocking`, which 2026.1 added and which deprecates `runReadAction` on 2026.3
        runReadAction { getDescriptionFile(project, guessFormat = true)?.getTextFromTaskTextFile() }.orEmpty()
      }
      return StringUtil.convertLineSeparators(description)
    }

  @VisibleForTesting
  fun doUpdate(remoteCourse: HyperskillCourse?, problemsUpdates: List<ProblemUpdate>) {
    if (remoteCourse != null) {
      runBlockingCancellable {
        HyperskillProjectUpdater(project, course).update(remoteCourse)
      }
    }
    updateProblems(problemsUpdates)

    UpdateUtils.navigateToTaskAfterUpdate(project)

    @Suppress("DialogTitleCapitalization")
    EduNotificationManager.showInfoNotification(
      project,
      EduCoreBundle.message("update.notification.title"),
      EduCoreBundle.message("update.notification.text", EduNames.JBA, EduNames.PROJECT)
    )
    runInEdt {
      if (project.isDisposed) return@runInEdt
      project.messageBus.syncPublisher(CourseUpdateListener.COURSE_UPDATE).courseUpdated(project, course)
    }
  }

  private fun updateProblems(problemsUpdates: List<ProblemUpdate>) {
    invokeAndWaitIfNeeded {
      if (project.isDisposed) return@invokeAndWaitIfNeeded

      for ((localTask, taskFromServer) in problemsUpdates) {
        val hasLocalTaskBecomeSupported = localTask is UnsupportedTask && taskFromServer !is UnsupportedTask
        if (hasLocalTaskBecomeSupported) {
          replaceTaskInCourse(localTask, taskFromServer)
        }
        if (localTask.status != CheckStatus.Solved || hasLocalTaskBecomeSupported) {
          // if name of remote task changes name of dir local task will not
          GeneratorUtils.createTaskContent(project, taskFromServer, localTask.getDir(project.courseDir)!!)
        }

        val task = if (hasLocalTaskBecomeSupported) taskFromServer else localTask
        updateTaskDescription(project, task, taskFromServer)
        if (task.presentableName != taskFromServer.presentableName) {
          task.customPresentableName = taskFromServer.presentableName
        }
        task.updateDate = taskFromServer.updateDate
        task.status = taskFromServer.status
        task.feedback = taskFromServer.feedback
        if (task is RemoteEduTask && taskFromServer is RemoteEduTask) {
          task.checkProfile = taskFromServer.checkProfile
        }
        YamlFormatSynchronizer.saveItemWithRemoteInfo(task)
      }
    }
  }

  private fun replaceTaskInCourse(localTask: UnsupportedTask, taskFromServer: Task) {
    val lesson = localTask.parent
    lesson.removeItem(localTask)
    lesson.addItem(localTask.index - 1, taskFromServer)
    taskFromServer.index = localTask.index
    // The files stay in the directory of the local task
    val title = taskFromServer.presentableName
    taskFromServer.name = localTask.name
    taskFromServer.customPresentableName = title.takeIf { it != localTask.name }
  }

  /** A problem of a topic and what the server has for it now */
  @VisibleForTesting
  data class ProblemUpdate(val localTask: Task, val taskFromServer: Task)

  companion object {
    private val LOG: Logger = Logger.getInstance(HyperskillCourseUpdater::class.java)

    @VisibleForTesting
    fun FrameworkLesson.shouldBeUpdated(project: Project, remoteCourse: HyperskillCourse): Boolean {
      val lessonFromServer = remoteCourse.getProjectLesson() ?: return false
      val tasksFromServer = lessonFromServer.taskList
      val localTasks = taskList
      return when {
        !shouldFrameworkLessonBeUpdated(lessonFromServer) -> false
        localTasks.zip(tasksFromServer).any { (task, remoteTask) -> remoteTask.updateDate.isSignificantlyAfter(task.updateDate) } -> true
        needUpdateCourseAdditionalFiles(project, remoteCourse.additionalFiles) -> true
        else -> false
      }
    }

    private fun needUpdateCourseAdditionalFiles(project: Project, remoteFiles: List<EduFile>): Boolean {
      val courseDir = project.courseDir
      for (remoteFile in remoteFiles) {
        // Only reads the file, so a read action on the calling (background) thread is enough.
        // BACKCOMPAT: 253. Use `runReadActionBlocking`, which 2026.1 added and which deprecates `runReadAction` on 2026.3
        val needToUpdate = runReadAction {
          if (project.isDisposed) return@runReadAction false
          val file = courseDir.findFileByRelativePath(remoteFile.name) ?: return@runReadAction true
          val text = try {
            file.loadEncodedContent()
          }
          catch (e: IOException) {
            LOG.warn("Failed to load text of `${remoteFile.name}` additional file", e)
            return@runReadAction true
          }
          text != remoteFile.contents.textualRepresentation
        }
        if (needToUpdate) return true
      }

      return false
    }
  }
}
