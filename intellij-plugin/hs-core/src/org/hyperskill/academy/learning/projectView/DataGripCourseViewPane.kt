package org.hyperskill.academy.learning.projectView

import com.intellij.ide.SelectInTarget
import com.intellij.ide.projectView.impl.ProjectAbstractTreeStructureBase
import com.intellij.ide.projectView.impl.ProjectViewPane
import com.intellij.ide.projectView.impl.ProjectViewTree
import com.intellij.ide.util.treeView.NodeDescriptor
import com.intellij.openapi.actionSystem.DataSink
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.project.Project
import org.hyperskill.academy.EducationalCoreIcons.CourseView.CourseTree
import org.hyperskill.academy.learning.EduUtilsKt.isEduProject
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.hyperskill.academy.learning.platform.IdeDetector
import org.jetbrains.annotations.NonNls
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.tree.DefaultTreeModel

/**
 * The course pane of DataGrip. DataGrip's Project View takes only panes that extend [ProjectViewPane] or
 * `ScopeViewPane`, so it leaves out [CourseViewPane], and this pane shows the course there instead.
 *
 * Every IDE creates the pane, but only DataGrip adds it to the Project View: elsewhere it isn't [isInitiallyVisible]
 */
class DataGripCourseViewPane(project: Project) : ProjectViewPane(project), CourseProgressPane {

  private val content = CourseViewPaneContent(project, ID)

  private val courseViewComponent: JComponent by lazy {
    super.createComponent()
    content.createComponent(tree)
  }

  override fun isInitiallyVisible(): Boolean = IdeDetector.isDataGrip()

  override fun isDefaultPane(project: Project): Boolean = IdeDetector.isDataGrip() && project.isEduProject()

  override fun createTree(treeModel: DefaultTreeModel): ProjectViewTree = content.createTree(treeModel, title)

  override fun createComponent(): JComponent = courseViewComponent

  override fun createComparator(): Comparator<NodeDescriptor<*>> = EduNodeComparator

  override fun addToolbarActions(actionGroup: DefaultActionGroup) = content.addToolbarActions(actionGroup)

  override fun updateCourseProgress(progress: ProgressUtil.CourseProgress) = content.updateCourseProgress(progress)

  override fun createStructure(): ProjectAbstractTreeStructureBase = content.createStructure()

  override fun getTitle(): String = EduCoreBundle.message("project.view.course.pane.title")

  override fun getIcon(): Icon = CourseTree
  override fun getId(): String = ID
  override fun getComponentName(): String = ID
  override fun getWeight(): Int = 5

  override fun createSelectInTarget(): SelectInTarget = content.createSelectInTarget()

  // The options of the project's files that ProjectViewPane offers: the course tree has none of them, as in CourseViewPane
  override fun supportsFlattenModules(): Boolean = false

  override fun supportsShowExcludedFiles(): Boolean = false

  override fun supportsShowScratchesAndConsoles(): Boolean = false

  @Suppress("UnstableApiUsage")
  override fun supportsFoldersAlwaysOnTop(): Boolean = false

  @Suppress("UnstableApiUsage")
  override fun supportsSortByType(): Boolean = false

  override fun uiDataSnapshot(sink: DataSink) {
    if (myProject.isDisposed) return
    super.uiDataSnapshot(sink)
  }

  companion object {
    @NonNls
    const val ID = "HyperskillCourseDataGrip"
  }
}
