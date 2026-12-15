package org.hyperskill.academy.learning.stepik.hyperskill.courseSelection

import kotlinx.coroutines.runBlocking
import org.hyperskill.academy.learning.EduTestCase
import org.hyperskill.academy.learning.MockResponseFactory
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.newproject.coursesStorage.CoursesStorage
import org.hyperskill.academy.learning.pathWithoutPrams
import org.hyperskill.academy.learning.stepik.hyperskill.api.*
import org.hyperskill.academy.learning.stepik.hyperskill.defaultHyperskillCourse
import org.hyperskill.academy.learning.stepik.hyperskill.logInFakeHyperskillUser
import org.hyperskill.academy.learning.stepik.hyperskill.logOutFakeHyperskillUser
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillProject
import org.hyperskill.academy.learning.stepik.hyperskill.newProjectUI.HyperskillPlatformProvider
import org.hyperskill.academy.learning.stepik.hyperskill.newProjectUI.HyperskillTrackCourse
import org.junit.Test

class HyperskillPlatformProviderTest : EduTestCase() {
  private val mockConnector: MockHyperskillConnector get() = HyperskillConnector.getInstance() as MockHyperskillConnector

  override fun setUp() {
    super.setUp()
    logOutFakeHyperskillUser()
    CoursesStorage.getInstance().state.courses.clear()
  }


  @Test
  fun `test selected project added`() {
    logInFakeHyperskillUser()
    val profile = HyperskillUserInfo().apply { hyperskillProjectId = 1 }
    val hyperskillCourse = defaultHyperskillCourse()

    mockConnector.apply {
      withResponseHandler(testRootDisposable) { request, _ ->
        MockResponseFactory.fromString(
          when (request.pathWithoutPrams) {
            "/api/profiles/current" -> objectMapper.writeValueAsString(ProfilesList().apply { profiles = listOf(profile) })
            "/api/projects/1" -> objectMapper.writeValueAsString(ProjectsList().also {
              it.projects = listOf(hyperskillCourse.hyperskillProject!!)
            })

            else -> return@withResponseHandler null
          }
        )
      }
    }

    val courseGroup = loadCourses().first()

    assertTrue(courseGroup.courses.size == 1)

    val course = courseGroup.courses.first()
    assertTrue(course is HyperskillCourse)
    assertEquals(1, course.id)
  }

  @Test
  fun `test course selected without a project is shown with the language of its projects`() {
    logInFakeHyperskillUser()
    val requestedProjects = mockSelection(
      HyperskillUserInfo().apply { trackId = TRACK_ID },
      projectLanguages = listOf(FAKE_LANGUAGE, "TEXT", FAKE_LANGUAGE, "haskell", "haskell", "haskell")
    )

    val course = loadCourses().single().courses.single()

    assertTrue(course is HyperskillTrackCourse)
    course as HyperskillTrackCourse
    assertEquals(TRACK_ID, course.id)
    assertEquals("Python Developer", course.name)
    assertEquals("Learn Python", course.description)
    // haskell is the most common, but the plugin doesn't know it
    assertEquals(FAKE_LANGUAGE, course.hyperskillLanguage)
    assertEquals(FAKE_LANGUAGE, course.languageId)
    assertEquals(listOf("1,2,3,4,5,6"), requestedProjects)
  }

  @Test
  fun `test course is not shown when its projects are in unknown languages`() {
    logInFakeHyperskillUser()
    mockSelection(HyperskillUserInfo().apply { trackId = TRACK_ID }, projectLanguages = listOf("haskell"))

    assertEmpty(loadCourses())
  }

  @Test
  fun `test selected project is shown instead of its course`() {
    logInFakeHyperskillUser()
    val requestedProjects = mockSelection(
      HyperskillUserInfo().apply {
        trackId = TRACK_ID
        hyperskillProjectId = 1
      },
      projectLanguages = listOf(FAKE_LANGUAGE)
    )

    val course = loadCourses().single().courses.single()

    assertTrue(course is HyperskillCourse)
    assertEmpty(requestedProjects)
  }

  @Test
  fun `test local content added`() {
    val localHyperskillCourse = defaultHyperskillCourse()
    CoursesStorage.getInstance().addCourse(localHyperskillCourse, "", 1, 4)

    val courseGroup = loadCourses().first()
    assertEquals(1, courseGroup.courses.size)
    val courseFromProvider = courseGroup.courses.first()
    assertEquals(localHyperskillCourse.id, courseFromProvider.id)

    CoursesStorage.getInstance().removeCourseByLocation("")
  }

  /**
   * The profile, the course [TRACK_ID] whose projects are written in [projectLanguages], and the project 1.
   * @return the `ids` of the requests for the course's projects
   */
  private fun mockSelection(profile: HyperskillUserInfo, projectLanguages: List<String>): List<String> {
    val projects = projectLanguages.mapIndexed { index, language ->
      HyperskillProject().apply {
        id = index + 1
        title = "Project ${index + 1}"
        this.language = language
      }
    }
    val track = HyperskillTrack().apply {
      id = TRACK_ID
      title = "Python Developer"
      description = "Learn Python"
      this.projects = projects.map { it.id }
    }
    val requestedProjects = mutableListOf<String>()
    val hyperskillProject = defaultHyperskillCourse().hyperskillProject!!

    mockConnector.withResponseHandler(testRootDisposable) { request, _ ->
      val mapper = mockConnector.objectMapper
      MockResponseFactory.fromString(
        when (request.pathWithoutPrams) {
          "/api/profiles/current" -> mapper.writeValueAsString(ProfilesList().apply { profiles = listOf(profile) })
          "/api/tracks/$TRACK_ID" -> mapper.writeValueAsString(TracksList().apply { tracks = listOf(track) })
          "/api/projects/1" -> mapper.writeValueAsString(ProjectsList().also { it.projects = listOf(hyperskillProject) })
          "/api/projects" -> {
            requestedProjects += request.requestUrl!!.queryParameter("ids")!!
            mapper.writeValueAsString(ProjectsList().also { it.projects = projects })
          }

          else -> return@withResponseHandler null
        }
      )
    }
    return requestedProjects
  }

  private fun loadCourses() = runBlocking {
    HyperskillPlatformProvider().loadCourses()
  }

  companion object {
    private const val TRACK_ID = 5
    private const val FAKE_LANGUAGE = "FakeGradleBasedLanguage"
  }
}
