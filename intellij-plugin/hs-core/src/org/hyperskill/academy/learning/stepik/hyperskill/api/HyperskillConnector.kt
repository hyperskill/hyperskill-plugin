package org.hyperskill.academy.learning.stepik.hyperskill.api

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.module.SimpleModule
import com.intellij.openapi.application.runInEdt
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import okhttp3.*
import org.apache.http.client.utils.URIBuilder
import org.hyperskill.academy.learning.*
import org.hyperskill.academy.learning.api.EduOAuthCodeFlowConnector
import org.hyperskill.academy.learning.authUtils.AuthorizationPlace
import org.hyperskill.academy.learning.courseFormat.Course
import org.hyperskill.academy.learning.courseFormat.EduFormatNames.CODE_ARGUMENT
import org.hyperskill.academy.learning.courseFormat.EduFormatNames.HYPERSKILL
import org.hyperskill.academy.learning.courseFormat.FrameworkLesson
import org.hyperskill.academy.learning.courseFormat.Lesson
import org.hyperskill.academy.learning.courseFormat.attempts.Attempt
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillProject
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillStage
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillTopic
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.gradle.GradleScriptMigration
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.hyperskill.academy.learning.network.executeCall
import org.hyperskill.academy.learning.network.executeHandlingExceptions
import org.hyperskill.academy.learning.network.executeParsingErrors
import org.hyperskill.academy.learning.stepik.PyCharmStepOptions
import org.hyperskill.academy.learning.stepik.api.*
import org.hyperskill.academy.learning.stepik.api.StepikBasedConnector.Companion.createObjectMapper
import org.hyperskill.academy.learning.stepik.hyperskill.*
import org.hyperskill.academy.learning.stepik.hyperskill.checker.WebSocketConnectionState
import org.hyperskill.academy.learning.stepik.hyperskill.courseGeneration.HyperskillTaskBuilder
import org.hyperskill.academy.learning.stepik.hyperskill.metrics.HyperskillMetricsService
import org.hyperskill.academy.learning.stepik.hyperskill.settings.HyperskillSettings
import org.hyperskill.academy.learning.taskToolWindow.ui.TaskToolWindowView
import org.hyperskill.academy.learning.taskToolWindow.ui.tab.TabType.TOPICS_TAB
import org.jetbrains.ide.BuiltInServerManager
import retrofit2.Call
import java.net.HttpURLConnection.HTTP_BAD_REQUEST
import java.net.HttpURLConnection.HTTP_NOT_FOUND
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

abstract class HyperskillConnector : EduOAuthCodeFlowConnector<HyperskillAccount, HyperskillUserInfo>(), StepikBasedConnector {
  override val platformName: String = HYPERSKILL

  override val redirectHost: String = "127.0.0.1"

  override var account: HyperskillAccount?
    get() = HyperskillSettings.INSTANCE.account
    set(account) {
      HyperskillSettings.INSTANCE.account = account
    }

  override fun authorizationUrlBuilder(signUp: Boolean): URIBuilder {
    return URIBuilder(HYPERSKILL_URL)
      .setPath("/oauth2/authorize/")
      .addParameter("client_id", clientId)
      .addParameter("grant_type", CODE_ARGUMENT)
      .addParameter("redirect_uri", getRedirectUri())
      .addParameter("response_type", CODE_ARGUMENT)
      .addParameter("scope", "read write")
      .addParameter("utm_source", "ide")
      .addParameter("utm_medium", "ide")
      .addParameter("utm_campaign", "ide")
      .addParameter("utm_content", if (signUp) "signup" else "login")
  }

  override val clientId: String
    get() = HyperskillOAuthBundle.value("hyperskillClientId")

  override val objectMapper: ObjectMapper by lazy {
    val module = SimpleModule()
    module.addDeserializer(PyCharmStepOptions::class.java, JacksonStepOptionsDeserializer())
    module.addDeserializer(Reply::class.java, HyperskillReplyDeserializer())
    createObjectMapper(module)
  }

  override val requestInterceptor: Interceptor = Interceptor { chain ->
    val request = chain.request()
    val newUrl = request.url.newBuilder().addQueryParameter("ide_rpc_port", BuiltInServerManager.getInstance().port.toString()).build()
    val newRequest = request.newBuilder().url(newUrl).build()
    chain.proceed(newRequest)
  }

  private val hyperskillEndpoints: HyperskillEndpoints
    get() = getEndpoints()

  override fun doRefreshTokens() {
    refreshTokens()
  }

