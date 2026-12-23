package org.hyperskill.academy.assistant.backend

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.asContextElement
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import com.intellij.util.EventDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.hyperskill.academy.assistant.AgentChoice
import org.hyperskill.academy.assistant.AgentSettings
import org.hyperskill.academy.assistant.AssistantSettings
import org.hyperskill.academy.assistant.agent.AgentOptions
import org.hyperskill.academy.assistant.agent.AgentProblem
import org.hyperskill.academy.assistant.agent.AgentProgram
import org.hyperskill.academy.assistant.agent.AgentSearch
import org.hyperskill.academy.assistant.agent.AgentType
import org.hyperskill.academy.assistant.agent.AgentsOfThisMachine
import org.hyperskill.academy.assistant.agent.InstalledAgent
import org.hyperskill.academy.assistant.agent.findAll
import org.hyperskill.academy.learning.isUnitTestMode
import org.jetbrains.annotations.TestOnly
import java.util.EventListener
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.milliseconds

/**
 * What answers now, and why. Shown to the person, so that prepared replies are never taken for a live model.
 */
internal sealed interface BackendState {
  /** A live model. All the other states mean prepared replies. */
  data class Live(val agent: AgentType) : BackendState

  /** The person doesn't want any agent. */
  data object PreparedByChoice : BackendState

  /** There is no agent on this machine. */
  data object NoAgent : BackendState

  /** The person has to say whether an agent may answer and which of [agents] it is. */
  class NotChosen(val agents: List<InstalledAgent>) : BackendState

  /** The agent that has to answer can't do it. */
  data class Broken(val agent: AgentType, val problem: AgentProblem) : BackendState
}

internal fun interface BackendListener : EventListener {
  /** Called on the EDT. */
  fun stateChanged(state: BackendState)
}

/**
 * Chooses between the agents of this machine and the prepared replies.
 */
@Service(Service.Level.APP)
internal class AssistantBackends(private val scope: CoroutineScope) : Disposable {
  private val prepared = PreparedBackend()
  private val detection = Mutex()
  private val listeners = EventDispatcher.create(BackendListener::class.java)
  private val isQuestionAsked = AtomicBoolean()

  /** `null` in tests: the agents of the developer's machine must not take part in them. */
  @Volatile
  private var search: AgentSearch? = if (isUnitTestMode) null else AgentsOfThisMachine

  @Volatile
  private var live: LiveBackend? = null

  /** `null` until the first call of [refresh]. */
  @Volatile
  var state: BackendState? = null
    private set

  val current: AssistantBackend get() = live?.backend?.takeIf { state is BackendState.Live } ?: prepared

  /** The replies that are always there. */
  val fallback: AssistantBackend get() = prepared

  /** What checks the replies of [backend] before the learner sees them. `null` for the prepared replies. */
  fun judgeOf(backend: AssistantBackend): SolutionJudge? = live?.takeIf { it.backend === backend }?.judge

  fun addListener(listener: BackendListener, parentDisposable: Disposable) {
    listeners.addListener(listener, parentDisposable)
  }

  /**
   * Finds out what answers now. The person may install an agent, sign in or change the settings while the IDE is open,
   * so this is done before every reply. While a live model answers and the settings are the same, it takes no time.
   */
  suspend fun refresh(): BackendState = withContext(Dispatchers.IO) {
    val newState = detection.withLock { detect().also { state = it } }
    // The settings may be open, and they are a modal window in some versions of the IDE
    scope.launch(Dispatchers.EDT + ModalityState.any().asContextElement()) { listeners.multicaster.stateChanged(newState) }
    newState
  }

  private suspend fun detect(): BackendState {
    val search = search ?: return BackendState.PreparedByChoice
    val settings = AgentSettings.getInstance()
    val forced = AssistantSettings.forcedChoice
    return when (val choice = forced ?: settings.choice) {
      AgentChoice.Prepared -> BackendState.PreparedByChoice
      AgentChoice.Undecided -> {
        val agents = search.findAll(settings::pathOf)
        val problem = agents.singleOrNull()?.problem
        when {
          agents.isEmpty() -> BackendState.NoAgent
          // There is nothing to ask about until the only agent can answer
          problem != null -> BackendState.Broken(agents.single().type, problem)
          else -> BackendState.NotChosen(agents)
        }
      }
      is AgentChoice.Chosen -> {
        if (state == BackendState.Live(choice.agent) && isUpToDate(choice.agent)) return BackendState.Live(choice.agent)
        val program = search.find(choice.agent, settings.pathOf(choice.agent))
        when {
          program == null -> BackendState.Broken(choice.agent, AgentProblem.NOT_FOUND)
          // There are ways of signing in that the program itself doesn't see
          forced != null -> connect(program)
          else -> connect(program.inspect())
        }
      }
    }
  }

