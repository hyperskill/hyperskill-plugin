package org.hyperskill.academy.mcp

import kotlinx.serialization.Serializable
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.navigation.NavigationUtils
import org.hyperskill.academy.learning.stepik.hyperskill.NextActivityInfo
import org.hyperskill.academy.learning.stepik.hyperskill.findNextActivity
import org.hyperskill.academy.learning.stepik.hyperskill.settings.HyperskillSettings

/** What comes after the current task. Nothing is opened to find it out */
@Serializable
data class NextStepInfo(
  /** `stage`, `problem`, `theory`, `task`, `project stage` or `none` */
  val kind: String,
  val name: String?,
  /** Whether the learner can go there now */
  val available: Boolean,
  /** How to get there, or why not yet */
  val note: String,
)

/**
 * The next task of the course if the IDE knows it. After the last problem of a topic, the next activity of the study
 * plan comes from Hyperskill: [askHyperskill] gets it, or `null` keeps the answer local, e.g. in tests.
 */
fun findNextStep(task: Task, askHyperskill: ((Task) -> NextActivityInfo)? = ::findNextActivity): NextStepInfo {
  val course = task.course as? HyperskillCourse
  if (course == null) {
    val next = NavigationUtils.nextTask(task)
      ?: return NextStepInfo("none", null, false, "This is the last task of the course")
    return NextStepInfo(next.kind, next.presentableName, true, "Click Next in the Task tool window to go there")
  }

  if (course.isTaskInProject(task)) {
    val next = task.lesson.taskList.getOrNull(task.index)
      ?: return NextStepInfo("none", null, false, "This is the last stage of the project")
    val solved = !NavigationUtils.isUnsolvedHyperskillStage(task)
    val note = if (solved) "Click Next in the Task tool window to go to the next stage"
    else "The next stage opens when this stage is solved"
    return NextStepInfo("stage", next.presentableName, solved, note)
  }

  val nextInTopic = task.lesson.taskList.getOrNull(task.index)
  if (nextInTopic != null) {
    return NextStepInfo(nextInTopic.kind, nextInTopic.presentableName, true, "Click Next in the Task tool window to go there")
  }
  if (askHyperskill == null) {
    return NextStepInfo("none", null, false, "This is the last problem of the topic")
  }
  if (HyperskillSettings.INSTANCE.account == null) {
    return NextStepInfo("none", null, false, "The learner is not logged in to Hyperskill, so the next topic is unknown")
  }
  return describe(task, askHyperskill(task))
}

private fun describe(task: Task, activity: NextActivityInfo): NextStepInfo = when (activity) {
  is NextActivityInfo.Next -> {
    val step = activity.stepSource
    val type = step.block?.name
    val kind = if (type == "text") "theory" else "problem"
    if (HyperskillCourse.isStepSupported(type)) {
      NextStepInfo(kind, step.title, true, "Click Next in the Task tool window: it opens this step in the IDE")
    }
    else {
      NextStepInfo(kind, step.title, true, "This step opens on the Hyperskill website, not in the IDE")
    }
  }

  is NextActivityInfo.ProjectStage ->
    NextStepInfo("project stage", null, true, "The study plan continues with a stage of the learner's project. Next opens it")

  is NextActivityInfo.TopicCompleted -> {
    val nextLesson = NavigationUtils.nextLesson(task.lesson)?.taskList?.firstOrNull()
    if (nextLesson != null) {
      NextStepInfo(nextLesson.kind, nextLesson.presentableName, true, "The topic is completed. Next opens the next topic of this project")
    }
    else {
      NextStepInfo("none", null, false, "The topic is completed. Hyperskill shows what comes next on the page of the topic")
    }
  }

  is NextActivityInfo.NotCalculated ->
    NextStepInfo("none", null, false, "Hyperskill tells the next step only after this one is solved")

  NextActivityInfo.NoTopic, NextActivityInfo.NoActivity ->
    NextStepInfo("none", null, false, "Hyperskill has nothing to offer after this step")
}
