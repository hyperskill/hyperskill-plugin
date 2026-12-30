package org.hyperskill.academy.learning.stepik.hyperskill.metrics

import com.intellij.ide.plugins.IdeaPluginDescriptorImpl
import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.openapi.application.ApplicationActivationListener
import com.intellij.openapi.extensions.PluginId
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.JDOMUtil
import com.intellij.openapi.wm.IdeFrame
import com.intellij.openapi.wm.StatusBar
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.ui.BalloonLayout
import com.intellij.util.xmlb.XmlSerializer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.future.asCompletableFuture
import kotlinx.coroutines.launch
import org.hyperskill.academy.learning.EduBrowser
import org.hyperskill.academy.learning.EduNames
import org.hyperskill.academy.learning.EduTestCase
import org.hyperskill.academy.learning.MockEduBrowser
import org.hyperskill.academy.learning.MockResponseFactory
import org.hyperskill.academy.learning.actions.NextTaskAction
import org.hyperskill.academy.learning.navigation.NavigationUtils
import org.hyperskill.academy.learning.newproject.ui.CourseDialogPlace
import org.hyperskill.academy.learning.authUtils.AuthorizationPlace
import org.hyperskill.academy.learning.courseFormat.CheckResult
import org.hyperskill.academy.learning.courseFormat.CheckStatus
import org.hyperskill.academy.learning.courseFormat.EduFormatNames.HYPERSKILL_PROBLEMS
import org.hyperskill.academy.learning.courseFormat.UncheckedReason
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.findTask
import org.hyperskill.academy.learning.pathWithoutPrams
import org.hyperskill.academy.learning.testAction
import org.hyperskill.academy.learning.stepik.hyperskill.api.*
import org.hyperskill.academy.learning.stepik.hyperskill.hyperskillCourse
import org.hyperskill.academy.learning.stepik.hyperskill.hyperskillCourseWithFiles
import org.hyperskill.academy.learning.stepik.hyperskill.logInFakeHyperskillUser
import org.hyperskill.academy.learning.stepik.hyperskill.logOutFakeHyperskillUser
import org.hyperskill.academy.learning.stepik.hyperskill.metrics.HyperskillMetricsService.Companion.getRoute
import org.hyperskill.academy.learning.Err
import org.hyperskill.academy.learning.courseFormat.ext.ValidationErrorMessage
import org.hyperskill.academy.learning.stepik.hyperskill.courseGeneration.HyperskillOpenProjectStageRequest
import org.hyperskill.academy.learning.stepik.hyperskill.courseGeneration.HyperskillOpenStepRequest
import java.util.logging.Level
import java.util.logging.LogRecord
import org.junit.Test
import java.awt.Rectangle
import java.net.HttpURLConnection.*
import java.nio.file.Paths
import java.util.*
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.JComponent
import kotlin.concurrent.thread

class HyperskillMetricsTest : EduTestCase() {
  private val metricsService: HyperskillMetricsService get() = HyperskillMetricsService.getInstance()
  private val mockConnector: MockHyperskillConnector get() = HyperskillConnector.getInstance() as MockHyperskillConnector

  // Events are sent only for a logged-in user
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
  fun `test current serialization format`() {
    createHyperskillCourse()

    val addedEvents = addViewEvents(listOf(findTask(0, 0), findTask(1, 0)))

    val firstStepId = 123
    metricsService.taskStarted(firstStepId)

    val secondStepId = 124
    metricsService.taskStarted(secondStepId)
    metricsService.taskStopped()

    serializeAndDeserializeBack()

    val deserializedEvents = metricsService.allFrontendEvents(emptyQueue = false)
    compareFrontendEvents(addedEvents, deserializedEvents)

    assertEquals(listOf(firstStepId, secondStepId), metricsService.allTimeSpentEvents(reset = false).map { it.step })
  }

  /**
   * This test is needed to make sure that original xml format can be deserialized properly
   * If xml format changes, please add a new test, do not simply modify this one
   *
   * [test current serialization format] checks if current format can be deserialized
   */
  @Test
  fun `test frontend events deserialization from xml`() {
    val stateFromFile = deserializeFromFile("hyperskill_events.xml")

    val expectedFrontendEvents = listOf(
      createHyperskillFrontendEvent("/projects/41/stages/214/implement", Date(111)),
      createHyperskillFrontendEvent("/learn/step/123", Date(222))
    )

    compareFrontendEvents(expectedFrontendEvents, stateFromFile.events)
  }

  @Test
  fun `test check event keeps its outcome, reason and duration after restart`() {
    createHyperskillCourse()
    val task = findTask(0, 0)

    metricsService.checkFinished(task, CheckResult.noTestsRun, 1500)
    metricsService.checkFinished(task, CheckResult(CheckStatus.Failed, "Wrong answer"), 2500)
    metricsService.checkFinished(task, CheckResult(CheckStatus.Unchecked, "Something went wrong"), null)

    serializeAndDeserializeBack()

    val events = metricsService.allFrontendEvents(emptyQueue = false)
    assertEquals(listOf(HyperskillFrontendEventType.CHECK), events.map { it.action }.distinct())
    assertEquals(listOf(task.getRoute()), events.map { it.route }.distinct())
    assertEquals(listOf("unchecked", "failed", "unchecked"), events.map { it.target })
    assertEquals(listOf(UncheckedReason.NO_TESTS_RUN.code, null, HyperskillMetricsService.UNKNOWN_REASON), events.map { it.context.reason })
    assertEquals(listOf(1500L, 2500L, null), events.map { it.context.durationMs })
  }