  override fun loginFinished(place: AuthorizationPlace, durationMs: Long, attempts: Int, signUp: Boolean) {
    HyperskillMetricsService.getInstance().loggedIn(place, durationMs, attempts, signUp)
  }

  // Authorization requests:

  @Synchronized
  override fun login(code: String): Boolean {
    LOG.info("Login started for Hyperskill")
    val startTime = System.currentTimeMillis()

    LOG.info("Retrieving login token")
    val tokenStartTime = System.currentTimeMillis()
    val tokenInfo = retrieveLoginToken(code, getRedirectUri())
    if (tokenInfo == null) {
      LOG.warn("Failed to retrieve login token in ${System.currentTimeMillis() - tokenStartTime}ms")
      return false
    }
    LOG.info("Login token retrieved in ${System.currentTimeMillis() - tokenStartTime}ms")

    val account = HyperskillAccount(tokenInfo.expiresIn)

    LOG.info("Fetching user info")
    val userInfoStartTime = System.currentTimeMillis()
    val currentUser = getUserInfo(account, tokenInfo.accessToken)
    if (currentUser == null) {
      LOG.warn("Failed to fetch user info in ${System.currentTimeMillis() - userInfoStartTime}ms")
      return false
    }
    LOG.info("User info fetched in ${System.currentTimeMillis() - userInfoStartTime}ms: userId=${currentUser.id}, email=${currentUser.email}")

    if (currentUser.isGuest) {
      // it means that session is broken, so we should force user to re-login
      LOG.warn("User ${currentUser.getFullName()} ${currentUser.email} is anonymous (guest), login rejected")
      this.account = null
      return false
    }
    account.userInfo = currentUser
    account.saveTokens(tokenInfo)
    this.account = account
    LOG.info("Login completed successfully for user ${currentUser.getFullName()} (id=${currentUser.id}) in ${System.currentTimeMillis() - startTime}ms total")
    return true
  }

  // Get requests:

  override fun getUserInfo(account: HyperskillAccount, accessToken: String?): HyperskillUserInfo? {
    val response = getEndpoints<HyperskillEndpoints>(account, accessToken).getCurrentUserInfo().executeHandlingExceptions()
    return response?.body()?.profiles?.firstOrNull()
  }

  fun getStages(projectId: Int): List<HyperskillStage>? {
    return withPageIteration { page -> hyperskillEndpoints.stages(projectId, page).executeAndExtractFromBody() }
      .onError { return null }
      .flatMap { it.stages }
  }

  fun getProject(projectId: Int): Result<HyperskillProject, String> {
    return hyperskillEndpoints.project(projectId).executeParsingErrors(true).flatMap {
      val result = it.body()?.projects?.firstOrNull()
      if (result == null) Err(it.message()) else Ok(result)
    }
  }

  fun getTrack(trackId: Int): Result<HyperskillTrack, String> {
    return hyperskillEndpoints.track(trackId).executeParsingErrors(true).flatMap {
      val result = it.body()?.tracks?.firstOrNull()
      if (result == null) Err(it.message()) else Ok(result)
    }
  }

  fun getProjects(projectIds: List<Int>): Result<List<HyperskillProject>, String> {
    val projects = mutableListOf<HyperskillProject>()
    // The server takes no more ids in one request
    for (ids in projectIds.chunked(MAX_IDS_PER_REQUEST)) {
      val response = hyperskillEndpoints.projects(ids.joinToString(separator = ",")).executeParsingErrors(true).onError {
        return Err(it)
      }
      projects += response.body()?.projects.orEmpty()
    }
    return Ok(projects)
  }

  /** The public courses, the most popular first. Needs no login */
  fun getTracks(): Result<List<HyperskillTrack>, String> {
    return withPageIteration { page -> hyperskillEndpoints.tracks(page).executeAndExtractFromBody() }
      .flatMap { lists -> Ok(lists.flatMap { it.tracks }) }
  }

  /** `null` if the learner has no subscription */
  fun getCurrentSubscription(): Result<HyperskillSubscription?, String> {
    val response = hyperskillEndpoints.currentSubscription().executeCall(omitErrors = true).onError { return Err(it) }
    if (response.code() == HTTP_NOT_FOUND) return Ok(null)
    return response.executeParsingErrors(true).flatMap { Ok(it.body()?.subscriptions?.firstOrNull()) }
  }

