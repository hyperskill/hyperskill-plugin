package org.hyperskill.academy.assistant.backend

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.hyperskill.academy.assistant.AssistantSettings
import org.hyperskill.academy.assistant.AssistantSettings.BackendChoice
import org.hyperskill.academy.learning.isUnitTestMode

/**
 * What answers now, and why. Shown to the person, so that prepared replies are never taken for a live model.
 */
internal enum class BackendState {
  CLAUDE,
  PREPARED_BY_CHOICE,
  CLAUDE_NOT_INSTALLED,
  CLAUDE_NOT_SIGNED_IN;

  val isLive: Boolean get() = this == CLAUDE
}

/**
 * Chooses between the live model and the prepared replies.
 */
@Service(Service.Level.APP)
internal class AssistantBackends : Disposable {
  private val prepared = PreparedBackend()
  private val detection = Mutex()

  @Volatile
  private var claude: ClaudeCliBackend? = null

  /** The settings that [claude] was created with: they may be changed while the IDE is open. */
  private var claudeSettings: List<String?> = emptyList()

  /** `null` until the first call of [refresh]. */
  @Volatile
  var state: BackendState? = null
    private set

  val current: AssistantBackend get() = claude?.takeIf { state == BackendState.CLAUDE } ?: prepared

  /** The replies that are always there. */
  val fallback: AssistantBackend get() = prepared

  /**
   * Looks whether Claude Code is there and signed in. The person may sign in while the IDE is open,
   * so it is asked again before every reply until the answer is yes.
   */
  suspend fun refresh(): BackendState = withContext(Dispatchers.IO) {
    detection.withLock {
      detect().also { state = it }
    }
  }

  private fun detect(): BackendState {
    if (isUnitTestMode) return BackendState.PREPARED_BY_CHOICE
    val choice = AssistantSettings.backend
    if (choice == BackendChoice.PREPARED) return BackendState.PREPARED_BY_CHOICE
    val settings = listOf(AssistantSettings.claudePath, AssistantSettings.claudeModel, AssistantSettings.claudeEffort)
    if (state == BackendState.CLAUDE && claudeSettings == settings) return BackendState.CLAUDE
    val cli = ClaudeCli.find() ?: return BackendState.CLAUDE_NOT_INSTALLED
    // `claude` is chosen explicitly when the way of signing in is one that the status command doesn't know
    if (choice == BackendChoice.AUTO && !cli.isSignedIn()) return BackendState.CLAUDE_NOT_SIGNED_IN
    val backend = ClaudeCliBackend(cli)
    Disposer.register(this, backend)
    claude?.let(Disposer::dispose)
    claude = backend
    claudeSettings = settings
    return BackendState.CLAUDE
  }

  /** The live model has failed: look at everything from the beginning next time. */
  fun forget() {
    state = null
  }

  override fun dispose() {}

  companion object {
    fun getInstance(): AssistantBackends = service()
  }
}
