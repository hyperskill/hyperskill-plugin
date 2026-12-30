package org.hyperskill.academy.learning.stepik.hyperskill.metrics

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.*
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.diagnostic.logger
import com.intellij.util.xmlb.annotations.XCollection
import org.hyperskill.academy.learning.EduTestAware
import org.hyperskill.academy.learning.authUtils.AuthorizationPlace
import org.hyperskill.academy.learning.courseFormat.CheckResult
import org.hyperskill.academy.learning.courseFormat.CheckStatus
import org.hyperskill.academy.learning.courseFormat.Course
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.newproject.ui.CourseDialogPlace
import org.hyperskill.academy.learning.projectView.CourseViewUtils.isSolved
import org.hyperskill.academy.learning.stepik.hyperskill.courseGeneration.HyperskillOpenProjectStageRequest
import org.hyperskill.academy.learning.stepik.hyperskill.courseGeneration.HyperskillOpenRequest
import org.hyperskill.academy.learning.stepik.hyperskill.courseGeneration.HyperskillOpenStepRequest
import org.hyperskill.academy.learning.stepik.hyperskill.api.CourseChoiceOutcome
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillFrontendEvent
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillFrontendEventType
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillTimeSpentEvent
import org.jetbrains.annotations.TestOnly
import org.jetbrains.annotations.VisibleForTesting
import java.util.*
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.DoubleAdder
import kotlin.math.min

@State(name = "HsMetrics", storages = [Storage("hyperskill.xml", roamingType = RoamingType.DISABLED)])
open class HyperskillMetricsService : PersistentStateComponent<HyperskillMetricsService.State>, Disposable, EduTestAware {
  private val frontendEvents: Deque<HyperskillFrontendEvent> = ConcurrentLinkedDeque()
  private val timeSpentEvents: MutableMap<Int, DoubleAdder> = mutableMapOf()
  private var taskInProgress: Pair<Int, Long>? = null
  private val sendingStarted = AtomicBoolean(false)
  private val reportedErrors = HashSet<String>()

  private val lock = Object()

  fun viewEvent(task: Task?) {
    task?.course as? HyperskillCourse ?: return

    doAddViewEvent(task)
    taskStarted(task)
  }

  fun taskStarted(task: Task) {
    if (task.isSolved) {
      return
    }
    val id = task.id
    taskStarted(id)
  }

  @VisibleForTesting
  fun taskStarted(id: Int) {
    synchronized(lock) {

      // Stop tracking of previous task
      taskStopped()

      // There is no need to course task with corrupted 0 id
      if (id != 0) {
        taskInProgress = id to System.currentTimeMillis()
      }
    }
  }

  fun taskStopped() {
    synchronized(lock) {
      val (id, start) = taskInProgress ?: return
      val duration = toDuration(start)
      timeSpentEvents.computeIfAbsent(id) { DoubleAdder() }.add(duration)

      taskInProgress = null
    }
  }

  protected open fun toDuration(start: Long): Double = (System.currentTimeMillis() - start).toDouble() / 1000

  @VisibleForTesting
  fun doAddViewEvent(task: Task) {
    if (task.id == 0) return

    val event = HyperskillFrontendEvent().apply {
      route = task.getRoute()
      action = HyperskillFrontendEventType.VIEW
    }

    frontendEvents.add(event)
  }

  /**
   * Records the end of a check that the IDE ran itself. A check that gave no verdict carries the reason,
   * because no submission is sent for it, see [org.hyperskill.academy.learning.stepik.hyperskill.checker.HyperskillCheckListener]
   */
  fun checkFinished(task: Task, result: CheckResult, durationMs: Long?) {
    task.course as? HyperskillCourse ?: return
    if (task.id == 0) return

    val event = HyperskillFrontendEvent().apply {
      route = task.getRoute()
      action = HyperskillFrontendEventType.CHECK
      target = result.status.name.lowercase()
      context.durationMs = durationMs
      if (result.status == CheckStatus.Unchecked) {
        context.reason = result.uncheckedReason?.code ?: UNKNOWN_REASON
      }
    }

    frontendEvents.add(event)
  }