  @Test
  fun `test check event is sent with its outcome and reason`() {
    createHyperskillCourse()
    metricsService.checkFinished(findTask(0, 0), CheckResult.noTestsRun, 1500)

    val json = HyperskillConnector.getInstance().objectMapper.writeValueAsString(metricsService.allFrontendEvents(emptyQueue = false).single())

    assertTrue(json, json.contains("\"action\":\"check\""))
    assertTrue(json, json.contains("\"target\":\"unchecked\""))
    assertTrue(json, json.contains("\"reason\":\"no_tests_run\""))
    assertTrue(json, json.contains("\"duration_ms\":1500"))
  }

  @Test
  fun `test view event is sent without the fields of a check event`() {
    createHyperskillCourse()
    addViewEvents(listOf(findTask(0, 0)))

    val json = HyperskillConnector.getInstance().objectMapper.writeValueAsString(metricsService.allFrontendEvents(emptyQueue = false).single())

    // The server rejects `null` in the fields it stores as text
    assertFalse(json, json.contains("\"target\""))
    assertFalse(json, json.contains("\"reason\""))
    assertFalse(json, json.contains("\"duration_ms\""))
    assertFalse(json, json.contains("\"sdk\""))
    assertFalse(json, json.contains("\"sdk_version\""))
  }

  @Test
  fun `test going on from a task is recorded with the status the task was left with`() {
    createHyperskillCourse()
    val solved = findTask(0, 0).apply { status = CheckStatus.Solved }
    val skipped = findTask(1, 0)

    metricsService.nextClicked(solved)
    metricsService.nextClicked(skipped, HyperskillMetricsService.ASSISTANT_SOURCE)
    serializeAndDeserializeBack()

    val events = metricsService.allFrontendEvents(emptyQueue = false)
    assertEquals(listOf(HyperskillFrontendEventType.NEXT), events.map { it.action }.distinct())
    assertEquals(listOf(solved.getRoute(), skipped.getRoute()), events.map { it.route })
    assertEquals(listOf("solved", "unchecked"), events.map { it.target })
    assertEquals(listOf(null, "assistant"), events.map { it.context.source })
    assertTrue(HyperskillConnector.getInstance().objectMapper.writeValueAsString(events.first()).contains("\"action\":\"next\""))
  }

  @Test
  fun `test the Next button records the task it leaves`() {
    createHyperskillCourse()
    // Next of an unsolved stage is disabled
    val stage = findTask(0, 0).apply { status = CheckStatus.Solved }
    NavigationUtils.navigateToTask(project, stage)
    metricsService.allFrontendEvents(emptyQueue = true)

    testAction(NextTaskAction.ACTION_ID)

    val event = metricsService.allFrontendEvents(emptyQueue = false).single()
    assertEquals(HyperskillFrontendEventType.NEXT, event.action)
    assertEquals(stage.getRoute(), event.route)
    assertEquals("solved", event.target)
  }

  @Test
  fun `test the end of the setup of a new project is recorded with what is wrong with it`() {
    createHyperskillCourse()
    val course = findTask(0, 0).course as HyperskillCourse
    val noSdk = CheckResult(CheckStatus.Unchecked, "No SDK", uncheckedReason = UncheckedReason.NO_SDK)

    metricsService.projectSetupFinished(course, null, 60_000)
    metricsService.projectSetupFinished(course, noSdk, 2_000)
    metricsService.projectSetupFinished(course, CheckResult(CheckStatus.Unchecked, "Something went wrong"), 3_000)

    val events = metricsService.allFrontendEvents(emptyQueue = false)
    assertEquals(listOf(HyperskillFrontendEventType.PROJECT_SETUP), events.map { it.action }.distinct())
    assertEquals(listOf("/projects/${course.hyperskillProject!!.id}"), events.map { it.route }.distinct())
    assertEquals(listOf("ready", "failed", "failed"), events.map { it.target })
    assertEquals(listOf(null, "no_sdk", HyperskillMetricsService.UNKNOWN_REASON), events.map { it.context.reason })
    assertEquals(listOf(60_000L, 2_000L, 3_000L), events.map { it.context.durationMs })
    val json = HyperskillConnector.getInstance().objectMapper.writeValueAsString(events[1])
    assertTrue(json, json.contains("\"action\":\"project_setup\""))
    assertFalse("The message can contain paths: $json", json.contains("No SDK"))
  }

