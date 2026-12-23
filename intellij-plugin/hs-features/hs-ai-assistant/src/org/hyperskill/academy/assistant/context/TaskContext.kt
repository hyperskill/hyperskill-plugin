package org.hyperskill.academy.assistant.context

import com.intellij.openapi.project.Project
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.hyperskill.academy.assistant.messages.EduAssistantBundle
import org.hyperskill.academy.assistant.model.TaskKind
import org.hyperskill.academy.learning.courseFormat.CheckStatus
import org.hyperskill.academy.learning.courseFormat.Course
import org.hyperskill.academy.learning.courseFormat.ext.getFormattedTaskText
import org.hyperskill.academy.learning.courseFormat.ext.getText
import org.hyperskill.academy.learning.courseFormat.ext.isTestFile
import org.hyperskill.academy.learning.courseFormat.ext.languageDisplayName
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.courseFormat.tasks.TheoryTask
import org.hyperskill.academy.learning.navigation.NavigationUtils
import org.hyperskill.academy.learning.selectedTaskFile

/**
 * What the assistant knows about a task: the place in the program, the statement and the learner's files.
 * Everything comes from the course model of the open project, which the plugin has loaded from Hyperskill.
 * There is no data about the person here: no name, no email, no paths of the machine.
 */
internal class TaskContext(
  val kind: TaskKind,
  val isSolved: Boolean,
  val program: String,
  val language: String,
  val place: Place,
  val stages: List<Stage>,
  val topics: List<String>,
  /** What the learner has read before this task, if the task belongs to a topic. */
  val theory: String?,
  /** The statement of the task, the question or the text of the theory. */
  val statement: String,
  /** `null` if the task is not a question. */
  val question: QuestionContext?,
  /** The learner's files by their path in the task. Test files are not there: the learner doesn't write them. */
  val files: Map<String, String>,
  val openFile: String?
) {
  class Stage(val title: String, val state: State)

  /** For example `Stage 2 of 5` and `Average`. */
  class Place(val position: String, val title: String)

  enum class State { SOLVED, CURRENT, AHEAD }

  companion object {
    @RequiresReadLock
    fun of(project: Project, task: Task): TaskContext {
      val course = task.course
      return TaskContext(
        kind = TaskKind.of(task),
        isSolved = task.status == CheckStatus.Solved,
        program = programName(course),
        language = course.languageDisplayName,
        place = placeOf(task),
        stages = stagesOf(task),
        topics = topicsOf(task),
        theory = task.lesson.taskList.firstOrNull { it is TheoryTask && it != task }?.let { textOf(project, it) },
        statement = textOf(project, task),
        question = QuestionContext.of(task),
        files = filesOf(project, task),
        openFile = project.selectedTaskFile?.takeIf { it.task == task && it.isVisible && !it.isTestFile }?.name
      )
    }

    @RequiresReadLock
    fun filesOf(project: Project, task: Task): Map<String, String> = task.taskFiles.values
      .filter { it.isVisible && !it.isTestFile }
      .mapNotNull { file -> file.getText(project)?.let { file.name to it } }
      .toMap()

    private fun textOf(project: Project, task: Task): String =
      StatementText.fromHtml(task.getFormattedTaskText(project) ?: task.descriptionText)

    fun placeOf(task: Task): Place {
      val stages = stagesOf(task)
      return if (stages.isNotEmpty()) {
        val title = stages.getOrNull(task.index - 1)?.title ?: task.presentableName
        Place(EduAssistantBundle.message("place.stage", task.index, stages.size), title)
      }
      else {
        val topic = task.lesson.presentableName
        // The theory has the name of its topic, so it would be written twice
        val isTopicItself = task is TheoryTask && task.presentableName == topic
        Place(topic, if (isTopicItself) EduAssistantBundle.message("place.theory") else task.presentableName)
      }
    }

    fun nextTaskTitle(task: Task): String? {
      val next = NavigationUtils.nextTask(task) ?: return null
      return stagesOf(next).getOrNull(next.index - 1)?.title ?: next.presentableName
    }

    private fun programName(course: Course): String = (course as? HyperskillCourse)?.hyperskillProject?.title ?: course.name

    private fun stagesOf(task: Task): List<Stage> {
      val course = task.course as? HyperskillCourse ?: return emptyList()
      if (!course.isTaskInProject(task)) return emptyList()
      val tasks = task.lesson.taskList
      return tasks.mapIndexed { index, stageTask ->
        val stage = course.stages.getOrNull(index)
        val state = when {
          stageTask == task -> State.CURRENT
          stage?.isCompleted == true || stageTask.status == CheckStatus.Solved -> State.SOLVED
          else -> State.AHEAD
        }
        Stage(stage?.title?.ifBlank { null } ?: stageTask.presentableName, state)
      }
    }

    private fun topicsOf(task: Task): List<String> {
      val course = task.course as? HyperskillCourse ?: return emptyList()
      if (!course.isTaskInProject(task)) return listOf(task.lesson.presentableName)
      // The same key as in `TopicsTab`
      return course.taskToTopics[task.index - 1].orEmpty().map { it.title }.filter { it.isNotBlank() }
    }
  }
}
