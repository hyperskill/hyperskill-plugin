package org.hyperskill.academy.learning.stepik.hyperskill.update

import com.intellij.openapi.application.invokeAndWaitIfNeeded
import com.intellij.openapi.application.runInEdt
import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.progress.runBlockingCancellable
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.util.text.StringUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
import org.hyperskill.academy.learning.stepik.hyperskill.createTopicLesson
import org.hyperskill.academy.learning.stepik.hyperskill.createTopicsSection
import org.hyperskill.academy.learning.stepik.hyperskill.eduEnvironment
import org.hyperskill.academy.learning.stepik.hyperskill.settings.HyperskillSettings
import org.hyperskill.academy.learning.stepik.showUpdateAvailableNotification
import org.hyperskill.academy.learning.submissions.isSignificantlyAfter
import org.hyperskill.academy.learning.update.UpdateUtils
import org.hyperskill.academy.learning.update.UpdateUtils.shouldFrameworkLessonBeUpdated
import org.hyperskill.academy.learning.update.UpdateUtils.updateFrameworkLessonFiles
import org.hyperskill.academy.learning.update.UpdateUtils.updateTaskDescription
import org.hyperskill.academy.learning.update.elements.TaskUpdateInfo
import org.hyperskill.academy.learning.yaml.YamlFormatSynchronizer
import org.jetbrains.annotations.VisibleForTesting
import java.io.IOException
import java.util.*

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
      if (isFeatureEnabled(EduExperimentalFeatures.NEW_COURSE_UPDATE)) {
        val topicsMirrored = runBlockingCancellable {
          addTopicSectionToRemoteCourseIfAbsent(hyperskillCourse)
        }
        if (!topicsMirrored) return null
      }
      init(this, false)
    }
  }

  fun updateCourse(onFinish: (isUpdated: Boolean) -> Unit) {
    fun getProblemsUpdate(): List<TaskUpdateInfo> {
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

  private fun Lesson.getProblemsUpdates(): List<TaskUpdateInfo> {
    val tasksFromServer = HyperskillConnector.getInstance().getProblems(this.course, this)
    val localTasks = taskList.associateBy { it.id }

    val result = mutableListOf<TaskUpdateInfo>()
    for (serverTask in tasksFromServer) {
      val localTask = localTasks[serverTask.id]
      if (localTask != null) {
        val localTaskIsExpired = serverTask.updateDate.isSignificantlyAfter(localTask.updateDate)
        val serverTaskIsDifferent = taskIsDifferent(localTask, serverTask)
        serverTask.parent = localTask.lesson
        if (localTaskIsExpired || serverTaskIsDifferent) {
          result.add(TaskUpdateInfo(localTask, serverTask))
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
  fun doUpdate(remoteCourse: HyperskillCourse?, problemsUpdates: List<TaskUpdateInfo>) {
    if (remoteCourse != null) {
      if (isFeatureEnabled(EduExperimentalFeatures.NEW_COURSE_UPDATE)) {
        runBlockingCancellable {
          HyperskillCourseUpdaterNew(project, course).update(remoteCourse)
        }
        doAfterUpdate()
        return
      }

      updateCourse(remoteCourse)
      updateProjectLesson(remoteCourse)
    }
    updateProblems(problemsUpdates)

    // update environment at the end as it requires project reload
    if (remoteCourse != null && remoteCourse.environment != course.environment) {
      course.updateDate = Date()
      course.environment = remoteCourse.environment
      YamlFormatSynchronizer.saveItemWithRemoteInfo(course)
      ProjectManager.getInstance().reloadProject(project)
    }
    doAfterUpdate()
  }

  private fun doAfterUpdate() {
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

  /**
   * @return `false` if the topics could not be mirrored completely, in which case the reconstructed remote course
   * is missing content that exists locally and must not be used to update the project.
   */
  @VisibleForTesting
  suspend fun addTopicSectionToRemoteCourseIfAbsent(remoteCourse: HyperskillCourse): Boolean {
    if (remoteCourse.getTopicsSection() != null) return true

    val topicSection = course.getTopicsSection()
    val localTopics = topicSection?.lessons ?: return true

    val remoteTopicsSection = remoteCourse.createTopicsSection()
    for (topic in localTopics) {
      val remoteSteps = withContext(Dispatchers.IO) {
        HyperskillConnector.getInstance().getProblems(course, topic).associateBy { it.id }
      }
      // `getProblems` reports any request failure as an empty list, so an empty response for a topic that has tasks
      // locally is indistinguishable from a network error. Leaving the topic out of the remote course would make the
      // updater treat it as deleted on the server and erase the learner's files, so give up on the whole update.
      if (remoteSteps.isEmpty() && topic.taskList.isNotEmpty()) {
        LOG.warn("No problems loaded for topic `${topic.name}`, skipping the course update")
        return false
      }

      val remoteTopic = remoteTopicsSection.createTopicLesson(topic.presentableName)
      for (step in topic.taskList) {
        val remoteTask = remoteSteps[step.id] ?: continue
        remoteTopic.addTask(remoteTask)
      }
      remoteTopic.init(remoteTopicsSection, false)
    }
    return true
  }

  private fun updateCourse(remoteCourse: HyperskillCourse) {
    invokeAndWaitIfNeeded {
      if (project.isDisposed) return@invokeAndWaitIfNeeded

      course.description = remoteCourse.description
      course.hyperskillProject ?: return@invokeAndWaitIfNeeded
      remoteCourse.hyperskillProject ?: return@invokeAndWaitIfNeeded
      course.hyperskillProject!!.title = remoteCourse.hyperskillProject!!.title
      course.hyperskillProject!!.description = remoteCourse.hyperskillProject!!.description
    }
  }

  private fun updateProblems(problemsUpdates: List<TaskUpdateInfo>) {
    invokeAndWaitIfNeeded {
      if (project.isDisposed) return@invokeAndWaitIfNeeded

      problemsUpdates.forEach {
        val localTask = it.localItem
        val taskFromServer = it.remoteItem
        val hasLocalTaskBecomeSupported = localTask is UnsupportedTask && taskFromServer !is UnsupportedTask
        if (hasLocalTaskBecomeSupported) {
          replaceTaskInCourse(localTask, taskFromServer)
        }
        if (localTask.status != CheckStatus.Solved || hasLocalTaskBecomeSupported) {
          // if name of remote task changes name of dir local task will not
          GeneratorUtils.createTaskContent(project, taskFromServer, localTask.getDir(project.courseDir)!!)
        }
        updateTaskDescription(project, localTask, taskFromServer)
        if (localTask.presentableName != taskFromServer.presentableName) {
          localTask.customPresentableName = taskFromServer.presentableName
        }
        localTask.updateDate = taskFromServer.updateDate
        localTask.status = taskFromServer.status
        localTask.feedback = taskFromServer.feedback
        if (localTask is RemoteEduTask && taskFromServer is RemoteEduTask) {
          localTask.checkProfile = taskFromServer.checkProfile
        }
        YamlFormatSynchronizer.saveItemWithRemoteInfo(localTask)
      }
    }
  }

  private fun replaceTaskInCourse(localTask: UnsupportedTask, taskFromServer: Task) {
    val lesson = localTask.parent
    lesson.removeItem(localTask)
    lesson.addItem(localTask.index - 1, taskFromServer)
    taskFromServer.index = localTask.index
    taskFromServer.name = localTask.name
  }

  private fun updateProjectLesson(remoteCourse: HyperskillCourse) {
    val lesson = course.getProjectLesson() ?: return
    val remoteLesson = remoteCourse.getProjectLesson() ?: return

    LOG.warn("UPDATE_PROJECT_LESSON_START: timestamp=${System.currentTimeMillis()}, thread=${Thread.currentThread().name}")

    invokeAndWaitIfNeeded {
      if (project.isDisposed) return@invokeAndWaitIfNeeded

      for ((task, remoteTask) in lesson.taskList.zip(remoteLesson.taskList)) {
        LOG.warn("UPDATE_PROJECT_LESSON: checking task='${task.name}' (id=${task.id}), status=${task.status}, " +
                 "localUpdateDate=${task.updateDate}, remoteUpdateDate=${remoteTask.updateDate}, " +
                 "needsUpdate=${task.updateDate.before(remoteTask.updateDate)}, timestamp=${System.currentTimeMillis()}")
        if (!task.updateDate.before(remoteTask.updateDate)) continue

        // Only update unchecked tasks. updateFrameworkLessonFiles preserves locally changed learner files.
        val isCurrentTask = lesson.currentTaskIndex + 1 == task.index
        val shouldUpdateFiles = task.status == CheckStatus.Unchecked
        LOG.warn("UPDATE_PROJECT_LESSON: task='${task.name}' needs update, status=${task.status}, " +
                 "isCurrentTask=$isCurrentTask, shouldUpdateFiles=$shouldUpdateFiles")
        if (shouldUpdateFiles) {
          // With current logic of next/prev action for hyperskill tasks
          // update of non-test files makes sense only for first task
          updateFrameworkLessonFiles(project, lesson, task, remoteTask, task.index == 1)
        }

        updateTaskDescription(project, task, remoteTask)
        task.updateDate = remoteTask.updateDate
        YamlFormatSynchronizer.saveItemWithRemoteInfo(task)
      }

      val courseDir = project.courseDir
      for (additionalFile in remoteCourse.additionalFiles) {
        GeneratorUtils.createChildFile(project, courseDir, additionalFile.name, additionalFile.contents)
      }
    }
  }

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