  @Test
  fun `test a project is ready once the IDE has set it up`() {
    createHyperskillCourse()
    val course = findTask(0, 0).course as HyperskillCourse

    val startedAt = System.currentTimeMillis() - 5_000
    val report = CoroutineScope(Dispatchers.Default).launch { ProjectSetupReport.awaitAndReport(project, course, startedAt) }
    PlatformTestUtil.waitForFuture(report.asCompletableFuture())

    val event = metricsService.allFrontendEvents(emptyQueue = false).single { it.action == HyperskillFrontendEventType.PROJECT_SETUP }
    assertEquals("ready", event.target)
    assertNull(event.context.reason)
    assertTrue("${event.context.durationMs}", event.context.durationMs!! >= 5_000)
  }

  @Test
  fun `test open in IDE events carry the route, outcome and reason`() {
    metricsService.openInIdeFinished(HyperskillOpenProjectStageRequest(41, 214), OpenInIdeOutcome.OPENED, null, 3000)
    metricsService.openInIdeFinished(HyperskillOpenProjectStageRequest(41, null), OpenInIdeOutcome.CANCELED, null, 500)
    metricsService.openInIdeFinished(
      HyperskillOpenStepRequest(123, "kotlin"),
      OpenInIdeOutcome.FAILED,
      OpenInIdeOutcome.failureReason(Err(ValidationErrorMessage("Failed to load C:\\Users\\learner\\project"))),
      700
    )

    serializeAndDeserializeBack()

    val events = metricsService.allFrontendEvents(emptyQueue = false)
    assertEquals(listOf(HyperskillFrontendEventType.OPEN_IN_IDE), events.map { it.action }.distinct())
    assertEquals(listOf("/projects/41/stages/214/implement", "/projects/41", "/learn/step/123"), events.map { it.route })
    assertEquals(listOf("opened", "canceled", "failed"), events.map { it.target })
    // Only the kind of the failure: its message may contain the learner's paths
    assertEquals(listOf(null, null, "error"), events.map { it.context.reason })
    assertEquals(listOf(3000L, 500L, 700L), events.map { it.context.durationMs })
  }

  @Test
  fun `test error thrown by the plugin is recorded once with its class and place`() {
    val handler = HyperskillErrorEventsHandler()

    repeat(2) { handler.publish(errorRecord(failInPlugin())) }

    val event = metricsService.allFrontendEvents(emptyQueue = false).single()
    assertEquals(HyperskillFrontendEventType.ERROR, event.action)
    assertEquals(HyperskillMetricsService.IDE_ROUTE, event.route)
    assertEquals(IllegalStateException::class.java.name, event.target)
    assertTrue(event.context.location!!, event.context.location!!.startsWith("${HyperskillMetricsTest::class.java.name}.failInPlugin:"))

    val json = HyperskillConnector.getInstance().objectMapper.writeValueAsString(event)
    assertFalse("The exception's message must not be sent: $json", json.contains(SECRET_MESSAGE))
  }

  @Test
  fun `test error is recorded with the innermost cause that passed through the plugin`() {
    val wrapped = RuntimeException("Wrapper", failInPlugin())

    HyperskillErrorEventsHandler().publish(errorRecord(wrapped))

    assertEquals(IllegalStateException::class.java.name, metricsService.allFrontendEvents(emptyQueue = false).single().target)
  }

  @Test
  fun `test error without the plugin's code and messages below error level are not recorded`() {
    val foreignError = IllegalStateException("Not ours").apply {
      stackTrace = arrayOf(StackTraceElement("com.intellij.Foo", "bar", "Foo.kt", 1))
    }
    val handler = HyperskillErrorEventsHandler()

    handler.publish(errorRecord(foreignError))
    handler.publish(LogRecord(Level.WARNING, "Warning").apply { thrown = failInPlugin() })
    handler.publish(LogRecord(Level.SEVERE, "No exception"))

    assertEmpty(metricsService.allFrontendEvents(emptyQueue = false))
  }

  @Test
  fun `test errors of one session are capped`() {
    repeat(HyperskillMetricsService.MAX_ERROR_EVENTS_PER_SESSION + 5) {
      metricsService.errorThrown("java.lang.IllegalStateException", "org.hyperskill.academy.Foo.bar:$it")
    }

    assertEquals(HyperskillMetricsService.MAX_ERROR_EVENTS_PER_SESSION, metricsService.allFrontendEvents(emptyQueue = false).size)
  }

  @Test
  fun `test SDK install events carry the outcome, the SDK and its version`() {
    val course = hyperskillCourse(projectId = 41) {}

    SdkInstallReport(course, SdkInstallReport.JDK, "17").installed()
    SdkInstallReport(null, SdkInstallReport.PYTHON, "3.12.10").failed(SdkInstallReport.INSTALL_FAILED)
    SdkInstallReport(course, SdkInstallReport.JDK, "21").canceled()

    serializeAndDeserializeBack()

    val events = metricsService.allFrontendEvents(emptyQueue = false)
    assertEquals(listOf(HyperskillFrontendEventType.SDK_INSTALL), events.map { it.action }.distinct())
    assertEquals(listOf("/projects/41", HyperskillMetricsService.IDE_ROUTE, "/projects/41"), events.map { it.route })
    assertEquals(listOf("installed", "failed", "canceled"), events.map { it.target })
    assertEquals(listOf("jdk", "python", "jdk"), events.map { it.context.sdk })
    assertEquals(listOf("17", "3.12.10", "21"), events.map { it.context.sdkVersion })
    assertEquals(listOf(null, "install_failed", null), events.map { it.context.reason })
    assertTrue(events.all { it.context.durationMs != null })
  }