  /**
   * Saves the learner's choice of a course, and of one of its projects if [projectId] is given, the same way the website saves it.
   * The server keeps the course's project if [projectId] is `null`
   */
  fun chooseCourse(userId: Int, trackId: Int, projectId: Int?): Result<CourseChoiceOutcome, String> = withTokenRefreshIfFailed {
    val choice = HyperskillCourseChoiceUpdate(userId, trackId, projectId)
    val response = hyperskillEndpoints.chooseCourse(userId, choice).executeCall(omitErrors = true).onError {
      return@withTokenRefreshIfFailed Err(it)
    }
    if (projectId != null && response.code() == HTTP_BAD_REQUEST) {
      // "Please upgrade Subscription to PREMIUM to select a Project"
      val error = response.errorBody()?.string().orEmpty()
      LOG.warn("Choosing the project $projectId of the course $trackId was rejected: $error")
      return@withTokenRefreshIfFailed if (error.contains(PREMIUM, ignoreCase = true)) Ok(CourseChoiceOutcome.PREMIUM_REQUIRED) else Err(error)
    }
    response.executeParsingErrors(true).map { CourseChoiceOutcome.SAVED }
  }

  private fun getStepSources(stepIds: List<Int>): Result<List<HyperskillStepSource>, String> =
    withPageIteration { page ->
      hyperskillEndpoints.steps(
        stepIds.joinToString(separator = ","),
        page
      ).executeAndExtractFromBody()
    }.flatMap { hyperskillStepsLists -> Ok(hyperskillStepsLists.flatMap { it.steps }) }

  private fun getAdditionalFiles(projectId: Int): Result<CourseAdditionalInfo, String> {
    return hyperskillEndpoints
      .additionalFiles(projectId)
      .executeAndExtractFromBody()
  }

  fun getStepsForTopic(topic: Int): Result<List<HyperskillStepSource>, String> =
    withPageIteration { page ->
      hyperskillEndpoints.steps(topic, page).executeAndExtractFromBody()
    }.flatMap { hyperskillStepsLists -> Ok(hyperskillStepsLists.flatMap { it.steps }) }

  fun getStepSource(stepId: Int): Result<HyperskillStepSource, String> =
    hyperskillEndpoints.steps(stepId.toString()).executeAndExtractFromBody().flatMap {
      val result = it.steps.firstOrNull()
      if (result == null) Err("Can't get step source with $stepId id") else Ok(result)
    }

  /**
   * Gets step source using anonymous (unauthenticated) request.
   * This is important for fetching original test files, because authenticated requests
   * return files from user's last submission instead of original stage files.
   * ALT-10961: Use this method for loading test files to get correct stage-specific tests.
   */
  fun getStepSourceAnonymous(stepId: Int): Result<HyperskillStepSource, String> {
    val anonymousEndpoints: HyperskillEndpoints = getEndpoints(account = null, accessToken = null)
    return anonymousEndpoints.steps(stepId.toString()).executeAndExtractFromBody().flatMap {
      val result = it.steps.firstOrNull()
      if (result == null) Err("Can't get step source with $stepId id") else Ok(result)
    }
  }

  /**
   * Gets step sources using anonymous (unauthenticated) requests, see [getStepSourceAnonymous].
   */
  fun getStepSourcesAnonymous(stepIds: List<Int>): Result<List<HyperskillStepSource>, String> {
    val anonymousEndpoints: HyperskillEndpoints = getEndpoints(account = null, accessToken = null)
    return withPageIteration { page ->
      anonymousEndpoints.steps(stepIds.joinToString(separator = ","), page).executeAndExtractFromBody()
    }.flatMap { hyperskillStepsLists -> Ok(hyperskillStepsLists.flatMap { it.steps }) }
  }

  fun getTaskToTopics(course: HyperskillCourse): MutableMap<Int, List<HyperskillTopic>> {
    val result = ConcurrentHashMap<Int, List<HyperskillTopic>>()
    for ((taskIndex, stage) in course.stages.withIndex()) {
      val topics = getAllTopics(stage)
      if (topics.isEmpty()) continue
      result[taskIndex] = topics
    }
    return result
  }

  fun fillTopics(project: Project, course: HyperskillCourse) {
    course.taskToTopics = getTaskToTopics(course)
    runInEdt {
      if (project.isDisposed) return@runInEdt
      TaskToolWindowView.getInstance(project).updateTab(TOPICS_TAB)
    }
  }

  private fun getAllTopics(stage: HyperskillStage): List<HyperskillTopic> {
    return withPageIteration { hyperskillEndpoints.topics(stage.id, it).executeAndExtractFromBody() }
      .onError { return emptyList() }
      .flatMap { it.topics }
      .filter { it.theoryId != null }
  }

