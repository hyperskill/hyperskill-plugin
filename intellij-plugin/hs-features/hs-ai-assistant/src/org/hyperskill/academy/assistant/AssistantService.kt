package org.hyperskill.academy.assistant

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.readAction
import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.wm.ToolWindowId
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.util.EventDispatcher
import com.intellij.util.concurrency.annotations.RequiresEdt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.hyperskill.academy.assistant.backend.AssistantBackendException
import org.hyperskill.academy.assistant.backend.AssistantBackends
import org.hyperskill.academy.assistant.backend.BackendState
import org.hyperskill.academy.assistant.backend.CheckedReply
import org.hyperskill.academy.assistant.backend.ReplyGuard
import org.hyperskill.academy.assistant.backend.ReplyParser
import org.hyperskill.academy.assistant.backend.ReplyRequest
import org.hyperskill.academy.assistant.context.CheckSnapshot
import org.hyperskill.academy.assistant.context.FailureKind
import org.hyperskill.academy.assistant.context.PathCleaner
import org.hyperskill.academy.assistant.context.QuestionContext
import org.hyperskill.academy.assistant.context.TaskContext
import org.hyperskill.academy.assistant.editor.LineHints
import org.hyperskill.academy.assistant.messages.EduAssistantBundle.message
import org.hyperskill.academy.assistant.model.AssistantSession
import org.hyperskill.academy.assistant.model.Author
import org.hyperskill.academy.assistant.model.ChatMessage
import org.hyperskill.academy.assistant.model.CodeLocation
import org.hyperskill.academy.assistant.model.HintMark
import org.hyperskill.academy.assistant.model.QuickReply
import org.hyperskill.academy.assistant.model.Step
import org.hyperskill.academy.assistant.model.TaskKind
import org.hyperskill.academy.assistant.ui.AssistantToolWindowFactory
import org.hyperskill.academy.assistant.ui.ChooseAgentDialog
import org.hyperskill.academy.learning.courseFormat.CheckResult
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.isUnitTestMode
import org.hyperskill.academy.learning.navigation.NavigationUtils
import org.hyperskill.academy.learning.stepik.hyperskill.completeTheoryStepInBackground
import org.hyperskill.academy.learning.stepik.hyperskill.metrics.HyperskillMetricsService
import org.hyperskill.academy.learning.stepik.hyperskill.openNextActivity
import org.jetbrains.annotations.TestOnly
import java.util.EventListener

internal interface AssistantListener : EventListener {
  /** Another task, a new message, a change in what the learner can ask for. */
  fun conversationChanged()

  /** The next part of a reply has arrived. */
  fun messageChanged(message: ChatMessage)
}

/**
 * Leads the conversation about the current task: decides when the assistant speaks and what it has to say.
 *
 * It is quiet by default and speaks at three moments: the learner asks, the check fails, the task is solved. Theory has no
 * check, so there it only answers. The words come from an [org.hyperskill.academy.assistant.backend.AssistantBackend].
 * The service never changes the learner's files.
 */
@Service(Service.Level.PROJECT)
internal class AssistantService(private val project: Project, private val scope: CoroutineScope) {
  private val sessions: MutableMap<String, AssistantSession> = mutableMapOf()
  private val listeners = EventDispatcher.create(AssistantListener::class.java)
  private var replyJob: Job? = null
  private var checkedFiles: Map<String, String>? = null

  /** The plugin is about to show the window by itself, see [AssistantStartupActivity]. */
  private var isShownByPlugin = false

  var session: AssistantSession? = null
    private set

  val isThinking: Boolean get() = replyJob?.isActive == true

  /** Whether something comes after the current task: the next one, or what the study plan offers after a topic. */
  val canGoOn: Boolean
    get() = session?.task?.let { NavigationUtils.nextTask(it) != null || NavigationUtils.isLastHyperskillProblem(it) } == true

  fun addListener(listener: AssistantListener, parentDisposable: Disposable) {
    listeners.addListener(listener, parentDisposable)
  }

