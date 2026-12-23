package org.hyperskill.academy.learning.stepik.hyperskill.update.elements

import com.intellij.openapi.application.writeAction
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import org.hyperskill.academy.learning.courseDir
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.courseGeneration.GeneratorUtils
import org.hyperskill.academy.learning.update.comparators.EduFileComparator.Companion.areNotEqual
import org.hyperskill.academy.learning.update.elements.StudyItemUpdate
import org.hyperskill.academy.learning.yaml.YamlFormatSynchronizer
import java.util.*

/** Updates what belongs to the whole project: its additional files, title, description, stages and topics */
class HyperskillCourseUpdate(
  override val localItem: HyperskillCourse,
  override val remoteItem: HyperskillCourse
) : StudyItemUpdate<HyperskillCourse>(localItem, remoteItem) {
  override suspend fun update(project: Project) {
    if (localItem.hasOtherAdditionalFiles(remoteItem)) {
      updateAdditionalFiles(project)
    }
    localItem.sortItems()

    val remoteProject = remoteItem.hyperskillProject ?: error("'hyperskillProject' is not initialized")
    localItem.name = remoteProject.title
    localItem.description = remoteProject.description
    localItem.hyperskillProject = remoteProject

    localItem.stages = remoteItem.stages
    localItem.taskToTopics = remoteItem.taskToTopics

    localItem.updateDate = Date()
    localItem.environment = remoteItem.environment

    YamlFormatSynchronizer.saveItemWithRemoteInfo(localItem)
  }

  private suspend fun updateAdditionalFiles(project: Project) {
    val courseDir = project.courseDir

    writeAction {
      for (file in localItem.additionalFiles) {
        courseDir.findChild(file.name)?.delete(this) ?: LOG.warn("${file.name} wasn't found and deleted")
      }
    }
    for (file in remoteItem.additionalFiles) {
      GeneratorUtils.createChildFile(project, courseDir, file.name, file.contents)
    }

    localItem.additionalFiles = remoteItem.additionalFiles
  }

  companion object {
    private val LOG = logger<HyperskillCourseUpdate>()

    /**
     * [remoteCourse] without any additional files is most likely one whose files couldn't be loaded, see `HyperskillConnector.getLesson`.
     * The local ones have to stay then: a project doesn't work without its build scripts
     */
    fun HyperskillCourse.hasOtherAdditionalFiles(remoteCourse: HyperskillCourse): Boolean =
      remoteCourse.additionalFiles.isNotEmpty() && additionalFiles areNotEqual remoteCourse.additionalFiles
  }
}
