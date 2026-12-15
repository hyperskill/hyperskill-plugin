package org.hyperskill.academy.learning.stepik.hyperskill.courseSelection

import org.hyperskill.academy.learning.EduBrowser
import org.hyperskill.academy.learning.EduTestCase
import org.hyperskill.academy.learning.MockEduBrowser
import org.hyperskill.academy.learning.MockResponseFactory
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillProject
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.hyperskill.academy.learning.newproject.ui.coursePanel.CourseBindData
import org.hyperskill.academy.learning.pathWithoutPrams
import org.hyperskill.academy.learning.stepik.hyperskill.api.CourseChoiceOutcome
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillConnector
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillFrontendEventType
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillTrack
import org.hyperskill.academy.learning.stepik.hyperskill.api.MockHyperskillConnector
import org.hyperskill.academy.learning.stepik.hyperskill.logInFakeHyperskillUser
import org.hyperskill.academy.learning.stepik.hyperskill.logOutFakeHyperskillUser
import org.hyperskill.academy.learning.stepik.hyperskill.metrics.HyperskillMetricsService
import org.hyperskill.academy.learning.stepik.hyperskill.newProjectUI.HyperskillCourseChoice
import org.hyperskill.academy.learning.stepik.hyperskill.newProjectUI.HyperskillTrackCourse
import org.hyperskill.academy.learning.stepik.hyperskill.newProjectUI.HyperskillTrackProjectsPanel
import org.junit.Test
import java.net.HttpURLConnection.HTTP_BAD_REQUEST
import java.net.HttpURLConnection.HTTP_INTERNAL_ERROR
import java.net.HttpURLConnection.HTTP_OK
import javax.swing.JPanel

class HyperskillCourseChoiceTest : EduTestCase() {
  private val mockConnector: MockHyperskillConnector get() = HyperskillConnector.getInstance() as MockHyperskillConnector

  override fun setUp() {
    super.setUp()
    logInFakeHyperskillUser()
  }

  override fun tearDown() {
    try {
      logOutFakeHyperskillUser()
    }
    catch (e: Throwable) {
      addSuppressedException(e)
    }
    finally {
      super.tearDown()
    }
  }

  @Test
  fun `test choice of a course is saved without a project`() {
    val requests = mockChoice(HTTP_OK)
    val course = course()

    val outcome = HyperskillCourseChoice.save(course)

    assertEquals(CourseChoiceOutcome.SAVED, outcome)
    assertEquals(listOf("""{"id":1,"track_id":$TRACK_ID}"""), requests)
    assertTrue(course.isSelected)
    assertChoiceRecorded("/tracks/$TRACK_ID", "saved")
  }

  @Test
  fun `test choice of a project is saved with its course`() {
    val requests = mockChoice(HTTP_OK)
    val course = course().apply { chosenProject = projects[1] }

    val outcome = HyperskillCourseChoice.save(course)

    assertEquals(CourseChoiceOutcome.SAVED, outcome)
    assertEquals(listOf("""{"id":1,"track_id":$TRACK_ID,"project":12}"""), requests)
    assertChoiceRecorded("/projects/12", "saved")
  }

  @Test
  fun `test project rejected for a free account needs premium`() {
    mockChoice(HTTP_BAD_REQUEST, """{"project": ["Please upgrade Subscription to PREMIUM to select a Project."]}""")
    val course = course().apply { chosenProject = projects[0] }

    val outcome = HyperskillCourseChoice.save(course)

    assertEquals(CourseChoiceOutcome.PREMIUM_REQUIRED, outcome)
    assertFalse(course.isSelected)
    assertChoiceRecorded("/projects/11", "premium_required")
  }

  @Test
  fun `test failed choice is reported`() {
    mockChoice(HTTP_INTERNAL_ERROR, "Server error")
    val course = course()

    val outcome = HyperskillCourseChoice.save(course)

    assertEquals(CourseChoiceOutcome.FAILED, outcome)
    assertFalse(course.isSelected)
    assertChoiceRecorded("/tracks/$TRACK_ID", "failed")
  }

  @Test
  fun `test start before the login opens the sign-up page and saves nothing`() {
    logOutFakeHyperskillUser()
    val requests = mockChoice(HTTP_OK)
    val course = course(projectsNeedPremium = true)

    HyperskillCourseChoice.chooseAndStart(course, JPanel())

    assertEmpty(requests)
    assertFalse(course.isSelected)
    assertTrue((EduBrowser.getInstance() as MockEduBrowser).lastVisitedUrl!!.contains("utm_content=signup"))
  }

  @Test
  fun `test projects are offered to choose from`() {
    val course = course()
    val panel = HyperskillTrackProjectsPanel(0)

    panel.onCourseSelectionChanged(CourseBindData(course))

    assertTrue(panel.isVisible)
    val noProject = EduCoreBundle.message("course.dialog.hyperskill.track.projects.none")
    assertEquals(listOf(noProject, "Project 11", "Project 12"), panel.optionTexts())
  }

  @Test
  fun `test free account is offered no choice of a project`() {
    val course = course(projectsNeedPremium = true)
    val panel = HyperskillTrackProjectsPanel(0)

    panel.onCourseSelectionChanged(CourseBindData(course))

    assertTrue(panel.isVisible)
    assertEmpty(panel.optionTexts())
  }

  @Test
  fun `test course without projects shows no projects`() {
    val course = HyperskillTrackCourse(track(), FAKE_LANGUAGE)
    val panel = HyperskillTrackProjectsPanel(0)

    panel.onCourseSelectionChanged(CourseBindData(course))

    assertFalse(panel.isVisible)
  }

  /** @return the bodies of the requests that saved a choice */
  private fun mockChoice(responseCode: Int, responseBody: String = "{}"): List<String> {
    val requests = mutableListOf<String>()
    mockConnector.withResponseHandler(testRootDisposable) { request, _ ->
      if (request.method == "PUT" && request.pathWithoutPrams == "/api/profiles/1") {
        requests += request.body.readUtf8()
        MockResponseFactory.fromString(responseBody, responseCode)
      }
      else {
        null
      }
    }
    return requests
  }

  private fun assertChoiceRecorded(route: String, target: String) {
    val event = HyperskillMetricsService.getInstance().allFrontendEvents(emptyQueue = false)
      .last { it.action == HyperskillFrontendEventType.CHOOSE_COURSE }
    assertEquals(route, event.route)
    assertEquals(target, event.target)
  }

  private fun course(projectsNeedPremium: Boolean = false): HyperskillTrackCourse {
    val projects = listOf(11, 12).map { id ->
      HyperskillProject().apply {
        this.id = id
        title = "Project $id"
        language = FAKE_LANGUAGE
      }
    }
    return HyperskillTrackCourse(track(), FAKE_LANGUAGE, projects, projectsNeedPremium)
  }

  private fun track(): HyperskillTrack = HyperskillTrack().apply {
    id = TRACK_ID
    title = "Python Developer"
  }

  companion object {
    private const val TRACK_ID = 5
    private const val FAKE_LANGUAGE = "FakeGradleBasedLanguage"
  }
}