  /**
   * When there is an agent and the person hasn't chosen, they are asked as soon as the project opens: the notice
   * in the window of the assistant is easy to miss. The dialog isn't modal, so the project is imported and indexed
   * meanwhile, and it is closed together with the project.
   */
  fun offerAgentChoice(): Job = scope.launch {
    val backends = AssistantBackends.getInstance()
    val state = backends.refresh()
    if (state !is BackendState.NotChosen || !backends.mayAsk(state.agents)) return@launch
    val dialog = withContext(Dispatchers.EDT) {
      ChooseAgentDialog.offer(project, state.agents) { backends.settingsChanged() }
    }
    scope.coroutineContext[Job]?.invokeOnCompletion {
      ApplicationManager.getApplication().invokeLater({
        if (!dialog.isDisposed) dialog.close(DialogWrapper.CANCEL_EXIT_CODE)
      }, ModalityState.any())
    }
  }

  @RequiresEdt
  fun openTask(task: Task) {
    val newSession = sessionOf(task)
    if (newSession === session) return
    stop()
    LineHints.getInstance(project).clear()
    session = newSession
    listeners.multicaster.conversationChanged()
  }

  private fun sessionOf(task: Task): AssistantSession {
    val session = sessions.getOrPut(key(task)) { AssistantSession(task) }
    // An update of the course may replace the object of the task
    session.task = task
    return session
  }

  @RequiresEdt
  fun checkStarted(task: Task) {
    LineHints.getInstance(project).clear()
    checkedFiles = runReadAction { TaskContext.filesOf(project, task) }
    if (isWindowVisible) {
      scope.launch(Dispatchers.IO) { AssistantBackends.getInstance().current.prepare() }
    }
  }

  @RequiresEdt
  fun checkFinished(task: Task, result: CheckResult) {
    if (result === CheckResult.CANCELED) return
    if (session == null) openTask(task)
    val checked = sessionOf(task)
    val files = checkedFiles ?: runReadAction { TaskContext.filesOf(project, task) }
    checkedFiles = null
    val check = if (checked.kind == TaskKind.CODE) CheckSnapshot.of(result, files, PathCleaner.create(project))
    else CheckSnapshot.ofQuestion(result, QuestionContext.answerOf(task))
    val wasSolved = checked.lastCheck?.isSolved == true
    checked.checkFinished(check)
    if (check.isSolved && !wasSolved && checked.isWalkthrough) {
      AssistantMetrics.record(task, AssistantEvent.SOLVED_WITH_HELP)
    }
    // The learner may have gone to another stage while the check was running
    if (checked !== session) return
    if (isWindowVisible) {
      // The balloon of the test runner covers the chat, and the assistant is about to say the same
      ToolWindowManager.getInstance(project).getToolWindowBalloon(ToolWindowId.RUN)?.hide()
      reply(checked, if (check.isSolved) Step.AskQuestion else Step.ExplainFailure)
    }
    else {
      // Nobody reads the replies. When the learner opens the window, the buttons offer to explain the result
      stop()
      listeners.multicaster.conversationChanged()
    }
  }

  /** The learner has typed [text]. */
  @RequiresEdt
  fun say(text: String) {
    val session = session ?: return
    if (text.isBlank()) return
    stop()
    val isAnswer = session.isQuestionOpen
    session.add(ChatMessage.fromLearner(text.trim()))
    AssistantMetrics.record(session.task, AssistantEvent.MESSAGE)
    if (isAnswer) AssistantMetrics.record(session.task, AssistantEvent.QUESTION_ANSWERED)
    reply(session, Step.Answer)
  }

