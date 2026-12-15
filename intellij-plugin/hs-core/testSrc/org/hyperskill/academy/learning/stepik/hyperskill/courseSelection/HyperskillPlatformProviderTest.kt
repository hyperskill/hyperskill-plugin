package org.hyperskill.academy.learning.stepik.hyperskill.courseSelection

import com.intellij.openapi.application.ApplicationNamesInfo
import kotlinx.coroutines.runBlocking
import org.hyperskill.academy.learning.EduTestCase
import org.hyperskill.academy.learning.MockResponseFactory
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.hyperskill.academy.learning.newproject.coursesStorage.CoursesStorage
import org.hyperskill.academy.learning.pathWithoutPrams
import org.hyperskill.academy.learning.stepik.hyperskill.api.*
import org.hyperskill.academy.learning.stepik.hyperskill.defaultHyperskillCourse
import org.hyperskill.academy.learning.stepik.hyperskill.logInFakeHyperskillUser
import org.hyperskill.academy.learning.stepik.hyperskill.logOutFakeHyperskillUser
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillProject
import org.hyperskill.academy.learning.stepik.hyperskill.newProjectUI.HyperskillPlatformProvider
import org.hyperskill.academy.learning.stepik.hyperskill.newProjectUI.HyperskillTrackCourse
import org.hyperskill.academy.learning.stepik.hyperskill.newProjectUI.JetBrainsIde
import org.hyperskill.academy.learning.newproject.ui.errors.ErrorState
import org.hyperskill.academy.learning.courseFormat.ext.supportedTechnologies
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
  fun `test catalog lists the courses for this IDE after the selected one`() {
    logInFakeHyperskillUser()
    mockCatalog(HyperskillUserInfo().apply { trackId = TRACK_ID }, subscriptionType = "premium")

    val groups = loadCourses()

    assertEquals(
      listOf(
        EduCoreBundle.message("course.dialog.hyperskill.group.yours"),
        EduCoreBundle.message("course.dialog.hyperskill.group.for.ide", ApplicationNamesInfo.getInstance().fullProductName)
      ),
      groups.map { it.name }
    )
    val selected = groups[0].courses.single() as HyperskillTrackCourse
    assertEquals(TRACK_ID, selected.id)
    assertTrue(selected.isSelected)
    // The course whose projects are all in a language the plugin doesn't know isn't listed
    val catalog = groups[1].courses.map { it as HyperskillTrackCourse }
    assertEquals(listOf(OTHER_TRACK_ID), catalog.map { it.id })
    assertFalse(catalog.single().isSelected)
    assertEquals("TEXT", catalog.single().hyperskillLanguage)
  }

  @Test
  fun `test course lists only the projects the IDE can open`() {
    logInFakeHyperskillUser()
    mockCatalog(HyperskillUserInfo(), subscriptionType = "premium")

    val course = loadCourses().single().courses.first { it.id == TRACK_ID } as HyperskillTrackCourse

    // Project 3 is done on the website only, project 4 is in a language the plugin doesn't know
    assertEquals(listOf(1, 2), course.projects.map { it.id })
    assertFalse(course.projectsNeedPremium)
  }

  @Test
  fun `test free account sees the projects as premium`() {
    logInFakeHyperskillUser()
    mockCatalog(HyperskillUserInfo(), subscriptionType = "freemium")

    val courses = loadCourses().single().courses.map { it as HyperskillTrackCourse }

    assertTrue(courses.all { it.projectsNeedPremium })
  }

  @Test
  fun `test account without a subscription sees the projects as premium`() {
    logInFakeHyperskillUser()
    mockCatalog(HyperskillUserInfo(), subscriptionType = null)

    val courses = loadCourses().single().courses.map { it as HyperskillTrackCourse }

    assertTrue(courses.all { it.projectsNeedPremium })
  }

  @Test
  fun `test catalog is listed before the login`() {
    mockCatalog(HyperskillUserInfo(), subscriptionType = "premium")

    val groups = loadCourses()

    // Nothing is the learner's yet, and the projects are shown as for a free account
    assertEquals(
      listOf(EduCoreBundle.message("course.dialog.hyperskill.group.for.ide", ApplicationNamesInfo.getInstance().fullProductName)),
      groups.map { it.name }
    )
    val courses = groups.single().courses.map { it as HyperskillTrackCourse }
    assertEquals(listOf(TRACK_ID, OTHER_TRACK_ID), courses.map { it.id })
    assertTrue(courses.all { it.projectsNeedPremium && !it.isSelected })
  }

  @Test
  fun `test course this IDE can't open is offered in the IDE it opens in`() {
    mockCatalog(HyperskillUserInfo(), subscriptionType = null, withUnityCourse = true)

    val groups = loadCourses()

    val group = groups.single { it.name == EduCoreBundle.message("course.dialog.hyperskill.group.other.ides") }
    val course = group.courses.single() as HyperskillTrackCourse
    assertEquals(UNITY_TRACK_ID, course.id)
    assertEquals(JetBrainsIde.RIDER, course.otherIde)
    assertTrue(ErrorState.forCourse(course) is ErrorState.OpensInOtherIde)
    // The IDE of the tests doesn't know C#: without a name of the language the language filter would hide the course
    assertEquals(listOf("C#"), course.supportedTechnologies)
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

  /**
   * The profile and the catalog: the course [TRACK_ID] with the projects 1 to 4, [OTHER_TRACK_ID] with the project 5
   * and a course whose only project is in a language the plugin doesn't know.
   * @param subscriptionType the type of the learner's subscription, `null` for none
   * @param withUnityCourse whether there is also [UNITY_TRACK_ID], a course the IDE of the tests can't open
   */
  private fun mockCatalog(profile: HyperskillUserInfo, subscriptionType: String?, withUnityCourse: Boolean = false) {
    fun project(id: Int, language: String, useIde: Boolean = true) = HyperskillProject().apply {
      this.id = id
      title = "Project $id"
      this.language = language
      this.useIde = useIde
    }

    val projects = listOf(
      project(1, FAKE_LANGUAGE),
      project(2, FAKE_LANGUAGE),
      project(3, FAKE_LANGUAGE, useIde = false),
      project(4, "haskell"),
      project(5, "TEXT"),
      project(6, "haskell"),
      project(7, "unity")
    ).associateBy { it.id }

    fun track(id: Int, projectIds: List<Int>) = HyperskillTrack().apply {
      this.id = id
      title = "Course $id"
      this.projects = projectIds
    }

    val tracks = listOf(track(TRACK_ID, listOf(1, 2, 3, 4)), track(OTHER_TRACK_ID, listOf(5)), track(HASKELL_TRACK_ID, listOf(6))) +
                 listOfNotNull(if (withUnityCourse) track(UNITY_TRACK_ID, listOf(7)) else null)

    mockConnector.withResponseHandler(testRootDisposable) { request, _ ->
      val mapper = mockConnector.objectMapper
      when (request.pathWithoutPrams) {
        "/api/profiles/current" -> MockResponseFactory.fromString(mapper.writeValueAsString(ProfilesList().apply { profiles = listOf(profile) }))
        "/api/subscriptions/current" -> {
          if (subscriptionType == null) {
            MockResponseFactory.notFound()
          }
          else {
            val subscription = HyperskillSubscription().apply { type = subscriptionType }
            MockResponseFactory.fromString(mapper.writeValueAsString(SubscriptionsList().apply { subscriptions = listOf(subscription) }))
          }
        }

        "/api/tracks" -> MockResponseFactory.fromString(mapper.writeValueAsString(TracksList().apply {
          this.tracks = tracks
          meta = PaginationMetaData()
        }))

        "/api/projects" -> {
          val ids = request.requestUrl!!.queryParameter("ids")!!.split(",").map { it.toInt() }
          MockResponseFactory.fromString(mapper.writeValueAsString(ProjectsList().also { it.projects = ids.mapNotNull { id -> projects[id] } }))
        }

        else -> null
      }
    }
  }

  private fun loadCourses() = runBlocking {
    HyperskillPlatformProvider().loadCourses()
  }

  companion object {
    private const val TRACK_ID = 5
    private const val OTHER_TRACK_ID = 6
    private const val HASKELL_TRACK_ID = 7
    private const val UNITY_TRACK_ID = 8
    private const val FAKE_LANGUAGE = "FakeGradleBasedLanguage"
  }
}
