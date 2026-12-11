/*
 * Copyright 2000-2018 JetBrains s.r.o.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.hyperskill.academy.learning.projectView

import com.intellij.ide.SelectInTarget
import com.intellij.ide.projectView.ProjectView
import com.intellij.ide.projectView.impl.AbstractProjectViewPaneWithAsyncSupport
import com.intellij.ide.projectView.impl.ProjectAbstractTreeStructureBase
import com.intellij.ide.projectView.impl.ProjectViewTree
import com.intellij.ide.util.PropertiesComponent
import com.intellij.ide.util.treeView.NodeDescriptor
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.project.DumbAwareToggleAction
import com.intellij.openapi.project.Project
import org.hyperskill.academy.EducationalCoreIcons.CourseView.CourseTree
import org.hyperskill.academy.learning.EduUtilsKt.isEduProject
import org.hyperskill.academy.learning.courseFormat.StudyItem
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.jetbrains.annotations.NonNls
import org.jetbrains.annotations.TestOnly
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JProgressBar
import javax.swing.tree.DefaultTreeModel

class CourseViewPane(project: Project) : AbstractProjectViewPaneWithAsyncSupport(project), CourseProgressPane {

  private val content = CourseViewPaneContent(project, ID)

  private val courseViewComponent: JComponent by lazy {
    super.createComponent()
    content.createComponent(tree)
  }

  override fun createTree(treeModel: DefaultTreeModel): ProjectViewTree = content.createTree(treeModel, title)

  override fun createComponent(): JComponent = courseViewComponent

  override fun createComparator(): Comparator<NodeDescriptor<*>> = EduNodeComparator

  override fun addToolbarActions(actionGroup: DefaultActionGroup) = content.addToolbarActions(actionGroup)

  private fun createHeaderRightToolbar(): ActionToolbar {
    val group = ActionManager.getInstance().getAction("HyperskillEducational.CourseView.Header.Right") as ActionGroup
    return ActionManager.getInstance().createActionToolbar(ActionPlaces.PROJECT_VIEW_TOOLBAR, group, true)
  }

  override fun updateCourseProgress(progress: ProgressUtil.CourseProgress) = content.updateCourseProgress(progress)

  @TestOnly
  fun getProgressBar(): JProgressBar = content.progressBar

  override fun createStructure(): ProjectAbstractTreeStructureBase = content.createStructure()

  override fun getTitle(): String = EduCoreBundle.message("project.view.course.pane.title")

  override fun getIcon(): Icon = CourseTree
  override fun getId(): String = ID
  override fun getWeight(): Int = 5

  override fun createSelectInTarget(): SelectInTarget = content.createSelectInTarget()

  @Suppress("UnstableApiUsage")
  override fun supportsFoldersAlwaysOnTop(): Boolean = false

  @Suppress("UnstableApiUsage")
  override fun supportsSortByType(): Boolean = false

  override fun uiDataSnapshot(sink: DataSink) {
    if (myProject.isDisposed) return
    super.uiDataSnapshot(sink)
  }

  override fun isDefaultPane(project: Project): Boolean = project.isEduProject()

  companion object {
    @NonNls
    const val ID = "HyperskillCourse"
    const val HIDE_SOLVED_LESSONS = "Hyperskill.HideSolvedLessons"

    val STUDY_ITEM: DataKey<StudyItem> = DataKey.create("Hyperskill.studyItem")
  }

  class HideSolvedLessonsAction : DumbAwareToggleAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun isSelected(e: AnActionEvent): Boolean {
      return PropertiesComponent.getInstance().getBoolean(HIDE_SOLVED_LESSONS, false)
    }

    override fun setSelected(e: AnActionEvent, state: Boolean) {
      PropertiesComponent.getInstance().setValue(HIDE_SOLVED_LESSONS, state)
      val project = e.project ?: return
      ProjectView.getInstance(project).refresh()
    }
  }
}