  /** The learner has pressed a button. */
  @RequiresEdt
  fun pick(reply: QuickReply) {
    val session = session ?: return
    stop()
    if (reply == QuickReply.NEXT_STAGE || reply == QuickReply.NEXT_TASK) {
      goOn(session.task)
      return
    }
    session.add(ChatMessage.fromLearner(reply))
    when (reply) {
      QuickReply.HINT, QuickReply.NEXT_HINT -> {
        if (session.areHintsOver) offerWalkthrough(session) else reply(session, Step.Hint(session.hintLevel + 1))
      }
      QuickReply.TASK_IS_UNCLEAR, QuickReply.QUESTION_IS_UNCLEAR, QuickReply.THEORY_IS_UNCLEAR -> reply(session, Step.ExplainTask)
      QuickReply.SHOW_EXAMPLE -> reply(session, Step.ShowExample)
      QuickReply.CHECK_ME -> reply(session, Step.AskQuestion)
      QuickReply.WHERE_TO_START -> answer(session, message("answer.plan"), listOf(session.hintReply()))
      QuickReply.CODE_DOES_NOT_WORK -> {
        if (session.isFailed) reply(session, Step.ExplainFailure) else answer(session, message("answer.run.check"))
      }
      QuickReply.EXPLAIN_ERROR -> reply(session, Step.ExplainError)
      QuickReply.WALK_ME_THROUGH -> offerWalkthrough(session)
      QuickReply.AGREE_TO_WALKTHROUGH, QuickReply.NEXT_STEP -> {
        if (reply == QuickReply.AGREE_TO_WALKTHROUGH && !session.isWalkthrough) {
          AssistantMetrics.record(session.task, AssistantEvent.WALKTHROUGH_STARTED)
        }
        reply(session, Step.Walkthrough(session.nextWalkthroughStep()))
      }
      QuickReply.NOT_NOW -> answer(session, message("answer.not.now"))
      QuickReply.SKIP_QUESTION -> {
        AssistantMetrics.record(session.task, AssistantEvent.QUESTION_SKIPPED)
        answer(session, skipText(session))
      }
      QuickReply.NEXT_STAGE, QuickReply.NEXT_TASK -> {}
    }
  }

  /** The same that the Next button under the task does, see [org.hyperskill.academy.learning.actions.NextTaskAction]. */
  private fun goOn(task: Task) {
    if (NavigationUtils.isLastHyperskillProblem(task)) {
      HyperskillMetricsService.getInstance().nextClicked(task, HyperskillMetricsService.ASSISTANT_SOURCE)
      openNextActivity(project, task)
      return
    }
    val next = NavigationUtils.nextTask(task) ?: return
    HyperskillMetricsService.getInstance().nextClicked(task, HyperskillMetricsService.ASSISTANT_SOURCE)
    completeTheoryStepInBackground(project, task)
    NavigationUtils.navigateToTask(project, next, task)
  }

  /** Stops the reply that is on its way. What has arrived stays in the conversation. */
  @RequiresEdt
  fun stop() {
    val job = replyJob ?: return
    replyJob = null
    job.cancel()
    val session = session ?: return
    val unfinished = session.messages.lastOrNull { !it.isComplete } ?: return
    if (unfinished.text.isBlank()) session.remove(unfinished) else unfinished.complete(unfinished.text)
    listeners.multicaster.conversationChanged()
  }

  /** The walkthrough ends with the mark `solved with help`, so it starts only after the learner has agreed to that. */
  private fun offerWalkthrough(session: AssistantSession) {
    val offer = if (session.kind == TaskKind.CODE) message("answer.walkthrough.offer") else message("answer.walkthrough.offer.question")
    answer(session, offer, listOf(QuickReply.AGREE_TO_WALKTHROUGH, QuickReply.NOT_NOW))
  }

  /** What doesn't need a model is answered at once. */
  private fun answer(session: AssistantSession, text: String, replies: List<QuickReply> = emptyList()) {
    session.add(ChatMessage.fromAssistant(text, replies))
    listeners.multicaster.conversationChanged()
  }

  private fun reply(session: AssistantSession, step: Step) {
    stop()
    val conversation = session.messages
      .filter { it.author != Author.PLUGIN }
      .map { ReplyRequest.Turn(it.author == Author.LEARNER, it.text, it.pressed, it.hint?.level) }
    val message = session.add(ChatMessage.expectedFromAssistant())
    val task = session.task
    val check = session.lastCheck
    val hintLevel = session.hintLevel
    val isWalkthrough = session.isWalkthrough
    val startedAt = System.currentTimeMillis()
    replyJob = scope.launch {
      try {
        val context = readAction { TaskContext.of(project, task) }
        val request = ReplyRequest(context, check, step, conversation, hintLevel, isWalkthrough)
        val answer = ask(request, message)
        withContext(Dispatchers.EDT) {
          finish(session, message, request, answer, System.currentTimeMillis() - startedAt)
        }
      }
      catch (e: CancellationException) {
        throw e
      }
      catch (e: Exception) {
        LOG.error("Failed to reply on ${task.name}", e)
        AssistantMetrics.failed(task, agent = null, AssistantMetrics.NO_REPLY)
        withContext(Dispatchers.EDT) { fail(session, message) }
      }
    }
    listeners.multicaster.conversationChanged()
  }

