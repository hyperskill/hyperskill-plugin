package org.hyperskill.academy.learning.update.elements

import com.intellij.openapi.application.writeAction
import com.intellij.openapi.project.Project
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.hyperskill.academy.learning.courseDir
import org.hyperskill.academy.learning.courseFormat.Lesson
import org.hyperskill.academy.learning.courseFormat.ext.getDir
import org.hyperskill.academy.learning.courseFormat.ext.getTaskDirectory
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.courseGeneration.GeneratorUtils
import org.hyperskill.academy.learning.yaml.YamlFormatSynchronizer

sealed class TaskUpdate(localItem: Task?, remoteItem: Task?) : StudyItemUpdate<Task>(localItem, remoteItem)

data class TaskCreationInfo(val localLesson: Lesson, override val remoteItem: Task) : TaskUpdate(null, remoteItem) {
  override suspend fun update(project: Project) {
    localLesson.addItem(remoteItem)
    remoteItem.init(localLesson, false)

    val lessonDir = localLesson.getDir(project.courseDir) ?: error("Failed to find lesson dir: ${localLesson.name}")
    withContext(Dispatchers.IO) {
      GeneratorUtils.createTask(project, remoteItem, lessonDir)
    }

    YamlFormatSynchronizer.saveItemWithRemoteInfo(remoteItem)
  }
}

data class TaskDeletionInfo(override val localItem: Task) : TaskUpdate(localItem, null) {
  override suspend fun update(project: Project) {
    localItem.parent.removeItem(localItem)

    val taskDir = localItem.getTaskDirectory(project) ?: return
    writeAction {
      taskDir.delete(TaskDeletionInfo::class.java)
    }
  }
}