  /**
   * Records that the learner went on from [task] with **Next**. The event's target is the status the task was left with, so
   * going on after a solved task and skipping one differ.
   *
   * @param source what was used instead of the button under the task, e.g. [ASSISTANT_SOURCE]
   */
  fun nextClicked(task: Task, source: String? = null) {
    val route = task.routeOrNull() ?: return

    val event = HyperskillFrontendEvent().apply {
      this.route = route
      action = HyperskillFrontendEventType.NEXT
      target = task.status.name.lowercase()
      context.source = source
    }

    frontendEvents.add(event)
  }

  /**
   * Records that the IDE has finished setting up a new project, see [ProjectSetupReport].
   *
   * @param problem what a check of a task would fail with, `null` if the project is ready
   */
  fun projectSetupFinished(course: HyperskillCourse, problem: CheckResult?, durationMs: Long) {
    val event = HyperskillFrontendEvent().apply {
      route = course.getProjectRoute()
      action = HyperskillFrontendEventType.PROJECT_SETUP
      target = if (problem == null) PROJECT_READY else PROJECT_SETUP_FAILED
      context.reason = problem?.let { it.uncheckedReason?.code ?: UNKNOWN_REASON }
      context.durationMs = durationMs
    }

    frontendEvents.add(event)
  }

  /**
   * Records how a request to open a stage or a problem ended, see [OpenInIdeOutcome].
   * Requests come from the website; any other [source] is named, e.g. [COURSE_DIALOG_SOURCE]
   */
  fun openInIdeFinished(
    request: HyperskillOpenRequest,
    outcome: OpenInIdeOutcome,
    reason: String?,
    durationMs: Long,
    source: String? = null
  ) {
    val event = HyperskillFrontendEvent().apply {
      route = request.getRoute()
      action = HyperskillFrontendEventType.OPEN_IN_IDE
      target = outcome.code
      context.reason = reason
      context.durationMs = durationMs
      context.source = source
    }

    frontendEvents.add(event)
  }

  /** Records how an attempt to install an SDK the course needs ended, see [SdkInstallReport] */
  fun sdkInstallFinished(
    course: Course?,
    sdk: String,
    sdkVersion: String,
    outcome: SdkInstallOutcome,
    reason: String?,
    durationMs: Long
  ) {
    val event = HyperskillFrontendEvent().apply {
      route = course.getProjectRoute()
      action = HyperskillFrontendEventType.SDK_INSTALL
      target = outcome.code
      context.sdk = sdk
      context.sdkVersion = sdkVersion
      context.reason = reason
      context.durationMs = durationMs
    }

    frontendEvents.add(event)
  }

  /**
   * Records a login to Hyperskill from the IDE: where it was started, how long it took since the learner was sent to
   * the browser, how many times they started it before it succeeded, and whether they said they had no account yet
   */
  fun loggedIn(place: AuthorizationPlace, durationMs: Long, attempts: Int, signUp: Boolean = false) {
    val event = HyperskillFrontendEvent().apply {
      route = IDE_ROUTE
      action = HyperskillFrontendEventType.LOGIN
      target = place.name.lowercase()
      context.durationMs = durationMs
      context.attempts = attempts
      context.signUp = signUp.takeIf { it }
    }

    frontendEvents.add(event)
  }

  /**
   * Records that the course dialog has been opened and what opened it.
   * A learner who isn't logged in yet can't send events: they wait in the queue until the learner logs in
   */
  fun courseDialogOpened(place: CourseDialogPlace) {
    val event = HyperskillFrontendEvent().apply {
      route = IDE_ROUTE
      action = HyperskillFrontendEventType.COURSE_DIALOG
      target = place.code
    }

    frontendEvents.add(event)
  }

  /**
   * Records how saving the learner's choice of a course in the course dialog has ended.
   * The route is the page of the chosen project, or of the course if no project was chosen
   */
  fun courseChosen(trackId: Int, projectId: Int?, outcome: CourseChoiceOutcome) {
    val event = HyperskillFrontendEvent().apply {
      route = if (projectId != null) "/projects/$projectId" else "/tracks/$trackId"
      action = HyperskillFrontendEventType.CHOOSE_COURSE
      target = outcome.code
    }

    frontendEvents.add(event)
  }

