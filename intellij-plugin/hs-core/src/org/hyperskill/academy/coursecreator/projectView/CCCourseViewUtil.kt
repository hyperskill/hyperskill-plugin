@file:JvmName("CCCourseViewUtil")

package org.hyperskill.academy.coursecreator.projectView

import com.intellij.ide.projectView.ViewSettings
import com.intellij.ide.projectView.impl.nodes.PsiFileNode
import com.intellij.ide.util.treeView.AbstractTreeNode
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiDirectory
import com.intellij.psi.PsiFile
import org.hyperskill.academy.learning.courseFormat.FrameworkLesson
import org.hyperskill.academy.learning.projectView.RootNode
import org.hyperskill.academy.learning.projectView.TaskNode


fun modifyNodeInEducatorMode(project: Project, viewSettings: ViewSettings, childNode: AbstractTreeNode<*>): AbstractTreeNode<*>? {
  val value = childNode.value
  return when (value) {
    is PsiDirectory -> CCNode(project, value, viewSettings, null)
    is PsiFile -> CCStudentInvisibleFileNode(project, value, viewSettings)
    else -> null
  }
}

fun findAncestorTaskNode(node: AbstractTreeNode<*>): TaskNode? {
  var currentNode = node
  while (currentNode !is TaskNode && currentNode !is RootNode) {
    currentNode = currentNode.parent
  }
  return currentNode as? TaskNode
}

fun isNodeInFrameworkLessonTask(node: PsiFileNode): Boolean {
  // find the task using parent nodes, because finding the task using VFS in mouse adapter will be slower
  val taskNode = findAncestorTaskNode(node)
  val task = taskNode?.item
  return task?.lesson is FrameworkLesson
}
