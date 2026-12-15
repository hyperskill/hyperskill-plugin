package org.hyperskill.academy.learning.projectView

import com.intellij.ide.SelectInTarget
import com.intellij.ide.impl.ProjectViewSelectInTarget
import com.intellij.ide.projectView.ProjectViewSettings
import com.intellij.ide.projectView.ViewSettings
import com.intellij.ide.projectView.impl.ProjectAbstractTreeStructureBase
import com.intellij.ide.projectView.impl.ProjectTreeStructure
import com.intellij.ide.projectView.impl.ProjectViewTree
import com.intellij.ide.util.treeView.AbstractTreeNode
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.ui.ScrollPaneFactory
import com.intellij.ui.tree.TreeVisitor
import com.intellij.util.ArrayUtil
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import com.intellij.util.ui.tree.TreeModelAdapter
import com.intellij.util.ui.tree.TreeUtil
import org.hyperskill.academy.learning.CourseSetListener
import org.hyperskill.academy.learning.StudyTaskManager
import org.hyperskill.academy.learning.courseFormat.Course
import org.hyperskill.academy.learning.projectView.ProgressUtil.createProgressBar
import java.awt.BorderLayout
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JProgressBar
import javax.swing.JTree
import javax.swing.tree.DefaultTreeModel

/**
 * The course tree with the progress bar above it, whatever kind of pane shows it: [CourseViewPane], or
 * [DataGripCourseViewPane] where the Project View takes only panes of its own kinds
 */
internal class CourseViewPaneContent(private val project: Project, private val paneId: String) {

  lateinit var progressBar: JProgressBar
    private set

  fun createTree(treeModel: DefaultTreeModel, title: String): ProjectViewTree {
    return object : ProjectViewTree(treeModel) {
      override fun toString(): String = "$title ${super.toString()}"
    }
  }

  /** The pane's component around [tree], which the pane has just created */
  fun createComponent(tree: JTree): JComponent {
    CourseViewPaneCustomization.customize(tree)
    openCurrentStageWhenItAppears(tree)

    val panel = JPanel(BorderLayout())
    panel.background = UIUtil.getTreeBackground()

    panel.add(createProgressPanel(), BorderLayout.NORTH)
    panel.add(tree, BorderLayout.CENTER)

    if (StudyTaskManager.getInstance(project).course != null) {
      updateCourseProgress()
    }
    else {
      val connection = project.messageBus.connect()
      connection.subscribe(StudyTaskManager.COURSE_SET, object : CourseSetListener {
        override fun courseSet(course: Course) {
          connection.disconnect()
          updateCourseProgress()
        }
      })
    }
    return ScrollPaneFactory.createScrollPane(panel)
  }

  /**
   * The tree opens a node by itself only when it is the only child, and the current stage is one of several.
   *
   * The node appears anew when another stage becomes current and when the project model changes, for example during the
   * Gradle sync of a new project. An update of the same node doesn't open it, so a stage closed by the learner stays closed.
   */
  private fun openCurrentStageWhenItAppears(tree: JTree) {
    tree.model.addTreeModelListener(TreeModelAdapter.create { event, type ->
      if (type != TreeModelAdapter.EventType.NodesInserted) return@create
      val stage = event.children?.find { TreeUtil.getUserObject(StageNode::class.java, it)?.isCurrent == true } ?: return@create
      TreeUtil.promiseExpand(tree, TreeVisitor.ByTreePath(event.treePath.pathByAddingChild(stage)) { it })
    })
  }

  private fun createProgressPanel(): JPanel {
    val panel = JPanel(BorderLayout())

    progressBar = createProgressBar()
    panel.background = UIUtil.getTreeBackground()
    panel.add(progressBar, BorderLayout.NORTH)
    panel.border = JBUI.Borders.emptyBottom(5)
    return panel
  }

  fun addToolbarActions(actionGroup: DefaultActionGroup) {
    actionGroup.removeAll()
    val group = ActionManager.getInstance().getAction("HyperskillEducational.CourseView.SecondaryActions") as DefaultActionGroup
    for (action in group.childActionsOrStubs) {
      actionGroup.addAction(action).setAsSecondary(true)
    }
  }

  private fun updateCourseProgress() {
    val course = StudyTaskManager.getInstance(project).course
    if (course == null) {
      Logger.getInstance(CourseViewPane::class.java).error("course is null")
      return
    }
    updateCourseProgress(ProgressUtil.countProgress(course))
  }

  fun updateCourseProgress(progress: ProgressUtil.CourseProgress) {
    progressBar.maximum = progress.tasksTotalNum
    progressBar.value = progress.tasksSolved
  }

  fun createStructure(): ProjectAbstractTreeStructureBase = object : ProjectTreeStructure(project, paneId), ProjectViewSettings {
    override fun createRoot(project: Project, settings: ViewSettings): AbstractTreeNode<*> {
      return RootNode(this@CourseViewPaneContent.project, settings)
    }

    override fun getChildElements(element: Any): Array<Any> {
      if (element !is AbstractTreeNode<*>) {
        return ArrayUtil.EMPTY_OBJECT_ARRAY
      }
      val elements = element.children
      elements.forEach { node -> node.parent = element }
      return ArrayUtil.toObjectArray(elements)
    }

    override fun isShowExcludedFiles() = false
  }

  fun createSelectInTarget(): SelectInTarget {
    return object : ProjectViewSelectInTarget(project) {
      override fun getMinorViewId(): String = paneId
      override fun toString(): String = paneId
    }
  }
}

/** A pane with the course tree and the progress bar of [CourseViewPaneContent] */
interface CourseProgressPane {
  fun updateCourseProgress(progress: ProgressUtil.CourseProgress)
}
