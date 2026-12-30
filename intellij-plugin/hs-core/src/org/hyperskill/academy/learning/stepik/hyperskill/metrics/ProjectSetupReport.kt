package org.hyperskill.academy.learning.stepik.hyperskill.metrics

import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.platform.backend.observation.Observation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.hyperskill.academy.learning.actions.EduActionUtils.getCurrentTask
import org.hyperskill.academy.learning.courseFormat.CheckResult
import org.hyperskill.academy.learning.courseFormat.ext.allTasks
import org.hyperskill.academy.learning.courseFormat.ext.configurator
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.jetbrains.annotations.VisibleForTesting
import kotlin.coroutines.cancellation.CancellationException

/**
 * Reports, once for a new project, whether the learner can work in it, as a `project_setup` event.
 *
 * The IDE is waited for: it imports the build and indexes the project. Then the project is asked what a check of a stage
 * asks first, see [org.hyperskill.academy.learning.checker.EnvironmentChecker], so a failed import has the same reason here
 * as in the check that it would break. A project closed before that reports nothing.
 */
object ProjectSetupReport {
  private val LOG = logger<ProjectSetupReport>()

  /** @param startedAt when the IDE started to set up the project, in milliseconds */
  suspend fun awaitAndReport(project: Project, course: HyperskillCourse, startedAt: Long) {
    Observation.awaitConfiguration(project)
    val durationMs = System.currentTimeMillis() - startedAt
    val task = project.getCurrentTask() ?: course.allTasks.firstOrNull() ?: return
    report(project, course, task, durationMs)
  }

  @VisibleForTesting
  suspend fun report(project: Project, course: HyperskillCourse, task: Task, durationMs: Long) {
    val problem = try {
      withContext(Dispatchers.IO) { findProblem(project, course, task) }
    }
    catch (e: CancellationException) {
      throw e
    }
    catch (e: Exception) {
      // Statistics must never break the opening of a project
      LOG.warn("Failed to find out whether the project is ready", e)
      return
    }
    HyperskillMetricsService.getInstance().projectSetupFinished(course, problem, durationMs)
  }

  private fun findProblem(project: Project, course: HyperskillCourse, task: Task): CheckResult? =
    course.configurator?.taskCheckerProvider?.envChecker?.getEnvironmentError(project, task)
}