  @Test
  fun `test only the first outcome of an SDK install is recorded`() {
    val report = SdkInstallReport(null, SdkInstallReport.JDK, "17")

    // The failure is reported where its cause is known, the caller only sees that there is no JDK
    report.failed(SdkInstallReport.NOT_OFFERED)
    report.failed(SdkInstallReport.REGISTER_FAILED)
    report.installed()

    val event = metricsService.allFrontendEvents(emptyQueue = false).single()
    assertEquals("failed", event.target)
    assertEquals(SdkInstallReport.NOT_OFFERED, event.context.reason)
  }

  @Test
  fun `test SDK install event is sent with the SDK and its version`() {
    SdkInstallReport(null, SdkInstallReport.JDK, "17").failed(SdkInstallReport.DOWNLOAD_FAILED)

    val json = HyperskillConnector.getInstance().objectMapper.writeValueAsString(metricsService.allFrontendEvents(emptyQueue = false).single())

    assertTrue(json, json.contains("\"action\":\"sdk_install\""))
    assertTrue(json, json.contains("\"target\":\"failed\""))
    assertTrue(json, json.contains("\"sdk\":\"jdk\""))
    assertTrue(json, json.contains("\"sdk_version\":\"17\""))
    assertTrue(json, json.contains("\"reason\":\"download_failed\""))
  }

  @Test
  fun `test login from the IDE is recorded with its place and attempts`() {
    logOutFakeHyperskillUser()
    val connector = HyperskillConnector.getInstance()

    // The first try was abandoned in the browser, the second one succeeded
    connector.doAuthorize(authorizationPlace = AuthorizationPlace.START_COURSE_DIALOG)
    connector.doAuthorize(authorizationPlace = AuthorizationPlace.WIDGET)
    logInFakeHyperskillUser()

    val event = metricsService.allFrontendEvents(emptyQueue = false).single()
    assertEquals(HyperskillFrontendEventType.LOGIN, event.action)
    assertEquals(HyperskillMetricsService.IDE_ROUTE, event.route)
    assertEquals("widget", event.target)
    assertEquals(2, event.context.attempts)
    assertNotNull(event.context.durationMs)

    val json = HyperskillConnector.getInstance().objectMapper.writeValueAsString(event)
    assertTrue(json, json.contains("\"action\":\"login\""))
    assertTrue(json, json.contains("\"attempts\":2"))
  }

  @Test
  fun `test sign up from the course dialog is recorded as a login with its mark`() {
    logOutFakeHyperskillUser()
    val connector = HyperskillConnector.getInstance()

    connector.doSignUp(authorizationPlace = AuthorizationPlace.START_COURSE_DIALOG)
    logInFakeHyperskillUser()

    val event = metricsService.allFrontendEvents(emptyQueue = false).single()
    assertEquals(HyperskillFrontendEventType.LOGIN, event.action)
    assertEquals("start_course_dialog", event.target)
    assertEquals(true, event.context.signUp)
    val json = connector.objectMapper.writeValueAsString(event)
    assertTrue(json, json.contains("\"sign_up\":true"))
    // The website tells it apart by the page it was sent to
    assertTrue((EduBrowser.getInstance() as MockEduBrowser).lastVisitedUrl!!.contains("utm_content=signup"))
  }

  @Test
  fun `test login leaves out the sign up mark`() {
    logOutFakeHyperskillUser()
    val connector = HyperskillConnector.getInstance()

    connector.doSignUp(authorizationPlace = AuthorizationPlace.START_COURSE_DIALOG)
    // The learner came back and said they had an account after all
    connector.doAuthorize(authorizationPlace = AuthorizationPlace.START_COURSE_DIALOG)
    logInFakeHyperskillUser()

    val event = metricsService.allFrontendEvents(emptyQueue = false).single()
    assertNull(event.context.signUp)
    assertEquals(2, event.context.attempts)
    assertFalse(connector.objectMapper.writeValueAsString(event).contains("sign_up"))
    assertTrue((EduBrowser.getInstance() as MockEduBrowser).lastVisitedUrl!!.contains("utm_content=login"))
  }

  @Test
  fun `test course dialog opening is recorded with what opened it`() {
    metricsService.courseDialogOpened(CourseDialogPlace.GREETING)

    val event = metricsService.allFrontendEvents(emptyQueue = false).single()
    assertEquals(HyperskillFrontendEventType.COURSE_DIALOG, event.action)
    assertEquals(HyperskillMetricsService.IDE_ROUTE, event.route)
    assertEquals("greeting", event.target)
    assertTrue(HyperskillConnector.getInstance().objectMapper.writeValueAsString(event).contains("\"action\":\"course_dialog\""))
  }

