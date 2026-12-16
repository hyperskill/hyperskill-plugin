package org.hyperskill.academy.learning.projectView

import com.intellij.ide.projectView.ViewSettings
import com.intellij.ide.projectView.impl.nodes.PsiDirectoryNode
import com.intellij.ide.util.treeView.AbstractTreeNode
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiDirectory
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.navigation.NavigationUtils.navigateToTask
import org.hyperskill.academy.learning.projectView.CourseViewUtils.modifyTaskChildNode
import org.hyperskill.academy.learning.taskToolWindow.EditorHider

open class TaskNode(
  project: Project,
  value: PsiDirectory,
  viewSettings: ViewSettings,
  task: Task
) : EduNode<Task>(project, value, viewSettings, task) {

  override val item: Task get() = super.item!!

  override fun getWeight(): Int = item.index
  override fun expandOnDoubleClick(): Boolean = false
  override fun canNavigate(): Boolean = true

  /** The file of theory or a question is only a place to try code, and it's opened from the Task tool window, see [EditorHider] */
  private val hidesFiles: Boolean
    get() = EditorHider.isNotNeededFor(item)

  override fun isAlwaysLeaf(): Boolean = hidesFiles

  override fun getChildrenImpl(): Collection<AbstractTreeNode<*>> = if (hidesFiles) emptyList() else super.getChildrenImpl()

  override fun navigate(requestFocus: Boolean) {
    navigateToTask(myProject, item)
  }

  public override fun modifyChildNode(childNode: AbstractTreeNode<*>): AbstractTreeNode<*>? {
    return modifyTaskChildNode(myProject, childNode, item, this::createChildDirectoryNode)
  }

  open fun createChildDirectoryNode(value: PsiDirectory): PsiDirectoryNode {
    return DirectoryNode(myProject, value, settings, item)
  }
}
