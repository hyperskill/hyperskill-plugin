package org.hyperskill.academy.learning.projectView

import com.intellij.ide.projectView.ViewSettings
import com.intellij.ide.util.treeView.AbstractTreeNode
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiDirectory
import org.hyperskill.academy.learning.courseFormat.EduFormatNames.TASK
import org.hyperskill.academy.learning.courseFormat.FrameworkLesson
import org.hyperskill.academy.learning.courseFormat.ext.courseOrNull
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.hyperskill.academy.learning.navigation.NavigationUtils

class FrameworkLessonNode private constructor(
  project: Project,
  value: PsiDirectory,
  viewSettings: ViewSettings,
  lesson: FrameworkLesson
) : LessonNode(project, value, viewSettings, lesson) {

  override val item: FrameworkLesson
    get() = super.item as FrameworkLesson

  override fun getChildrenImpl(): Collection<AbstractTreeNode<*>> =
    if (StageNode.areStagesShown(item)) item.taskList.map { StageNode(this, it) } else fileNodes()

  /** The files of the current task. */
  internal fun fileNodes(): Collection<AbstractTreeNode<*>> = super.getChildrenImpl()

  override fun modifyChildNode(childNode: AbstractTreeNode<*>): AbstractTreeNode<*>? {
    val task = item.currentTask() ?: return null
    return CourseViewUtils.modifyTaskChildNode(myProject, childNode, task) { dir ->
      DirectoryNode(myProject, dir, settings, task)
    }
  }

  override fun canNavigate(): Boolean = item.taskList.isNotEmpty()

  override fun expandOnDoubleClick(): Boolean = false

  override fun navigate(requestFocus: Boolean) {
    val firstTask = item.currentTask() ?: return
    NavigationUtils.navigateToTask(myProject, firstTask)
  }

  override val additionalInfo: String?
    get() {
      val course = item.courseOrNull
      return if (course is HyperskillCourse && item == course.getProjectLesson()) {
        val (tasksSolved, tasksTotal) = ProgressUtil.countProgress(item)
        if (tasksTotal == 0) {
          return null
        }
        return EduCoreBundle.message("hyperskill.course.view.progress", tasksSolved, tasksTotal)
      }
      else super.additionalInfo
    }

  companion object {

    fun createFrameworkLessonNode(
      project: Project,
      lessonDirectory: PsiDirectory,
      viewSettings: ViewSettings,
      lesson: FrameworkLesson
    ): FrameworkLessonNode? {
      val task = lesson.currentTask()
      val dir = if (task != null) {
        val taskBaseDirectory = lessonDirectory.findSubdirectory(TASK) ?: return null
        CourseViewUtils.findTaskDirectory(project, taskBaseDirectory, task) ?: return null
      }
      else {
        lessonDirectory
      }
      return FrameworkLessonNode(project, dir, viewSettings, lesson)
    }
  }
}
