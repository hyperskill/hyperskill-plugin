package org.hyperskill.academy.learning.projectView

import com.intellij.ide.projectView.PresentationData
import com.intellij.ide.projectView.ProjectViewNode
import com.intellij.ide.util.treeView.AbstractTreeNode
import com.intellij.openapi.util.registry.Registry
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.SimpleTextAttributes
import org.hyperskill.academy.EducationalCoreIcons.CourseView.StageAhead
import org.hyperskill.academy.EducationalCoreIcons.CourseView.StageCurrent
import org.hyperskill.academy.EducationalCoreIcons.CourseView.StageSolved
import org.hyperskill.academy.learning.courseFormat.FrameworkLesson
import org.hyperskill.academy.learning.courseFormat.ext.courseOrNull
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.hyperskill.academy.learning.navigation.NavigationUtils
import org.hyperskill.academy.learning.projectView.CourseViewUtils.isSolved
import org.hyperskill.academy.learning.projectView.CourseViewUtils.testPresentation
import org.jetbrains.annotations.TestOnly

/**
 * A stage of a Hyperskill project: the learner sees the whole way and the place they are at.
 *
 * All the stages live in one directory, which holds the files of the current one. So the current stage is the only one
 * that has children, and a node stands for the number of a stage and not for a directory.
 */
class StageNode(private val lessonNode: FrameworkLessonNode, private val task: Task) :
  ProjectViewNode<Int>(lessonNode.project!!, task.index, lessonNode.settings) {

  private val lesson: FrameworkLesson get() = lessonNode.item
  val isCurrent: Boolean get() = lesson.currentTaskIndex == task.index - 1

  /** The same rule as in the stage map of the `Task` tool window: a stage opens after the previous one is solved. */
  private val isLocked: Boolean
    get() {
      val previousTask = lesson.taskList.getOrNull(task.index - 2) ?: return false
      return !isCurrent && NavigationUtils.isUnsolvedHyperskillStage(previousTask)
    }

  override fun update(presentation: PresentationData) {
    presentation.setIcon(
      when {
        isSolved(task) -> StageSolved
        isCurrent -> StageCurrent
        else -> StageAhead
      }
    )
    val attributes = when {
      isCurrent -> SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES
      isLocked -> SimpleTextAttributes.GRAYED_ATTRIBUTES
      else -> SimpleTextAttributes.REGULAR_ATTRIBUTES
    }
    val text = EduCoreBundle.message("hyperskill.course.view.stage", task.index, lesson.taskList.size, task.presentableName)
    presentation.addText(text, attributes)
    if (isLocked) presentation.tooltip = EduCoreBundle.message("hyperskill.course.view.stage.locked")
  }

  override fun getChildren(): Collection<AbstractTreeNode<*>> = if (isCurrent) lessonNode.fileNodes() else emptyList()

  override fun isAlwaysLeaf(): Boolean = !isCurrent

  override fun contains(file: VirtualFile): Boolean = isCurrent && lessonNode.contains(file)

  override fun getWeight(): Int = task.index

  override fun canNavigate(): Boolean = !isLocked

  override fun canNavigateToSource(): Boolean = canNavigate()

  override fun expandOnDoubleClick(): Boolean = false

  override fun navigate(requestFocus: Boolean) {
    if (isLocked) return
    NavigationUtils.navigateToTask(lessonNode.project ?: return, task, lesson.currentTask())
  }

  @TestOnly
  override fun getTestPresentation(): String = testPresentation(this)

  companion object {
    private const val REGISTRY_KEY = "hyperskill.course.view.stages"

    fun areStagesShown(lesson: FrameworkLesson): Boolean {
      if (!Registry.`is`(REGISTRY_KEY, false)) return false
      val course = lesson.courseOrNull as? HyperskillCourse ?: return false
      return lesson == course.getProjectLesson() && lesson.currentTask() != null
    }

    private fun isSolved(task: Task): Boolean {
      val course = task.courseOrNull as? HyperskillCourse
      return task.isSolved || course?.stages?.getOrNull(task.index - 1)?.isCompleted == true
    }
  }
}