  /**
   * Records what has happened in the AI assistant on [task]: what the learner did there, or what the assistant replied.
   * Never the text of a message or of a reply, and never the learner's code. The route is the task's page, or [IDE_ROUTE]
   * when there is no task or it isn't a task of Hyperskill
   *
   * @param reply what the assistant replied with, e.g. `hint`
   * @param hintLevel the number of the hint, for a hint
   * @param agent the agent that wrote the reply, e.g. `claude`, or `prepared`
   */
  fun assistantUsed(
    task: Task?,
    target: String,
    reply: String? = null,
    hintLevel: Int? = null,
    agent: String? = null,
    reason: String? = null,
    durationMs: Long? = null,
    source: String? = null
  ) {
    val event = HyperskillFrontendEvent().apply {
      route = task?.routeOrNull() ?: IDE_ROUTE
      action = HyperskillFrontendEventType.ASSISTANT
      this.target = target
      context.reply = reply
      context.hintLevel = hintLevel
      context.agent = agent
      context.reason = reason
      context.durationMs = durationMs
      context.source = source
    }

    frontendEvents.add(event)
  }

  /** The route of a task of a Hyperskill course. A course that lacks its project or stages has none */
  private fun Task.routeOrNull(): String? {
    if (course !is HyperskillCourse || id == 0) return null
    return try {
      getRoute()
    }
    catch (e: IllegalStateException) {
      LOG.warn("No route for $name: ${e.message}")
      null
    }
    catch (e: IndexOutOfBoundsException) {
      LOG.warn("No route for $name: ${e.message}")
      null
    }
  }

  /**
   * Records an exception thrown by the plugin's code: its class and where it was thrown, never its message,
   * which may contain the learner's code or paths.
   * Each place is recorded once per IDE session, and no more than [MAX_ERROR_EVENTS_PER_SESSION] places in all
   */
  fun errorThrown(exceptionClass: String, location: String) {
    synchronized(reportedErrors) {
      if (reportedErrors.size >= MAX_ERROR_EVENTS_PER_SESSION || !reportedErrors.add("$exceptionClass at $location")) return
    }

    val event = HyperskillFrontendEvent().apply {
      route = IDE_ROUTE
      action = HyperskillFrontendEventType.ERROR
      target = exceptionClass.take(MAX_TARGET_LENGTH)
      context.location = location
    }

    frontendEvents.add(event)
  }

  fun addAllFrontendEvents(pendingEvents: List<HyperskillFrontendEvent>) {
    pendingEvents.subList(0, min(FRONTEND_EVENTS_LIMIT, pendingEvents.size)).asReversed().forEach { frontendEvents.addFirst(it) }
  }

  /**
   * Returns the queued events, and with [emptyQueue] takes them out of the queue.
   *
   * A send may overlap with another send or with saving the state, and an overlapping reader takes everything it finds
   * in the queue as an event. So nothing but real events may be put there, not even a marker for the end of a snapshot
   */
  fun allFrontendEvents(emptyQueue: Boolean = true): List<HyperskillFrontendEvent> {
    if (!emptyQueue) {
      return frontendEvents.toList()
    }

    // Events added meanwhile wait for the next send.
    // pollFirst is atomic, so two overlapping sends never take the same event
    val count = frontendEvents.size
    val events = ArrayList<HyperskillFrontendEvent>(count)
    while (events.size < count) {
      events += frontendEvents.pollFirst() ?: break
    }
    return events
  }

  fun allTimeSpentEvents(reset: Boolean): List<HyperskillTimeSpentEvent> {
    return pendingTimeSpentEvents(reset).map {
      HyperskillTimeSpentEvent().apply {
        step = it.key
        duration = it.value
      }
    }
  }

  fun addAllTimeSpentEvents(pendingTimeSpentEvents: Map<Int, Double>) {
    for (event in pendingTimeSpentEvents) {
      val id = event.key
      val duration = event.value
      timeSpentEvents.computeIfAbsent(id) { DoubleAdder() }.add(duration)
    }
  }

  private fun pendingTimeSpentEvents(reset: Boolean = true): Map<Int, Double> {
    return timeSpentEvents.mapValues {
      val value = it.value
      if (reset) value.sumThenReset() else value.sum()
    }.filterValues { it != 0.0 }
  }

