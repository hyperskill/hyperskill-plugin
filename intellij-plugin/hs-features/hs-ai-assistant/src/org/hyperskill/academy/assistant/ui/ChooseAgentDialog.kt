package org.hyperskill.academy.assistant.ui

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogPanel
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.dsl.builder.bind
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.concurrency.annotations.RequiresEdt
import org.hyperskill.academy.assistant.AgentChoice
import org.hyperskill.academy.assistant.AgentSettings
import org.hyperskill.academy.assistant.agent.AgentProblem
import org.hyperskill.academy.assistant.agent.AgentType
import org.hyperskill.academy.assistant.agent.InstalledAgent
import org.hyperskill.academy.assistant.messages.EduAssistantBundle.message
import org.jetbrains.annotations.Nls
import org.jetbrains.annotations.VisibleForTesting
import javax.swing.JComponent

/**
 * Asks which of the [agents] should answer in the assistant.
 */
internal class ChooseAgentDialog(project: Project, private val agents: List<InstalledAgent>) : DialogWrapper(project) {
  /** Until the person has chosen, the first one that can answer now. */
  var chosen: AgentType = (agents.firstOrNull { it.problem == null } ?: agents.first()).type

  @get:VisibleForTesting
  val panel: DialogPanel = createPanel()

  init {
    title = message("choose.agent.title")
    setOKButtonText(message("choose.agent.ok"))
    setCancelButtonText(message("choose.agent.cancel"))
    init()
  }

  override fun createCenterPanel(): JComponent = panel

  private fun createPanel(): DialogPanel = panel {
    row { text(message("choose.agent.question")) }
    buttonsGroup {
      for (agent in agents) {
        row { radioButton(agent.type.title, agent.type).comment(agent.describe()) }
      }
    }.bind(::chosen)
    row { comment(message("agent.what.it.gets") + " " + message("choose.agent.later")) }
  }

  companion object {
    /** @return whether the person has chosen one of the [agents]. The choice is in the settings then */
    @RequiresEdt
    fun ask(project: Project, agents: List<InstalledAgent>): Boolean {
      val dialog = ChooseAgentDialog(project, agents)
      dialog.show()
      if (!dialog.isOK) return false
      AgentSettings.getInstance().choice = AgentChoice.Chosen(dialog.chosen)
      return true
    }
  }
}

/** The version and what is known about the sign-in, as HTML. */
@Nls
internal fun InstalledAgent.describe(): String {
  val version = version ?: message("agent.version.unknown")
  return when (problem) {
    AgentProblem.NOT_FOUND -> message("agent.not.found")
    AgentProblem.TOO_OLD -> message("agent.too.old", version, type.minVersion.orEmpty())
    AgentProblem.NOT_SIGNED_IN -> message("agent.not.signed.in", version, type.signInCommand)
    null -> {
      if (type.statusArguments != null) message("agent.signed.in", version)
      else message("agent.sign.in.unknown", version, type.signInCommand)
    }
  }
}