  fun getLesson(course: HyperskillCourse): Lesson? {
    val progressIndicator = ProgressManager.getInstance().progressIndicator

    val lesson = FrameworkLesson()
    lesson.index = 1
    lesson.parent = course
    lesson.name = course.name
    progressIndicator?.checkCanceled()
    val stageIds = course.stages.map { it.stepId }

    LOG.info("Fetching step sources for ${stageIds.size} stages")
    val stepSourcesStartTime = System.currentTimeMillis()
    val stepSources = getStepSources(stageIds).onError { e ->
      LOG.warn("Failed to load content for $stageIds stages because of: $e")
      emptyList()
    }
    LOG.info("Step sources fetched in ${System.currentTimeMillis() - stepSourcesStartTime}ms, got ${stepSources.size} sources")

    progressIndicator?.checkCanceled()

    LOG.info("Creating tasks from step sources")
    val tasksStartTime = System.currentTimeMillis()
    val tasks = getTasks(course, stepSources)
    LOG.info("Tasks created in ${System.currentTimeMillis() - tasksStartTime}ms, got ${tasks.size} tasks")

    for (task in tasks) {
      lesson.addTask(task)
    }
    lesson.sortItems()
    val hyperskillProject = course.hyperskillProject ?: error("No Hyperskill project")

    LOG.info("Loading additional course info")
    val additionalInfoStartTime = System.currentTimeMillis()
    loadAndFillAdditionalCourseInfo(course, hyperskillProject.id)
    LOG.info("Additional course info loaded in ${System.currentTimeMillis() - additionalInfoStartTime}ms")

    val stages = course.stages
    val projectId = hyperskillProject.id

    if (lesson.taskList.size != stages.size) {
      LOG.warn("Course has ${stages.size} stages, but ${lesson.taskList.size} tasks")
      return null
    }

    lesson.taskList.forEachIndexed { index, task ->
      task.feedbackLink = feedbackLink(projectId, stages[index])
      task.name = stages[index].title
    }

    return lesson
  }

  private fun loadAndFillAdditionalCourseInfo(course: HyperskillCourse, projectId: Int) {
    val courseInfo = getAdditionalFiles(projectId).onError { e ->
      LOG.warn("Failed to load additional files for $projectId stages because of: $e")
      return
    }

    // Migrate here and not where the files are written to disk: the course updater decides whether an additional file
    // has to be rewritten by comparing the remote content with the one on disk, so keeping the outdated content in the
    // model would make it revert the migrated scripts on every update check.
    GradleScriptMigration.migrateAdditionalFiles(courseInfo.additionalFiles)

    course.additionalFiles = courseInfo.additionalFiles
    course.solutionsHidden = courseInfo.solutionsHidden
  }

  fun getProblems(course: Course, lesson: Lesson): List<Task> {
    val steps = lesson.taskList.map { it.id }
    val stepSources = getStepSources(steps).onError { emptyList() }
    return getTasks(course, stepSources)
  }

  fun loadStages(hyperskillCourse: HyperskillCourse) {
    val hyperskillProject = hyperskillCourse.hyperskillProject ?: error("No Hyperskill project")
    val projectId = hyperskillProject.id
    LOG.info("Loading stages for project $projectId (${hyperskillCourse.name})")
    val startTime = System.currentTimeMillis()

    // Check for cancellation at the start
    ProgressManager.checkCanceled()

    if (hyperskillCourse.stages.isEmpty()) {
      LOG.info("Fetching stages from API for project $projectId")
      val stagesStartTime = System.currentTimeMillis()
      val stages = getStages(projectId)
      LOG.info("Stages API call completed in ${System.currentTimeMillis() - stagesStartTime}ms, got ${stages?.size ?: 0} stages")

      // Check for cancellation after network call
      ProgressManager.checkCanceled()

      if (stages == null) {
        LOG.warn("Failed to load stages for project $projectId")
        return
      }
      hyperskillCourse.stages = stages
    }
    else {
      LOG.info("Using ${hyperskillCourse.stages.size} cached stages")
    }

    // Check for cancellation before loading lesson
    ProgressManager.checkCanceled()

    LOG.info("Loading lesson content for ${hyperskillCourse.stages.size} stages")
    val lessonStartTime = System.currentTimeMillis()
    val lesson = getLesson(hyperskillCourse)
    LOG.info("Lesson loading completed in ${System.currentTimeMillis() - lessonStartTime}ms")

    // Check for cancellation after loading lesson
    ProgressManager.checkCanceled()

    if (lesson == null) {
      LOG.warn("Failed to load lesson for project $projectId")
      return
    }

    // We want project lesson to be the first
    // It's possible to open Problems in IDE without loading project lesson (stages)
    // So we need to update indices of existing Problems in this case
    if (hyperskillCourse.lessons.isNotEmpty()) {
      for (existingLesson in hyperskillCourse.lessons) {
        existingLesson.index += 1
      }
    }
    hyperskillCourse.addLesson(lesson)
    hyperskillCourse.sortItems()
    LOG.info("Stages loading completed for project $projectId in ${System.currentTimeMillis() - startTime}ms total")
  }

