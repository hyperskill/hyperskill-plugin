package org.hyperskill.academy.learning.update

import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.project.Project
import org.hyperskill.academy.learning.courseFormat.FrameworkLesson
import org.hyperskill.academy.learning.framework.propagateFilesOnNavigation
import org.hyperskill.academy.learning.submissions.isSignificantlyAfter
import org.hyperskill.academy.learning.update.elements.FrameworkTaskUpdateInfo
import org.hyperskill.academy.learning.update.elements.TaskCreationInfo
import org.hyperskill.academy.learning.update.elements.TaskDeletionInfo
import org.hyperskill.academy.learning.update.elements.TaskUpdate
import kotlin.math.min

/** Finds out what has to change in the tasks of [lesson] to make them the same as the tasks on the server */
class FrameworkTaskUpdater(private val project: Project, private val lesson: FrameworkLesson) {

  fun collect(remoteLesson: FrameworkLesson): List<TaskUpdate> {
    val propagateFilesOnNavigation = lesson.propagateFilesOnNavigation
    if (propagateFilesOnNavigation != remoteLesson.propagateFilesOnNavigation) {
      thisLogger().error("Unable to update framework lesson \"${lesson.name}\": isTemplateBased flag is changed")
      return emptyList()
    }

    val localTasks = lesson.taskList
    val remoteTasks = remoteLesson.taskList
    val commonTasks = localTasks.zip(remoteTasks)
    if (commonTasks.any { (localTask, remoteTask) -> localTask.id != remoteTask.id }) {
      thisLogger().warn("Unable to update framework lesson \"${lesson.name}\": the server has other tasks in it")
      return emptyList()
    }
    val commonLength = min(localTasks.size, remoteTasks.size)

    val result = mutableListOf<TaskUpdate>()
    localTasks.drop(commonLength).mapTo(result) { TaskDeletionInfo(it) }
    remoteTasks.drop(commonLength).mapTo(result) { TaskCreationInfo(lesson, it) }

    val outdatedTasks = commonTasks.filter { (localTask, remoteTask) -> remoteTask.updateDate.isSignificantlyAfter(localTask.updateDate) }
    if (result.isEmpty() && outdatedTasks.isEmpty()) return emptyList()

    val taskHistory = FrameworkLessonHistory.create(project, lesson, remoteLesson, propagateFilesOnNavigation)
    val currentTask = lesson.currentTask()
    for ((localTask, remoteTask) in commonTasks) {
      // The files of a changed task are carried to the next ones, so the current task may have to change together with any other
      if (localTask == currentTask || outdatedTasks.any { it.first == localTask }) {
        result.add(FrameworkTaskUpdateInfo(localTask, remoteTask, taskHistory))
      }
    }
    return result
  }
}