  @Test
  fun `test assistant events are recorded with the page of the task and what happened`() {
    createHyperskillCourse()
    val stage = findTask(0, 1)
    val problem = findTask(1, 0)

    metricsService.assistantUsed(stage, "reply", reply = "hint", hintLevel = 2, agent = "claude", durationMs = 1800)
    metricsService.assistantUsed(problem, "held_back", reply = "walkthrough", agent = "codex", reason = "gives_away")
    metricsService.assistantUsed(null, "opened", source = "first_start")
    serializeAndDeserializeBack()

    val events = metricsService.allFrontendEvents(emptyQueue = false)
    assertEquals(listOf(HyperskillFrontendEventType.ASSISTANT), events.map { it.action }.distinct())
    assertEquals(listOf(stage.getRoute(), "/learn/step/4", HyperskillMetricsService.IDE_ROUTE), events.map { it.route })
    assertEquals(listOf("reply", "held_back", "opened"), events.map { it.target })
    assertEquals(listOf("hint", "walkthrough", null), events.map { it.context.reply })
    assertEquals(listOf(2, null, null), events.map { it.context.hintLevel })
    assertEquals(listOf("claude", "codex", null), events.map { it.context.agent })
    assertEquals(listOf(null, "gives_away", null), events.map { it.context.reason })
    assertEquals(listOf(1800L, null, null), events.map { it.context.durationMs })
    assertEquals(listOf(null, null, "first_start"), events.map { it.context.source })

    val mapper = HyperskillConnector.getInstance().objectMapper
    val hint = mapper.writeValueAsString(events[0])
    for (field in listOf("\"action\":\"assistant\"", "\"target\":\"reply\"", "\"reply\":\"hint\"", "\"hint_level\":2")) {
      assertTrue(hint, hint.contains(field))
    }
    for (field in listOf("\"agent\":\"claude\"", "\"duration_ms\":1800")) {
      assertTrue(hint, hint.contains(field))
    }
    // The server rejects `null` in the fields it stores as text
    val opened = mapper.writeValueAsString(events[2])
    for (field in listOf("\"reply\"", "\"hint_level\"", "\"agent\"", "\"reason\"")) {
      assertFalse(opened, opened.contains(field))
    }
  }

  @Test
  fun `test account loaded without a login is not recorded`() {
    logOutFakeHyperskillUser()

    // As the IDE does at startup with the saved account
    logInFakeHyperskillUser()

    assertEmpty(metricsService.allFrontendEvents(emptyQueue = false))
  }

  @Test
  fun `test login started before a logout is still recorded`() {
    logOutFakeHyperskillUser()
    HyperskillConnector.getInstance().doAuthorize(authorizationPlace = AuthorizationPlace.SETTINGS)

    // A logout sets and clears the connector's place of authorization
    HyperskillConnector.getInstance().doLogout(AuthorizationPlace.WIDGET)
    logInFakeHyperskillUser()

    val event = metricsService.allFrontendEvents(emptyQueue = false).single()
    assertEquals("settings", event.target)
    assertEquals(1, event.context.attempts)
  }

  private fun failInPlugin(): Throwable = IllegalStateException(SECRET_MESSAGE)

  private fun errorRecord(throwable: Throwable): LogRecord = LogRecord(Level.SEVERE, "Error").apply { thrown = throwable }

  @Test
  fun `test time spent events deserialization from xml`() {
    val stateFromFile = deserializeFromFile("hyperskill_time_spent_events.xml")
    assertEquals(mapOf(123 to 40.0, 124 to 20.5), stateFromFile.timeSpentEvents)
  }

  @Test
  fun `test time spent events switching between tasks`() {
    createHyperskillCourse()
    val id1 = findTask(0, 0).id
    val id2 = findTask(0, 1).id

    metricsService.taskStarted(id1)
    metricsService.taskStarted(id2)
    metricsService.taskStopped()

    metricsService.allTimeSpentEvents(reset = false).find { it.step == id1 } ?: error("No time spent event for $id1")
  }

  @Test
  fun `test no time spent events for solved task`() {
    createHyperskillCourse()
    val task1 = findTask(0, 1)
    task1.status = CheckStatus.Solved

    metricsService.taskStarted(task1)
    metricsService.taskStopped()

    assertNull(metricsService.allTimeSpentEvents(reset = false).find { it.step == task1.id })
  }