  /**
   * @param agent who has written the reply: the id of the agent, or [AssistantMetrics.PREPARED]
   * @param problem if the live model has failed and the reply is a prepared one, what to say about it
   * @param failedAgent the live agent that has failed
   */
  private class Answer(val reply: CheckedReply, val agent: String, val problem: String? = null, val failedAgent: String? = null)

  /** The reply of a live model goes through [ReplyGuard] before the learner sees it. */
  private suspend fun ask(request: ReplyRequest, message: ChatMessage): Answer {
    val backends = AssistantBackends.getInstance()
    val state = findAgent(backends)
    val backend = backends.current
    val agent = (state as? BackendState.Live)?.agent?.id ?: AssistantMetrics.PREPARED
    return try {
      Answer(streaming(message) { show -> ReplyGuard(backend, backends.judgeOf(backend)).reply(request, show) }, agent)
    }
    catch (e: AssistantBackendException) {
      if (state !is BackendState.Live) throw e
      LOG.warn("${state.agent.title} has failed: ${e.message}")
      backends.forget()
      val problem = message("note.live.model.failed", state.agent.title, e.message.orEmpty())
      val reply = streaming(message) { show -> ReplyGuard(backends.fallback, judge = null).reply(request, show) }
      Answer(reply, AssistantMetrics.PREPARED, problem, failedAgent = agent)
    }
  }

  /**
   * When there is an agent and the choice was not offered yet, the person chooses before the first reply.
   * See [offerAgentChoice].
   */
  private suspend fun findAgent(backends: AssistantBackends): BackendState {
    val state = backends.refresh()
    if (state !is BackendState.NotChosen || !backends.mayAsk(state.agents)) return state
    val isChosen = withContext(Dispatchers.EDT) { ChooseAgentDialog.ask(project, state.agents) }
    return if (isChosen) backends.refresh() else state
  }

  /**
   * Shows the reply while it arrives, as much of it as [ReplyGuard] lets through. The pieces come faster than it makes sense to draw
   * them, so only the latest is shown.
   */
  private suspend fun <T> streaming(message: ChatMessage, reply: suspend (show: (String) -> Unit) -> T): T = coroutineScope {
    val parts = Channel<String>(Channel.CONFLATED)
    val painter = launch(Dispatchers.EDT) {
      for (text in parts) {
        // An empty text takes back the beginning of a reply that was held back
        if (text != message.text && !message.isComplete) {
          message.showPart(text)
          listeners.multicaster.messageChanged(message)
        }
      }
    }
    try {
      reply { parts.trySend(it) }
    }
    finally {
      parts.close()
      painter.cancel()
    }
  }

  private fun finish(session: AssistantSession, message: ChatMessage, request: ReplyRequest, answer: Answer, durationMs: Long) {
    val checked = answer.reply
    val problem = answer.problem
    val reply = ReplyParser.parse(checked.raw, isComplete = true)
    // A hint also when the learner has asked for it in their own words, and nothing when the reply was held back
    val step = checked.step
    val level = (step as? Step.Hint)?.level
    if (level != null) session.hintGiven(level)
    val location = reply.location?.takeIf { step != null && request.mayShowLine(step) }?.let { findLine(session.task, request, it) }
    val mark = if (level != null || location != null) HintMark(level, location) else null
    message.complete(reply.text, mark, answersTo(session, request))
    replyJob = null
    if (problem != null) {
      session.add(ChatMessage.note(problem))
    }
    if (mark?.location != null) {
      LineHints.getInstance(project).show(session.task, message)
    }
    listeners.multicaster.conversationChanged()
    report(session.task, request, answer, durationMs)
    if (isWindowVisible) {
      scope.launch(Dispatchers.IO) { AssistantBackends.getInstance().current.prepare() }
    }
  }

