package org.hyperskill.academy.csharp

import com.intellij.openapi.project.Project
import com.intellij.platform.backend.workspace.WorkspaceModel
import com.jetbrains.rider.projectView.projectTemplates.components.ProjectTemplateTargetFramework
import com.jetbrains.rider.projectView.workspace.findProjects
import org.hyperskill.academy.learning.*
import org.hyperskill.academy.learning.courseFormat.*
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.newproject.CourseProjectGenerator


class CSharpCourseBuilder : EduCourseBuilder<CSharpProjectSettings> {
  override fun taskTemplateName(course: Course): String = CSharpConfigurator.TASK_CS

  override fun getCourseProjectGenerator(course: Course): CourseProjectGenerator<CSharpProjectSettings> =
    CSharpCourseProjectGenerator(this, course)

  override fun getLanguageSettings(): LanguageSettings<CSharpProjectSettings> = CSharpLanguageSettings()


  override fun refreshProject(project: Project, cause: RefreshCause) {
    super.refreshProject(project, cause)
    val course = project.course ?: error("No course associated with project")

    if (cause == RefreshCause.PROJECT_CREATED) {
      includeTopLevelDirsInCourseView(project, course)
    }
    val projectModelEntities = WorkspaceModel.getInstance(project).findProjects().associateByTo(HashMap()) { it.name }
    val tasksToAdd = mutableListOf<Task>()
    course.visitTasks { task ->
      val taskParent = task.parent
      if (taskParent is FrameworkLesson && taskParent.currentTask() != task) return@visitTasks
      val csproj = task.getCSProjFileNameWithoutExtension()
      val entity = projectModelEntities.remove(csproj)
      if (entity == null) {
        tasksToAdd.add(task)
      }
    }

    CSharpBackendService.getInstance(project).removeProjectModelEntitiesFromSolution(projectModelEntities.values.toList())
    CSharpBackendService.getInstance(project).addTasksCSProjectToSolution(tasksToAdd)
  }

  override fun getSupportedLanguageVersions(): List<String> = ProjectTemplateTargetFramework.allPredefinedNet.map { it.presentation }

  companion object {
    const val PROJECT_FILE_TEMPLATE = "ProjectWithTests.csproj"
    const val SOLUTION_FILE_TEMPLATE = "Solution.sln"
    const val VERSION_VARIABLE = "VERSION"
  }
}