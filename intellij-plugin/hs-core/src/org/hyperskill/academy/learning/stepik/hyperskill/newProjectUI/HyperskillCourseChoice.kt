package org.hyperskill.academy.learning.stepik.hyperskill.newProjectUI

import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.ui.Messages
import com.intellij.util.ui.UIUtil
import org.hyperskill.academy.learning.EduBrowser
import org.hyperskill.academy.learning.authUtils.AuthorizationPlace
import org.hyperskill.academy.learning.computeUnderProgress
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.hyperskill.academy.learning.onError
import org.hyperskill.academy.learning.stepik.hyperskill.HYPERSKILL_URL
import org.hyperskill.academy.learning.stepik.hyperskill.api.CourseChoiceOutcome
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillConnector
import org.hyperskill.academy.learning.stepik.hyperskill.metrics.HyperskillMetricsService
import org.hyperskill.academy.learning.stepik.hyperskill.settings.HyperskillSettings
import org.jetbrains.annotations.VisibleForTesting
import javax.swing.JComponent

/**
 * The learner's choice of a course, and maybe of one of its projects, in the course dialog.
 * It is saved on Hyperskill the same way the website saves it, so the website and the IDE show the same course
 */
object HyperskillCourseChoice {
  private val LOG = logger<HyperskillCourseChoice>()

  val pricingUrl: String
    @VisibleForTesting get() = "$HYPERSKILL_URL/pricing"

  /**
   * **Start** on a course: saves the choice unless it's the course the learner has already selected,
   * then opens what comes next, see [HyperskillTrackStart]. Called on the EDT.
   *
   * Before the login it opens the sign-up page instead, and the course dialog starts the course once the learner has logged in,
   * see [HyperskillCoursesPanel.startAfterLogin]
   */
  fun chooseAndStart(course: HyperskillTrackCourse, component: JComponent) {
    if (HyperskillSettings.INSTANCE.account == null) {
      UIUtil.getParentOfType(HyperskillCoursesPanel::class.java, component)?.startAfterLogin(course)
      HyperskillConnector.getInstance().doSignUp(authorizationPlace = AuthorizationPlace.START_COURSE_DIALOG)
      return
    }
    if (!course.isSelected || course.chosenProject != null) {
      val outcome = computeUnderProgress(title = EduCoreBundle.message("hyperskill.course.choice.saving")) { save(course) }
      when (outcome) {
        CourseChoiceOutcome.SAVED -> {}
        CourseChoiceOutcome.PREMIUM_REQUIRED -> {
          EduBrowser.getInstance().browse(pricingUrl)
          return
        }

        CourseChoiceOutcome.FAILED -> {
          Messages.showErrorDialog(
            component,
            EduCoreBundle.message("hyperskill.course.choice.failed.message"),
            EduCoreBundle.message("hyperskill.course.choice.failed.title")
          )
          return
        }
      }
    }
    HyperskillTrackStart.start(course, component)
  }

  /** Saves the choice of [course] and [HyperskillTrackCourse.chosenProject] and records how it ended */
  @VisibleForTesting
  fun save(course: HyperskillTrackCourse): CourseChoiceOutcome {
    val projectId = course.chosenProject?.id
    val userId = HyperskillSettings.INSTANCE.account?.userInfo?.id
    val outcome = if (userId == null) {
      LOG.warn("The course ${course.id} can't be chosen: nobody is logged in")
      CourseChoiceOutcome.FAILED
    }
    else {
      HyperskillConnector.getInstance().chooseCourse(userId, course.id, projectId).onError {
        LOG.warn("Failed to choose the course ${course.id} with the project $projectId: $it")
        CourseChoiceOutcome.FAILED
      }
    }
    LOG.info("Choosing the course ${course.id} with the project $projectId ended as $outcome")
    if (outcome == CourseChoiceOutcome.SAVED) {
      course.isSelected = true
    }
    HyperskillMetricsService.getInstance().courseChosen(course.id, projectId, outcome)
    return outcome
  }
}