  @Test
  fun `test time spent events with frame activation`() {
    createHyperskillCourse()
    val id = findTask(0, 0).id
    // The listener is called directly: publishing the fake frame on the app-wide `ApplicationActivationListener.TOPIC`
    // would also reach platform listeners that expect a real frame. On Windows, `AppIcon` subscribes one that casts
    // the frame to `ProjectFrameHelper` as soon as any earlier test in the JVM has called `AppIcon.getInstance()`.
    // The registration on the topic is checked by `test frame activation listener is registered`
    val activationListener = HyperskillMetricsApplicationActivationListener()
    val frame = MockIdeFrame()

    // start solving a task
    val file = findFileInTask(0, 0, "src/Task.kt")
    myFixture.openFileInEditor(file)
    metricsService.taskStarted(id)

    // mock leaving the IDE -> stopping work on the task, time spent event must have appeared
    activationListener.applicationDeactivated(frame)
    val timeSpentEvent = metricsService.allTimeSpentEvents(reset = false).find { it.step == id } ?: error("No time spent event for $id")
    val oldDuration = timeSpentEvent.duration

    // mock return to the IDE -> wait for some time -> stop working on the task
    activationListener.applicationActivated(frame)
    metricsService.taskStopped()

    // since we worked on the task more, time spent duration must have been increased
    val newTimeSpentEvent = metricsService.allTimeSpentEvents(reset = false).find { it.step == id } ?: error("No time spent event for $id")
    assertTrue(newTimeSpentEvent.duration > oldDuration)
  }

  @Test
  fun `test frame activation listener is registered`() {
    val plugin = PluginManagerCore.getPlugin(PluginId.getId(EduNames.PLUGIN_ID)) as? IdeaPluginDescriptorImpl
                 ?: error("No Hyperskill plugin descriptor")
    val registered = plugin.appContainerDescriptor.listeners.any {
      it.listenerClassName == HyperskillMetricsApplicationActivationListener::class.java.name &&
      it.topicClassName == ApplicationActivationListener::class.java.name
    }
    assertTrue("${HyperskillMetricsApplicationActivationListener::class.java.simpleName} must listen to ApplicationActivationListener.TOPIC", registered)
  }

  @Test
  fun `test frontend events serialization limit respected`() {
    createHyperskillCourse()

    val addedFrontendEvents = addViewEvents(List(HyperskillMetricsService.FRONTEND_EVENTS_LIMIT + 1) { findTask(0, 0) })
    assertEquals(HyperskillMetricsService.FRONTEND_EVENTS_LIMIT + 1, addedFrontendEvents.size)

    serializeAndDeserializeBack()

    val deserializedFrontendEvents = metricsService.allFrontendEvents(emptyQueue = false)
    compareFrontendEvents(addedFrontendEvents.subList(0, HyperskillMetricsService.FRONTEND_EVENTS_LIMIT), deserializedFrontendEvents)
  }

  @Test
  fun `test all frontend events sent`() {
    createHyperskillCourse()

    addViewEvents(listOf(findTask(0, 0), findTask(1, 0)))

    mockConnector.withResponseHandler(testRootDisposable) { request, _ ->
      MockResponseFactory.fromString(
        when (request.pathWithoutPrams) {
          "/api/frontend-events" -> """{"$FRONTEND_EVENTS":[]}"""
          else -> return@withResponseHandler null
        }
      )
    }

    HyperskillMetricsScheduler.sendFrontendEvents()

    val pendingFrontendEvents = metricsService.allFrontendEvents(false)
    assertEmpty(pendingFrontendEvents)
  }

  @Test
  fun `test all time spent events sent`() {
    createHyperskillCourse()

    metricsService.taskStarted(1)
    metricsService.taskStopped()

    mockConnector.withResponseHandler(testRootDisposable) { request, _ ->
      MockResponseFactory.fromString(
        when (request.pathWithoutPrams) {
          "/api/time-spent-events" -> """{"$TIME_SPENT_EVENTS":[]}"""
          else -> return@withResponseHandler null
        }
      )
    }

    HyperskillMetricsScheduler.sendTimeSpentEvents()

    val pendingEvents = metricsService.allTimeSpentEvents(reset = false)
    assertEmpty(pendingEvents)
  }

  @Test
  fun `test no frontend events sent`() {
    createHyperskillCourse()

    val viewEvents = addViewEvents(listOf(findTask(0, 0), findTask(1, 0)))
    HyperskillMetricsScheduler.sendFrontendEvents()

    val pendingFrontendEvents = metricsService.allFrontendEvents(false)
    compareFrontendEvents(viewEvents, pendingFrontendEvents)
  }

  @Test
  fun `test no time spent events sent`() {
    createHyperskillCourse()
    metricsService.taskStarted(1)
    metricsService.taskStopped()

    HyperskillMetricsScheduler.sendFrontendEvents()

    val pendingEvents = metricsService.allTimeSpentEvents(reset = false)
    assertNotNull(pendingEvents.find { it.step == 1 })
  }

  @Test
  fun `test frontend events sent in chunks`() {
    createHyperskillCourse()

    val eventsCount = 5000

    val expectedChunks = eventsCount / HyperskillMetricsScheduler.EVENTS_PER_REQUEST +
                         (if (eventsCount % HyperskillMetricsScheduler.EVENTS_PER_REQUEST == 0) 0 else 1)

    var chunksCount = 0
    addViewEvents(List(eventsCount) { findTask(0, 0) })

    mockConnector.withResponseHandler(testRootDisposable) { request, _ ->
      MockResponseFactory.fromString(
        when (request.pathWithoutPrams) {
          "/api/frontend-events" -> {
            chunksCount++
            """{"$FRONTEND_EVENTS":[]}"""
          }

          else -> return@withResponseHandler null
        }
      )
    }

    HyperskillMetricsScheduler.sendFrontendEvents()
    assertEquals(expectedChunks, chunksCount)

    val pendingFrontendEvents = metricsService.allFrontendEvents(false)
    assertEmpty(pendingFrontendEvents)
  }

