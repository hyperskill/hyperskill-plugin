package org.hyperskill.academy.mcp

import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VfsUtilCore
import kotlinx.serialization.Serializable
import org.hyperskill.academy.learning.EduUtilsKt
import org.hyperskill.academy.learning.actions.EduActionUtils.getCurrentTask
import org.hyperskill.academy.learning.courseDir
import org.hyperskill.academy.learning.courseFormat.CheckStatus
import org.hyperskill.academy.learning.courseFormat.ext.getDir
import org.hyperskill.academy.learning.courseFormat.ext.getFormattedTaskText
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.courseFormat.tasks.TheoryTask
import org.hyperskill.academy.learning.taskToolWindow.ui.TaskToolWindowView

/**
 * What an agent learns about the task the learner works on.
 *
 * It carries only what the learner sees in the IDE: the description, the names of the files the learner edits and the
 * result of the last check. Never the contents of hidden files, the tests or the author's solution.
 */
@Serializable
data class CurrentTaskInfo(
  val course: String,
  val lesson: String,
  val task: String,
  /** `stage` of a Hyperskill project, `problem` or `theory` of a topic, `task` elsewhere */
  val kind: String,
  /** The type of the task in the course format, e.g. `edu`, `code`, `choice`, `theory` */
  val taskType: String,
  /** `unchecked`, `solved` or `failed` */
  val status: String,
  /** For example `stage 2 of 6` */
  val position: String,
  val description: String,
  /** The files the learner works in, relative to the project root */
  val files: List<LearnerFile>,
  /** What the last check said, if the task was checked */
  val lastCheck: LastCheck?,
)

@Serializable
data class LearnerFile(val path: String, val editable: Boolean)

@Serializable
data class LastCheck(val message: String, val expected: String?, val actual: String?)

/**
 * The task the Check button of the Task tool window checks, or the task of the file selected in the editor when the
 * tool window has none.
 */
fun currentTask(project: Project): Task? = TaskToolWindowView.getInstance(project).currentTask ?: project.getCurrentTask()

fun readCurrentTask(project: Project, task: Task): CurrentTaskInfo {
  val lesson = task.lesson
  return CurrentTaskInfo(
    course = task.course.presentableName,
    lesson = lesson.presentableName,
    task = task.presentableName,
    kind = task.kind,
    taskType = task.itemType,
    status = task.status.presentableName,
    position = "${task.kind} ${task.index} of ${lesson.taskList.size}",
    description = task.getFormattedTaskText(project)?.let(DescriptionText::fromHtml).orEmpty(),
    files = learnerFiles(project, task),
    lastCheck = task.feedback?.let { feedback ->
      LastCheck(plainText(feedback.message), feedback.expected?.limited(), feedback.actual?.limited())
    },
  )
}

private fun learnerFiles(project: Project, task: Task): List<LearnerFile> {
  val taskDirPath = task.getDir(project.courseDir)?.let { VfsUtilCore.getRelativePath(it, project.courseDir) }
  return task.taskFiles.values
    .filter { it.isVisible && !EduUtilsKt.isTestsFile(task, it.name) }
    .sortedBy { it.name }
    .map { taskFile ->
      val path = if (taskDirPath.isNullOrEmpty()) taskFile.name else "$taskDirPath/${taskFile.name}"
      LearnerFile(path, taskFile.isEditable)
    }
}

internal val Task.kind: String
  get() {
    val course = course as? HyperskillCourse ?: return "task"
    return when {
      this is TheoryTask -> "theory"
      course.isTaskInProject(this) -> "stage"
      else -> "problem"
    }
  }

internal val CheckStatus.presentableName: String
  get() = when (this) {
    CheckStatus.Unchecked -> "unchecked"
    CheckStatus.Solved -> "solved"
    CheckStatus.Failed -> "failed"
  }

/** Check messages may hold HTML, such as a link to the help */
internal fun plainText(message: String): String = if ('<' in message) DescriptionText.fromHtml(message) else message

private const val MAX_TEXT_LENGTH = 4000

/** A long test output or a stack trace is cut: the agent can run the program to see the rest */
internal fun String.limited(): String = if (length <= MAX_TEXT_LENGTH) this else take(MAX_TEXT_LENGTH) + "\n[cut]"