  private fun report(task: Task, request: ReplyRequest, answer: Answer, durationMs: Long) {
    answer.failedAgent?.let { AssistantMetrics.failed(task, it, AssistantMetrics.PREPARED_INSTEAD) }
    val reply = answer.reply
    for (hold in reply.holds) {
      AssistantMetrics.heldBack(task, hold.step, answer.agent, hold.reason)
    }
    AssistantMetrics.replyShown(task, reply.step, request.step, answer.agent, reply.isHeldBack, durationMs)
  }

  private fun fail(session: AssistantSession, message: ChatMessage) {
    replyJob = null
    session.remove(message)
    session.add(ChatMessage.note(message("note.failed")))
    listeners.multicaster.conversationChanged()
  }

  private fun answersTo(session: AssistantSession, request: ReplyRequest): List<QuickReply> = when (request.step) {
    is Step.ExplainFailure -> {
      val needsHint = request.check?.isFailed == true && request.check.failure != FailureKind.COMPILATION
      if (needsHint && !session.isWalkthrough) listOf(session.hintReply()) else emptyList()
    }
    is Step.AskQuestion -> listOf(QuickReply.SKIP_QUESTION)
    else -> emptyList()
  }

  /**
   * The model named a line of the text it was given. The learner may have typed something since then,
   * so the line is looked up by its content.
   */
  private fun findLine(task: Task, request: ReplyRequest, location: CodeLocation): CodeLocation? {
    val name = request.task.files.keys.singleOrNull { it == location.file }
               ?: request.task.files.keys.singleOrNull { it.substringAfterLast('/') == location.file.substringAfterLast('/') }
               ?: return null
    val line = request.task.files.getValue(name).lines().getOrNull(location.line - 1)?.takeIf { it.isNotBlank() } ?: return null
    val current = runReadAction { TaskContext.filesOf(project, task) }[name]?.lines() ?: return null
    if (current.getOrNull(location.line - 1) == line) return CodeLocation(name, location.line)
    val index = current.indices.singleOrNull { current[it] == line } ?: return null
    return CodeLocation(name, index + 1)
  }

  private fun skipText(session: AssistantSession): String {
    // The learner goes on reading the theory, nothing comes next yet
    val next = if (session.kind == TaskKind.THEORY) null else TaskContext.nextTaskTitle(session.task)
    return when {
      next != null -> message("answer.skip.next", next)
      session.isStage -> message("answer.skip.last.stage")
      else -> message("answer.skip")
    }
  }

  private val isWindowVisible: Boolean
    get() = isUnitTestMode || ToolWindowManager.getInstance(project).getToolWindow(AssistantToolWindowFactory.ID)?.isVisible == true

  /** The plugin shows the window by itself once, see [AssistantStartupActivity]. */
  @RequiresEdt
  fun showingByPlugin() {
    isShownByPlugin = true
  }

  /** The window of the assistant has been shown, see [AssistantWindowListener]. */
  @RequiresEdt
  fun windowShown() {
    AssistantMetrics.opened(session?.task, isFirstStart = isShownByPlugin)
    isShownByPlugin = false
  }

  /** Asks again what answers now: the person may have installed an agent or signed in to it in the meantime. */
  fun refreshBackend() {
    scope.launch(Dispatchers.IO) {
      val backends = AssistantBackends.getInstance()
      backends.refresh()
      backends.current.prepare()
    }
  }

  @TestOnly
  fun cleanUpState() {
    replyJob?.cancel()
    replyJob = null
    checkedFiles = null
    isShownByPlugin = false
    session = null
    sessions.clear()
  }

  companion object {
    private val LOG = logger<AssistantService>()

    fun getInstance(project: Project): AssistantService = project.service()

    private fun key(task: Task): String = "${task.lesson.name}/${task.name}/${task.id}"
  }
}