  override fun getState(): State {
    val pendingTimeSpentEvents = pendingTimeSpentEvents(reset = false)
    val pendingFrontendEvents = allFrontendEvents(false)

    return State().apply {
      events = pendingFrontendEvents.subList(0, min(pendingFrontendEvents.size, FRONTEND_EVENTS_LIMIT)).toMutableList()
      timeSpentEvents = pendingTimeSpentEvents.toMutableMap()
    }
  }

  override fun loadState(state: State) {
    // Older versions could save events without action and route. The server rejects every batch that contains one
    val (validEvents, invalidEvents) = state.events.partition { it.hasActionAndRoute() }
    if (invalidEvents.isNotEmpty()) {
      LOG.info("Dropped ${invalidEvents.size} saved events without action or route")
    }
    frontendEvents.addAll(validEvents)
    addAllTimeSpentEvents(state.timeSpentEvents)
  }

  /**
   * Returns `true` for the first call only.
   * Events must be sent by a single pair of jobs: overlapping sends multiply the requests to the server
   */
  fun markSendingStarted(): Boolean = sendingStarted.compareAndSet(false, true)

  @get:VisibleForTesting
  val isSendingStarted: Boolean get() = sendingStarted.get()

  override fun dispose() {
    // do nothing
  }

  @TestOnly
  override fun cleanUpState() {
    frontendEvents.clear()
    timeSpentEvents.clear()
    taskInProgress = null
    sendingStarted.set(false)
    synchronized(reportedErrors) {
      reportedErrors.clear()
    }
  }

  class State : BaseState() {
    @get:XCollection(style = XCollection.Style.v2)
    var events by list<HyperskillFrontendEvent>()

    @get:XCollection(style = XCollection.Style.v2)
    var timeSpentEvents by map<Int, Double>()
  }

  companion object {
    private val LOG: Logger = logger<HyperskillMetricsService>()

    fun getInstance(): HyperskillMetricsService = service()

    // it is approximately 300 bytes per event, lets keep hyperskill.xml file less than 2 MB (except time spent events)
    // time spent events are limited by the number of steps
    @VisibleForTesting
    const val FRONTEND_EVENTS_LIMIT: Int = 10000

    @VisibleForTesting
    const val UNKNOWN_REASON: String = "unknown"

    @VisibleForTesting
    const val MAX_ERROR_EVENTS_PER_SESSION: Int = 20

    /** Events that aren't about a page of the website, as errors, still need a route: the server rejects one without it */
    @VisibleForTesting
    const val IDE_ROUTE: String = "/ide"

    /** The source of a task opened with **Start** on a course in the course dialog, see [openInIdeFinished] */
    const val COURSE_DIALOG_SOURCE: String = "course_dialog"

    /** The source of **Next** clicked in the AI assistant, see [nextClicked] */
    const val ASSISTANT_SOURCE: String = "assistant"

    /** The targets of [projectSetupFinished]. Hyperskill stores them, so they must keep their meaning once released */
    @VisibleForTesting
    const val PROJECT_READY: String = "ready"

    @VisibleForTesting
    const val PROJECT_SETUP_FAILED: String = "failed"

    /** The server keeps no more of an event's target */
    private const val MAX_TARGET_LENGTH: Int = 255

    @VisibleForTesting
    fun HyperskillOpenRequest.getRoute(): String = when (this) {
      is HyperskillOpenStepRequest -> "/learn/step/$stepId"
      is HyperskillOpenProjectStageRequest -> if (stageId != null) "/projects/$projectId/stages/$stageId/implement" else "/projects/$projectId"
    }

    /** The page of the course's project, or [IDE_ROUTE] for a course without one */
    @VisibleForTesting
    fun Course?.getProjectRoute(): String {
      val projectId = (this as? HyperskillCourse)?.hyperskillProject?.id ?: return IDE_ROUTE
      return "/projects/$projectId"
    }

    @VisibleForTesting
    fun Task.getRoute(): String {
      val course = course as? HyperskillCourse ?: error("Course is not a Hyperskill course")
      return if (course.isTaskInProject(this)) {
        val projectId = course.hyperskillProject?.id ?: error("Course doesn't have Hyperskill project")
        val stageId = course.stages[index - 1].id
        "/projects/$projectId/stages/$stageId/implement"
      }
      else {
        "/learn/step/$id"
      }
    }
  }
}