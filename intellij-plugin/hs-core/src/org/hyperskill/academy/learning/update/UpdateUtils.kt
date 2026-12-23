package org.hyperskill.academy.learning.update

import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import org.hyperskill.academy.learning.actions.EduActionUtils.getCurrentTask
import org.hyperskill.academy.learning.course
import org.hyperskill.academy.learning.courseFormat.FrameworkLesson
import org.hyperskill.academy.learning.courseFormat.ext.*
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.courseFormat.tasks.UnsupportedTask
import org.hyperskill.academy.learning.courseGeneration.GeneratorUtils
import org.hyperskill.academy.learning.invokeLater
import org.hyperskill.academy.learning.navigation.NavigationUtils

object UpdateUtils {
  private val LOG = Logger.getInstance(UpdateUtils::class.java)

  fun updateTaskDescription(project: Project, task: Task, remoteTask: Task) {
    LOG.info("updateTaskDescription: localTask=${task.javaClass.simpleName} '${task.name}', remoteTask=${remoteTask.javaClass.simpleName} '${remoteTask.name}'")

    // Don't update description if remote task is UnsupportedTask and local task is not
    // This prevents overwriting valid descriptions with "tasks are not supported yet" message
    if (remoteTask is UnsupportedTask && task !is UnsupportedTask) {
      LOG.info("Skipping description update: remote is UnsupportedTask, local is ${task.javaClass.simpleName}")
      return
    }

    LOG.info("Updating description from remote task")
    task.descriptionText = remoteTask.descriptionText
    task.descriptionFormat = remoteTask.descriptionFormat
    task.feedbackLink = remoteTask.feedbackLink

    // Task Description file needs to be regenerated as it already exists
    val taskDir = task.getTaskDirectory(project)
    if (taskDir != null) {
      GeneratorUtils.createDescriptionFile(project, taskDir, task)
    }
  }

  fun FrameworkLesson.shouldFrameworkLessonBeUpdated(lessonFromServer: FrameworkLesson): Boolean {
    val tasksFromServer = lessonFromServer.taskList
    val localTasks = taskList
    return when {
      localTasks.size > tasksFromServer.size -> false
      localTasks.zip(tasksFromServer).any { (task, remoteTask) -> task.id != remoteTask.id } -> false
      else -> true
    }
  }

  fun navigateToTaskAfterUpdate(project: Project) {
    project.invokeLater {
      val course = project.course ?: return@invokeLater
      // The update may have replaced the task the tool window shows, so it's looked up in the updated course
      val currentTask = project.getCurrentTask()?.let { shown -> course.allTasks.run { find { it === shown } ?: find { it.id == shown.id } } }

      if (currentTask != null) {
        NavigationUtils.navigateToTask(project, currentTask)
      }
      else {
        NavigationUtils.openFirstTask(course, project)
      }
    }
  }
}