  @Test
  fun `test pending frontend events limit respected`() {
    createHyperskillCourse()

    val addedFrontendEvents = addViewEvents(List(HyperskillMetricsService.FRONTEND_EVENTS_LIMIT + 1) { findTask(0, 0) })
    HyperskillMetricsScheduler.sendFrontendEvents()

    val pendingFrontendEvents = metricsService.allFrontendEvents(false)
    compareFrontendEvents(addedFrontendEvents.subList(0, HyperskillMetricsService.FRONTEND_EVENTS_LIMIT), pendingFrontendEvents)
  }

  @Test
  fun `test no events sent for corrupted task with id = 0`() {
    val course = hyperskillCourseWithFiles {
      frameworkLesson("lesson1") {
        eduTask("task0", stepId = 0) {
          taskFile("src/Task.kt", "stage corrupted")
          taskFile("test/Tests1.kt", "stage corrupted test")
        }
        eduTask("task1", stepId = 1) {
          taskFile("src/Task.kt", "regular stage")
          taskFile("test/Tests1.kt", "stage regular test")
        }
      }
    }
    val task0 = course.findTask("lesson1", "task0")
    val task1 = course.findTask("lesson1", "task1")
    metricsService.viewEvent(task0)
    metricsService.viewEvent(task1)
    metricsService.taskStopped()

    val pendingTimeEvents = metricsService.allTimeSpentEvents(reset = false)
    assertNull(pendingTimeEvents.find { it.step == 0 })

    val pendingFrontendEvents = metricsService.allFrontendEvents(emptyQueue = false)
    assertNull(pendingFrontendEvents.find { it.route == task0.getRoute() })
  }

  @Test
  fun `test frontend events rejected by server are dropped`() {
    createHyperskillCourse()
    addViewEvents(listOf(findTask(0, 0), findTask(1, 0)))
    respondToEvents(FRONTEND_EVENTS_PATH, AtomicInteger(HTTP_BAD_REQUEST))

    HyperskillMetricsScheduler.sendFrontendEvents()

    assertEmpty(metricsService.allFrontendEvents(emptyQueue = false))
  }

  @Test
  fun `test frontend events kept when server may accept them later`() {
    createHyperskillCourse()
    val viewEvents = addViewEvents(listOf(findTask(0, 0), findTask(1, 0)))
    val responseCode = AtomicInteger()
    respondToEvents(FRONTEND_EVENTS_PATH, responseCode)

    for (code in listOf(HTTP_UNAUTHORIZED, HTTP_FORBIDDEN, HTTP_TOO_MANY_REQUESTS, HTTP_INTERNAL_ERROR, HTTP_UNAVAILABLE)) {
      responseCode.set(code)
      HyperskillMetricsScheduler.sendFrontendEvents()
      compareFrontendEvents(viewEvents, metricsService.allFrontendEvents(emptyQueue = false))
    }
  }

  @Test
  fun `test time spent events rejected by server are dropped`() {
    metricsService.taskStarted(1)
    metricsService.taskStopped()
    respondToEvents(TIME_SPENT_EVENTS_PATH, AtomicInteger(HTTP_BAD_REQUEST))

    HyperskillMetricsScheduler.sendTimeSpentEvents()

    assertEmpty(metricsService.allTimeSpentEvents(reset = false))
  }

  @Test
  fun `test time spent events kept after server error`() {
    metricsService.taskStarted(1)
    metricsService.taskStopped()
    respondToEvents(TIME_SPENT_EVENTS_PATH, AtomicInteger(HTTP_INTERNAL_ERROR))

    HyperskillMetricsScheduler.sendTimeSpentEvents()

    assertEquals(listOf(1), metricsService.allTimeSpentEvents(reset = false).map { it.step })
  }

  @Test
  fun `test saved events without action or route are dropped`() {
    metricsService.loadState(deserializeFromFile("hyperskill_events_without_action_or_route.xml"))

    val loadedEvents = metricsService.allFrontendEvents(emptyQueue = false)
    compareFrontendEvents(listOf(createHyperskillFrontendEvent("/learn/step/123", Date(222))), loadedEvents)
  }

