package org.hyperskill.academy.learning.stepik.hyperskill.newProjectUI

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.DialogWrapperDialog
import com.intellij.openapi.ui.Messages
import com.intellij.util.ui.UIUtil
import org.hyperskill.academy.learning.EduBrowser
import org.hyperskill.academy.learning.Err
import org.hyperskill.academy.learning.computeUnderProgress
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.courseGeneration.ProjectOpener
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.hyperskill.academy.learning.onError
import org.hyperskill.academy.learning.stepik.hyperskill.HYPERSKILL_URL
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillConnector
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillLearningActivity
import org.hyperskill.academy.learning.stepik.hyperskill.courseGeneration.HyperskillOpenInIdeRequestHandler
import org.hyperskill.academy.learning.stepik.hyperskill.courseGeneration.HyperskillOpenProjectStageRequest
import org.hyperskill.academy.learning.stepik.hyperskill.courseGeneration.HyperskillOpenRequest
import org.hyperskill.academy.learning.stepik.hyperskill.courseGeneration.HyperskillOpenStepRequest
import org.hyperskill.academy.learning.stepik.hyperskill.metrics.HyperskillMetricsService
import org.hyperskill.academy.learning.stepik.hyperskill.metrics.OpenInIdeOutcome
import org.hyperskill.academy.learning.stepik.hyperskill.stepLink
import org.jetbrains.annotations.VisibleForTesting
import javax.swing.JComponent

/**
 * **Start** on a course selected without a project, see [HyperskillTrackCourse].
 * It opens what the learner's study plan offers next, the same way **Solve in IDE** on the website opens it
 */
object HyperskillTrackStart {
  private val LOG = logger<HyperskillTrackStart>()

  val studyPlanUrl: String
    @VisibleForTesting get() = "$HYPERSKILL_URL/study-plan"

  /** What **Start** leads to */
  sealed class NextActivity {
    /** A topic or a stage the IDE can open */
    data class Open(val request: HyperskillOpenRequest) : NextActivity()

    /** Something only the website has, e.g. a diagnostic test or a step of a type the IDE doesn't support */
    data class Website(val url: String) : NextActivity()

    data class Failed(val error: String) : NextActivity()
  }

  /**
   * Called on the EDT from the course dialog or the Welcome screen.
   * The dialog closes only when there is something to open in the IDE: after the website the learner comes back to it
   */
  fun start(course: HyperskillTrackCourse, component: JComponent) {
    val nextActivity = computeUnderProgress(title = EduCoreBundle.message("hyperskill.next.activity")) {
      findNextActivity(course.hyperskillLanguage)
    }
    LOG.info("Start of the course ${course.id} leads to $nextActivity")

    when (nextActivity) {
      is NextActivity.Open -> {
        closeDialog(component)
        // The same as restarting a project from the dialog: open it only after the dialog is gone
        ApplicationManager.getApplication().invokeLater { open(nextActivity.request) }
      }

      is NextActivity.Website -> EduBrowser.getInstance().browse(nextActivity.url)
      is NextActivity.Failed -> Messages.showErrorDialog(
        component,
        EduCoreBundle.message("hyperskill.track.start.failed.message"),
        EduCoreBundle.message("hyperskill.track.start.failed.title")
      )
    }
  }

  @VisibleForTesting
  fun findNextActivity(hyperskillLanguage: String): NextActivity {
    val connector = HyperskillConnector.getInstance()
    val activity = connector.getNextLearningActivity().onError {
      return NextActivity.Failed(it)
    }
    val targetId = activity?.targetId
    // No activity: the study plan of a course selected a moment ago can still be on its way
    if (activity == null || targetId == null) return NextActivity.Website(studyPlanUrl)

    return when (activity.type) {
      HyperskillLearningActivity.LEARN_TOPIC -> {
        val step = connector.getStepSource(targetId).onError {
          return NextActivity.Failed(it)
        }
        if (HyperskillCourse.isStepSupported(step.block?.name)) {
          NextActivity.Open(HyperskillOpenStepRequest(step.id, hyperskillLanguage))
        }
        else {
          NextActivity.Website(stepLink(step.id))
        }
      }

      HyperskillLearningActivity.IMPLEMENT_STAGE -> {
        val projectId = connector.getCurrentUserInfo()?.hyperskillProjectId ?: return NextActivity.Website(studyPlanUrl)
        NextActivity.Open(HyperskillOpenProjectStageRequest(projectId, targetId))
      }

      else -> NextActivity.Website(studyPlanUrl)
    }
  }

  private fun open(request: HyperskillOpenRequest) {
    val startTime = System.currentTimeMillis()
    val result = ProjectOpener.getInstance().open(HyperskillOpenInIdeRequestHandler, request)
    HyperskillMetricsService.getInstance().openInIdeFinished(
      request,
      OpenInIdeOutcome.of(result),
      OpenInIdeOutcome.failureReason(result),
      System.currentTimeMillis() - startTime,
      HyperskillMetricsService.COURSE_DIALOG_SOURCE
    )
    if (result is Err) {
      LOG.warn("Opening $request from the course dialog failed: ${result.error.message}")
      Messages.showErrorDialog(result.error.message, EduCoreBundle.message("hyperskill.failed.to.open.project"))
    }
  }

  private fun closeDialog(component: JComponent) {
    val dialog = UIUtil.getParentOfType(DialogWrapperDialog::class.java, component) ?: return
    dialog.dialogWrapper?.close(DialogWrapper.OK_EXIT_CODE)
  }
}