  private fun feedbackLink(project: Int, stage: HyperskillStage): String {
    return "${stageLink(project, stage.id)}$HYPERSKILL_COMMENT_ANCHOR"
  }

  fun getSubmissions(stepIds: Set<Int>): List<StepikBasedSubmission> {
    val userId = account?.userInfo?.id ?: return emptyList()
    return withPageIteration { page ->
      hyperskillEndpoints.submissions(userId, stepIds.joinToString(separator = ","), page).executeAndExtractFromBody()
    }
      .onError { return emptyList() }
      .flatMap { it.submissions }
  }

  override fun getSubmissions(stepId: Int) = getSubmissions(setOf(stepId))

  override fun getSubmission(id: Int): Result<StepikBasedSubmission, String> {
    return withTokenRefreshIfFailed { hyperskillEndpoints.submission(id).executeAndExtractFirst(SubmissionsList::submissions) }
  }

  fun getUser(userId: Int): Result<User, String> {
    return hyperskillEndpoints.user(userId).executeAndExtractFirst(UsersList::users)
  }

  override fun getActiveAttempt(task: Task): Result<Attempt?, String> {
    return getAttempts(task.id).map { attempts -> attempts.firstOrNull { it.isActive && it.isRunning } }
  }

  fun getAttempts(stepId: Int): Result<List<Attempt>, String> {
    return withTokenRefreshIfFailed {
      val userId = account?.userInfo?.id
                   ?: return@withTokenRefreshIfFailed Err("Trying to get list of attempts for unauthorized user")
      val attempts = withPageIteration { page -> hyperskillEndpoints.attempts(stepId, userId, page).executeAndExtractFromBody() }
        .onError { return@withTokenRefreshIfFailed Err(it) }
        .flatMap { it.attempts }
      Ok(attempts)
    }
  }

  fun getNextLearningActivity(): Result<HyperskillLearningActivity?, String> {
    return withTokenRefreshIfFailed {
      hyperskillEndpoints.nextLearningActivity().executeAndExtractFromBody().map { it.activities.firstOrNull() }
    }
  }

  override fun getDataset(attempt: Attempt): Result<String, String> {
    return hyperskillEndpoints.dataset(attempt.id).executeParsingErrors().flatMap {
      val responseBody = it.body() ?: return@flatMap Err(EduCoreBundle.message("error.failed.to.parse.response"))
      Ok(responseBody.string())
    }
  }

  // Post requests:

  override fun postSubmission(submission: StepikBasedSubmission): Result<StepikBasedSubmission, String> {
    return withTokenRefreshIfFailed { hyperskillEndpoints.submission(submission).executeAndExtractFirst(SubmissionsList::submissions) }
  }

  fun completeTheoryStep(stepId: Int): Result<Unit, String> {
    return withTokenRefreshIfFailed { hyperskillEndpoints.completeTheoryStep(stepId).executeParsingErrors(true).map { } }
  }

  override fun postAttempt(task: Task): Result<Attempt, String> {
    return withTokenRefreshIfFailed { hyperskillEndpoints.attempt(Attempt(task.id)).executeAndExtractFirst(AttemptsList::attempts) }
  }

  fun getWebSocketConfiguration(): Result<WebSocketConfiguration, String> {
    return withTokenRefreshIfFailed { hyperskillEndpoints.websocket().executeAndExtractFromBody() }
  }

  fun sendFrontendEvents(events: List<HyperskillFrontendEvent>): Result<Any, HyperskillEventsSendError> {
    return sendEvents { hyperskillEndpoints.sendFrontendEvents(events) }
  }