  private fun connect(agent: InstalledAgent): BackendState =
    if (agent.problem != null) BackendState.Broken(agent.type, agent.problem) else connect(agent.program)

  private fun connect(program: AgentProgram): BackendState {
    val settings = LiveSettings.of(program.type)
    val model = settings.model ?: program.type.defaultModel
    val backend = AgentBackend(program.type.createAgent(program, AgentOptions(PromptBuilder.rules, model, settings.effort)))
    // The same agent judges the replies, with rules of its own
    val judgeOptions = AgentOptions(PromptBuilder.judgeRules, model, settings.effort, role = "judge")
    val judge = AgentBackend(program.type.createAgent(program, judgeOptions))
    Disposer.register(this, backend)
    Disposer.register(this, judge)
    live?.dispose()
    live = LiveBackend(backend, judge, program, settings)
    return BackendState.Live(program.type)
  }

  private fun isUpToDate(agent: AgentType): Boolean {
    val live = live ?: return false
    return live.program.type == agent && live.program.exists && live.settings == LiveSettings.of(agent)
  }

  /** The live model has failed: look at everything from the beginning next time. */
  fun forget() {
    state = null
  }

  /** The person has chosen another agent or has changed something in it. */
  fun settingsChanged(): Job = scope.launch {
    refresh()
    withContext(Dispatchers.IO) { current.prepare() }
  }

  /**
   * Whether it is time to ask the person about [agents]. They are asked once: if they put it off, only an agent that appears
   * later is a reason to ask again.
   */
  fun mayAsk(agents: List<InstalledAgent>): Boolean =
    !AgentSettings.getInstance().isPutOff(agents.map { it.type }) && isQuestionAsked.compareAndSet(false, true)

  /**
   * Looks for all the agents. It starts after a moment: the person may be typing a path, and the next letter cancels this search.
   *
   * @param onReady called on the EDT
   */
  fun findAgents(pathOf: (AgentType) -> String?, onReady: (List<InstalledAgent>) -> Unit): Job = scope.launch(Dispatchers.IO) {
    delay(SEARCH_DELAY)
    val agents = search?.findAll(pathOf).orEmpty()
    withContext(Dispatchers.EDT + ModalityState.any().asContextElement()) { onReady(agents) }
  }

  @TestOnly
  fun withSearch(search: AgentSearch, parentDisposable: Disposable) {
    this.search = search
    state = null
    Disposer.register(parentDisposable) {
      this.search = null
      state = null
      live?.dispose()
      live = null
      isQuestionAsked.set(false)
    }
  }

  /** As after a restart of the IDE. */
  @TestOnly
  fun forgetTheQuestion() = isQuestionAsked.set(false)

  override fun dispose() {}

  private class LiveBackend(
    val backend: AgentBackend,
    private val judgeAgent: AgentBackend,
    val program: AgentProgram,
    val settings: LiveSettings
  ) {
    val judge: SolutionJudge = SolutionJudge(judgeAgent)

    fun dispose() {
      Disposer.dispose(backend)
      Disposer.dispose(judgeAgent)
    }
  }

  /** What [LiveBackend] was made with: it may change while the IDE is open. */
  private data class LiveSettings(val path: String?, val model: String?, val effort: String?) {
    companion object {
      fun of(agent: AgentType): LiveSettings {
        val settings = AgentSettings.getInstance()
        return LiveSettings(settings.pathOf(agent), settings.modelOf(agent), AssistantSettings.effort)
      }
    }
  }

  companion object {
    private val SEARCH_DELAY = 300.milliseconds

    fun getInstance(): AssistantBackends = service()
  }
}
