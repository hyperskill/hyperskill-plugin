package org.hyperskill.academy.learning.stepik.hyperskill.courseSelection

import org.hyperskill.academy.learning.EduTestCase
import org.hyperskill.academy.learning.MockResponseFactory
import org.hyperskill.academy.learning.pathWithoutPrams
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillConnector
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillLearningActivity
import org.hyperskill.academy.learning.stepik.hyperskill.api.MockHyperskillConnector
import org.hyperskill.academy.learning.stepik.hyperskill.courseGeneration.HyperskillOpenProjectStageRequest
import org.hyperskill.academy.learning.stepik.hyperskill.courseGeneration.HyperskillOpenStepRequest
import org.hyperskill.academy.learning.stepik.hyperskill.logInFakeHyperskillUser
import org.hyperskill.academy.learning.stepik.hyperskill.logOutFakeHyperskillUser
import org.hyperskill.academy.learning.stepik.hyperskill.newProjectUI.HyperskillTrackStart
import org.hyperskill.academy.learning.stepik.hyperskill.newProjectUI.HyperskillTrackStart.NextActivity
import org.hyperskill.academy.learning.stepik.hyperskill.stepLink
import org.junit.Test
import java.net.HttpURLConnection.HTTP_INTERNAL_ERROR

class HyperskillTrackStartTest : EduTestCase() {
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
  fun `test topic opens its step in the language of the course`() {
    mockServer(activity(HyperskillLearningActivity.LEARN_TOPIC, STEP_ID), stepBlock = "code")

    val request = (findNextActivity() as NextActivity.Open).request

    assertTrue(request is HyperskillOpenStepRequest)
    request as HyperskillOpenStepRequest
    assertEquals(STEP_ID, request.stepId)
    assertEquals(LANGUAGE, request.language)
  }

  @Test
  fun `test topic starting with a step the IDE doesn't support opens on the website`() {
    mockServer(activity(HyperskillLearningActivity.LEARN_TOPIC, STEP_ID), stepBlock = "video")

    assertEquals(NextActivity.Website(stepLink(STEP_ID)), findNextActivity())
  }

  @Test
  fun `test stage opens in the selected project`() {
    mockServer(activity(HyperskillLearningActivity.IMPLEMENT_STAGE, STAGE_ID), selectedProject = PROJECT_ID)

    val request = (findNextActivity() as NextActivity.Open).request

    assertTrue(request is HyperskillOpenProjectStageRequest)
    request as HyperskillOpenProjectStageRequest
    assertEquals(PROJECT_ID, request.projectId)
    assertEquals(STAGE_ID, request.stageId)
  }

  @Test
  fun `test activity only the website has opens the study plan`() {
    mockServer(activity(DIAGNOSTIC_TEST, 1))

    assertEquals(NextActivity.Website(HyperskillTrackStart.studyPlanUrl), findNextActivity())
  }

  @Test
  fun `test study plan not built yet opens it on the website`() {
    mockServer(activity = null)

    assertEquals(NextActivity.Website(HyperskillTrackStart.studyPlanUrl), findNextActivity())
  }

  @Test
  fun `test failed request is reported`() {
    mockConnector.withResponseHandler(testRootDisposable) { request, _ ->
      if (request.pathWithoutPrams == "/api/learning-activities/next") {
        MockResponseFactory.fromString("{}", HTTP_INTERNAL_ERROR)
      }
      else {
        null
      }
    }

    assertTrue(findNextActivity() is NextActivity.Failed)
  }

  private fun findNextActivity(): NextActivity = HyperskillTrackStart.findNextActivity(LANGUAGE)

  private fun activity(type: Int, targetId: Int): String = """{"type": $type, "target_id": $targetId, "topic_id": 1}"""

  private fun mockServer(activity: String?, stepBlock: String = "text", selectedProject: Int? = null) {
    mockConnector.withResponseHandler(testRootDisposable) { request, _ ->
      MockResponseFactory.fromString(
        when (request.pathWithoutPrams) {
          "/api/learning-activities/next" -> """{"learning-activities": [${activity.orEmpty()}]}"""
          "/api/profiles/current" -> """{"profiles": [{"id": 1, "project": $selectedProject, "is_guest": false}]}"""
          "/api/steps" -> """
            {
              "meta": {"page": 1, "has_next": false, "has_previous": false},
              "steps": [{
                "id": $STEP_ID,
                "topic": 1,
                "title": "Step",
                "block": {"name": "$stepBlock", "text": "<p>Text</p>", "options": {}}
              }]
            }
          """

          else -> return@withResponseHandler null
        }
      )
    }
  }

  companion object {
    private const val LANGUAGE = "FakeGradleBasedLanguage"
    private const val STEP_ID = 11
    private const val STAGE_ID = 21
    private const val PROJECT_ID = 3
    private const val DIAGNOSTIC_TEST = 90
  }
}
