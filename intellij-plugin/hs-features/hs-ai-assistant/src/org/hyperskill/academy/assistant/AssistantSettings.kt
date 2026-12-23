package org.hyperskill.academy.assistant

import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.RoamingType
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Condition
import com.intellij.openapi.util.registry.Registry
import org.hyperskill.academy.assistant.agent.AgentType
import org.hyperskill.academy.learning.EduUtilsKt.isEduProject

/**
 * The switches of the assistant, the registry keys from `hs-ai-assistant.xml`. What a learner may want to change is
 * in [AgentSettings].
 */
internal object AssistantSettings {
  val isEnabled: Boolean
    get() = Registry.`is`("hyperskill.assistant.enabled", false)

  /** Who answers regardless of the person's choice, for tests and demos. `null`: the person decides */
  val forcedChoice: AgentChoice?
    get() = when (val option = Registry.get("hyperskill.assistant.backend").selectedOption) {
      PREPARED -> AgentChoice.Prepared
      else -> AgentType.byId(option)?.let(AgentChoice::Chosen)
    }

  val effort: String? get() = Registry.stringValue("hyperskill.assistant.effort").trim().ifEmpty { null }

  internal const val PREPARED = "prepared"
}

/** Who answers in the assistant. */
internal sealed interface AgentChoice {
  /** The person has not chosen yet. No agent gets anything until they have, also when there is only one: it works under their account. */
  data object Undecided : AgentChoice

  /** No agent, only the prepared replies of the plugin. */
  data object Prepared : AgentChoice

  data class Chosen(val agent: AgentType) : AgentChoice
}

/**
 * What the person has chosen in `Settings | Tools | Hyperskill`. The programs are those of this machine, so nothing of it
 * goes to other machines together with the settings of the IDE.
 */
@Service(Service.Level.APP)
@State(name = "HyperskillAssistant", storages = [Storage("hyperskillAssistant.xml", roamingType = RoamingType.DISABLED)])
internal class AgentSettings : SimplePersistentStateComponent<AgentSettings.AgentState>(AgentState()) {
  var choice: AgentChoice
    get() = when (val id = state.agent) {
      AssistantSettings.PREPARED -> AgentChoice.Prepared
      else -> AgentType.byId(id)?.let(AgentChoice::Chosen) ?: AgentChoice.Undecided
    }
    set(value) {
      state.agent = when (value) {
        AgentChoice.Undecided -> null
        AgentChoice.Prepared -> AssistantSettings.PREPARED
        is AgentChoice.Chosen -> value.agent.id
      }
    }

  /** Where the program is, `null` if the plugin has to look for it. */
  fun pathOf(agent: AgentType): String? = state.paths[agent.id]

  /** The name of the model in the words of the program, `null` for the default one. */
  fun modelOf(agent: AgentType): String? = state.models[agent.id]

  fun set(agent: AgentType, path: String?, model: String?) {
    state.paths = state.paths.with(agent.id, path)
    state.models = state.models.with(agent.id, model)
  }

  /** Whether the person has already been asked about each of [agents] and has not wanted to choose. They aren't asked again. */
  fun isPutOff(agents: List<AgentType>): Boolean = agents.all { it.id in state.putOff }

  fun putOff(agents: List<AgentType>) {
    state.putOff = (state.putOff + agents.map { it.id }).toMutableSet()
  }

  private fun Map<String, String>.with(key: String, value: String?): MutableMap<String, String> =
    (if (value.isNullOrBlank()) this - key else this + (key to value.trim())).toMutableMap()

  class AgentState : BaseState() {
    var agent: String? by string()
    var paths: MutableMap<String, String> by map()
    var models: MutableMap<String, String> by map()
    var putOff: MutableSet<String> by stringSet()
  }

  companion object {
    fun getInstance(): AgentSettings = service()
  }
}

/**
 * Decides whether a project gets the `Assistant` tool window. Asked once, when the project opens.
 */
internal class AssistantCondition : Condition<Project> {
  override fun value(project: Project): Boolean = isAvailable(project)

  companion object {
    fun isAvailable(project: Project): Boolean = AssistantSettings.isEnabled && project.isEduProject()
  }
}