  fun sendTimeSpentEvents(events: List<HyperskillTimeSpentEvent>): Result<Any, HyperskillEventsSendError> {
    return sendEvents { hyperskillEndpoints.sendTimeSpentEvents(events) }
  }

  private fun sendEvents(createCall: () -> Call<Any>): Result<Any, HyperskillEventsSendError> {
    val result = withTokenRefreshIfFailed {
      createCall().executeCall(omitErrors = true).flatMap { response ->
        // A rejection is told apart below. Parsing it as an error here would also log its body,
        // which lists a validation error for every event of the batch
        if (response.code() in HyperskillEventsSendError.REJECTION_CODES) Ok(response)
        else response.executeParsingErrors(omitErrors = true)
      }
    }

    return when (result) {
      is Err -> Err(HyperskillEventsSendError.Failed(result.error))
      is Ok -> {
        val response = result.value
        val code = response.code()
        if (code in HyperskillEventsSendError.REJECTION_CODES) {
          Err(HyperskillEventsSendError.Rejected(code, response.errorBody()?.string().orEmpty()))
        }
        else {
          Ok(response)
        }
      }
    }
  }

  private fun <T> Call<T>.executeAndExtractFromBody(): Result<T, String> {
    return executeParsingErrors(true).flatMap {
      val result = it.body()
      if (result == null) Err(it.message()) else Ok(result)
    }
  }

  fun connectToWebSocketWithTimeout(timeOutSec: Long, url: String, initialState: WebSocketConnectionState): WebSocketConnectionState {

    fun logEvent(eventName: String, state: WebSocketConnectionState, message: String) =
      LOG.debug("WS: new event. Event=$eventName, state=${state::class.java.simpleName}, message=${message}")

    val client = OkHttpClient()
    val latch = CountDownLatch(1)
    var state = initialState
    val socket = createWebSocket(client, url, object : WebSocketListener() {
      private fun handleEvent(eventName: String, webSocket: WebSocket, message: String) {
        logEvent(eventName, state, message)
        try {
          state = state.handleEvent(webSocket, message)
          if (state.isTerminal) {
            latch.countDown()
          }
        }
        catch (e: Exception) {
          LOG.error(e)
          latch.countDown()
        }
      }

      override fun onOpen(webSocket: WebSocket, response: Response) {
        handleEvent("open", webSocket, response.message)
      }

      override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        logEvent("failure", state, response?.message ?: "no message")
        latch.countDown()
      }

      override fun onMessage(webSocket: WebSocket, text: String) {
        handleEvent("message", webSocket, text)
      }

      override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
        logEvent("closure", state, reason)
        latch.countDown()
      }
    })

    latch.await(timeOutSec, TimeUnit.SECONDS)
    socket.close(1000, null)
    client.dispatcher.executorService.shutdown()
    return state
  }

  protected open fun createWebSocket(client: OkHttpClient, url: String, listener: WebSocketListener): WebSocket =
    client.newWebSocket(Request.Builder().url(url).build(), listener)

  private fun <T, R> Call<T>.executeAndExtractFirst(extractResult: T.() -> List<R>): Result<R, String> {
    return executeParsingErrors(true).flatMap {
      val result = it.body()?.extractResult()?.firstOrNull()
      if (result == null) Err(
        EduCoreBundle.message(
          "error.failed.to.post.solution.with.guide",
          EduNames.JBA,
          EduNames.FAILED_TO_POST_TO_JBA_URL
        )
      )
      else Ok(result)
    }
  }

  companion object {
    private val LOG: Logger = logger<HyperskillConnector>()

    /** The most `ids` the server takes in one request */
    private const val MAX_IDS_PER_REQUEST: Int = 100

    private const val PREMIUM: String = "premium"

    fun getInstance(): HyperskillConnector = service()

    /**
     * Create new tasks in lesson. Tasks get from stepSources
     */
    fun getTasks(course: Course, stepSources: List<HyperskillStepSource>, project: Project? = null): List<Task> {
      val hyperskillCourse = course as HyperskillCourse

      return stepSources.mapNotNull { step ->
        HyperskillTaskBuilder(course, step).build()
          ?.also { task ->
            hyperskillCourse.updateAdditionalFiles(step)
          }
      }
    }

    private fun HyperskillCourse.updateAdditionalFiles(stepSource: HyperskillStepSource) {
      val files = (stepSource.block?.options as? PyCharmStepOptions)?.hyperskill?.files ?: return
      additionalFiles = files.filter { taskFile ->
        taskFile.name !in additionalFiles.map { it.name }
      }
    }
  }
}