  @Test
  fun `test overlapping reads take every event once`() {
    createHyperskillCourse()
    val task = findTask(0, 0)
    val eventsCount = 20_000

    val writerDone = AtomicBoolean(false)
    val writer = thread {
      repeat(eventsCount) { metricsService.doAddViewEvent(task) }
      writerDone.set(true)
    }
    val takenEvents = ConcurrentLinkedQueue<HyperskillFrontendEvent>()
    val readers = List(4) {
      thread {
        while (!writerDone.get() || metricsService.allFrontendEvents(emptyQueue = false).isNotEmpty()) {
          // Reading without taking is what saving the state does
          metricsService.allFrontendEvents(emptyQueue = false)
          takenEvents += metricsService.allFrontendEvents(emptyQueue = true)
        }
      }
    }
    writer.join()
    readers.forEach { it.join() }

    assertEquals(eventsCount, takenEvents.size)
    val distinctEvents = Collections.newSetFromMap(IdentityHashMap<HyperskillFrontendEvent, Boolean>()).apply { addAll(takenEvents) }
    assertEquals(eventsCount, distinctEvents.size)
    assertTrue(takenEvents.all { it.hasActionAndRoute() })
  }

  @Test
  fun `test only loading this plugin starts sending events`() {
    val scheduler = HyperskillMetricsScheduler()
    val otherPlugin = PluginManagerCore.getPlugin(PluginManagerCore.CORE_ID) ?: error("No platform plugin descriptor")
    val thisPlugin = PluginManagerCore.getPlugin(PluginId.getId(EduNames.PLUGIN_ID)) ?: error("No Hyperskill plugin descriptor")

    scheduler.pluginLoaded(otherPlugin)
    assertFalse(metricsService.isSendingStarted)

    scheduler.pluginLoaded(thisPlugin)
    assertTrue(metricsService.isSendingStarted)
    assertFalse("Sending must start only once", metricsService.markSendingStarted())
  }

  private fun respondToEvents(path: String, responseCode: AtomicInteger) {
    mockConnector.withResponseHandler(testRootDisposable) { request, _ ->
      if (request.pathWithoutPrams == path) MockResponseFactory.fromString("[]", responseCode.get()) else null
    }
  }

  private fun createHyperskillCourse() = hyperskillCourseWithFiles {
    frameworkLesson("lesson1") {
      eduTask("task1", stepId = 1) {
        taskFile("src/Task.kt", "stage 1")
        taskFile("test/Tests1.kt", "stage 1 test")
      }
      eduTask("task2", stepId = 2) {
        taskFile("src/Task.kt", "stage 2")
        taskFile("test/Tests2.kt", "stage 2 test")
      }
    }

    lesson(HYPERSKILL_PROBLEMS) {
      codeTask(stepId = 4) {
        taskFile("task.txt", "file text")
      }
    }
  }

  private fun compareFrontendEvents(expectedEvents: List<HyperskillFrontendEvent>, actualEvents: List<HyperskillFrontendEvent>) {
    assertEquals(expectedEvents.size, actualEvents.size)
    actualEvents.forEachIndexed { index, actualEvent ->
      val expectedEvent = expectedEvents[index]

      assertEquals(expectedEvent.route, actualEvent.route)
      assertEquals(expectedEvent.action, actualEvent.action)
      assertEquals(expectedEvent.clientTime, actualEvent.clientTime)
    }
  }

  private fun serializeAndDeserializeBack() {
    val serialized = XmlSerializer.serialize(metricsService.state)
    metricsService.allFrontendEvents(emptyQueue = true)
    metricsService.loadState(XmlSerializer.deserialize(serialized, HyperskillMetricsService.State::class.java))
  }

  private fun addViewEvents(tasks: List<Task>): List<HyperskillFrontendEvent> {
    tasks.forEach { metricsService.doAddViewEvent(it) }
    return metricsService.allFrontendEvents(emptyQueue = false)
  }

  private fun createHyperskillFrontendEvent(
    eventRoute: String,
    eventTime: Date,
    eventAction: HyperskillFrontendEventType = HyperskillFrontendEventType.VIEW
  ): HyperskillFrontendEvent {
    return HyperskillFrontendEvent().apply {
      route = eventRoute
      action = eventAction
      clientTime = eventTime
    }
  }

  private fun deserializeFromFile(name: String): HyperskillMetricsService.State {
    val filePath = Paths.get(testDataPath).resolve(name)
    return XmlSerializer.deserialize(JDOMUtil.load(filePath), HyperskillMetricsService.State::class.java)
  }

  private inner class MockIdeFrame : IdeFrame {
    private fun notImplemented(): Nothing = error("Not Implemented")

    override fun getStatusBar(): StatusBar? = null

    override fun suggestChildFrameBounds(): Rectangle = notImplemented()

    override fun getProject(): Project? = myFixture.project

    override fun setFrameTitle(title: String?): Unit = notImplemented()

    override fun getComponent(): JComponent = notImplemented()

    override fun getBalloonLayout(): BalloonLayout = notImplemented()
  }

  override fun getTestDataPath(): String = "testData/stepik/hyperskill/metrics"

  companion object {
    private const val FRONTEND_EVENTS_PATH = "/api/frontend-events"
    private const val TIME_SPENT_EVENTS_PATH = "/api/time-spent-events"
    private const val HTTP_TOO_MANY_REQUESTS = 429

    // Looks like what an exception's message may contain and must never leave the IDE
    private const val SECRET_MESSAGE = "C:\\Users\\learner\\Main.kt: val password = 42"
  }
}