package org.hyperskill.academy.learning.stepik.hyperskill.update

import com.intellij.openapi.project.Project
import org.hyperskill.academy.learning.courseFormat.FrameworkLesson
import org.hyperskill.academy.learning.courseFormat.StudyItem
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.stepik.hyperskill.update.elements.HyperskillCourseUpdate
import org.hyperskill.academy.learning.stepik.hyperskill.update.elements.HyperskillCourseUpdate.Companion.hasOtherAdditionalFiles
import org.hyperskill.academy.learning.update.FrameworkTaskUpdater
import org.hyperskill.academy.learning.update.comparators.HyperskillProjectComparator.Companion.isNotEqual
import org.hyperskill.academy.learning.update.comparators.HyperskillStageComparator.Companion.areNotEqual
import org.hyperskill.academy.learning.update.comparators.HyperskillTopicComparator.Companion.areNotEqual
import org.hyperskill.academy.learning.update.elements.LessonUpdateInfo
import org.hyperskill.academy.learning.update.elements.StudyItemUpdate

/**
 * Updates the project of [localCourse]: its stages, its additional files and the information about it.
 *
 * The problems of the topics are in the same course, but they are not a part of the project:
 * the learner opens them one by one, and the course on the server doesn't have them.
 * [HyperskillCourseUpdater] updates each of them on its own.
 */
class HyperskillProjectUpdater(private val project: Project, private val localCourse: HyperskillCourse) {

  suspend fun update(remoteCourse: HyperskillCourse) {
    for (update in collect(remoteCourse)) {
      update.update(project)
    }
  }

  fun collect(remoteCourse: HyperskillCourse): List<StudyItemUpdate<StudyItem>> {
    val lessonUpdate = collectLessonUpdate(remoteCourse)
    if (lessonUpdate == null && !isCourseChanged(remoteCourse)) return emptyList()
    return listOfNotNull(lessonUpdate, HyperskillCourseUpdate(localCourse, remoteCourse))
  }

  private fun collectLessonUpdate(remoteCourse: HyperskillCourse): LessonUpdateInfo? {
    val localLesson = localCourse.getProjectLesson() ?: return null
    val remoteLesson = remoteCourse.getProjectLesson() ?: return null
    val taskUpdates = FrameworkTaskUpdater(project, localLesson).collect(remoteLesson)
    if (taskUpdates.isEmpty() && !localLesson.isChanged(remoteLesson)) return null
    return LessonUpdateInfo(localLesson, remoteLesson, taskUpdates)
  }

  private fun FrameworkLesson.isChanged(remoteLesson: FrameworkLesson): Boolean =
    presentableName != remoteLesson.presentableName || index != remoteLesson.index

  private fun isCourseChanged(remoteCourse: HyperskillCourse): Boolean {
    val localProject = localCourse.hyperskillProject ?: error("'hyperskillProject' is not initialized")
    val remoteProject = remoteCourse.hyperskillProject ?: error("'remoteCourse.hyperskillProject' is not initialized")

    return localCourse.name != remoteCourse.name ||
           localCourse.hasOtherAdditionalFiles(remoteCourse) ||
           localProject isNotEqual remoteProject ||
           localCourse.taskToTopics areNotEqual remoteCourse.taskToTopics ||
           localCourse.stages areNotEqual remoteCourse.stages
  }
}
