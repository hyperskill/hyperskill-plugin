package org.hyperskill.academy.assistant.ui

import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.dsl.listCellRenderer.listCellRenderer
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.Job
import org.hyperskill.academy.assistant.AgentChoice
import org.hyperskill.academy.assistant.AgentSettings
import org.hyperskill.academy.assistant.AssistantSettings
import org.hyperskill.academy.assistant.agent.AgentType
import org.hyperskill.academy.assistant.agent.InstalledAgent
import org.hyperskill.academy.assistant.backend.AssistantBackends
import org.hyperskill.academy.assistant.backend.BackendState
import org.hyperskill.academy.assistant.messages.EduAssistantBundle.message
import org.hyperskill.academy.learning.settings.EduConfigurable
import org.hyperskill.academy.learning.settings.OptionsProvider
import org.jetbrains.annotations.VisibleForTesting
import java.util.EnumMap
import javax.swing.JComponent
import javax.swing.JEditorPane
import javax.swing.event.DocumentEvent
import javax.swing.text.JTextComponent

/**
 * The part of `Settings | Tools | Hyperskill` about the assistant: who answers, where the program is and which model it takes.
 */
internal class AssistantOptions : OptionsProvider {
  private val agentBox = ComboBox((AgentType.entries.map(AgentChoice::Chosen) + AgentChoice.Prepared).toTypedArray<AgentChoice?>())
  private val pathField = TextFieldWithBrowseButton()
  private val modelField = JBTextField()
  private var status: JEditorPane? = null

  /** What is in the fields, for every agent: another one can be looked at without losing what was typed. */
  private val drafts: MutableMap<AgentType, Draft> = EnumMap(AgentType::class.java)

  /** What [agentBox] showed before the person touched it. */
  private var shownChoice: AgentChoice? = null

  /** `null` while the plugin is still looking for the agents. */
  private var found: Map<AgentType, InstalledAgent>? = null
  private var search: Job? = null
  private var isFillingIn = false

  @get:VisibleForTesting
  val isSearching: Boolean get() = found == null

  private val settings: AgentSettings get() = AgentSettings.getInstance()
  private val selectedAgent: AgentType? get() = (agentBox.selectedItem as? AgentChoice.Chosen)?.agent

  override fun isAvailable(): Boolean = AssistantSettings.isEnabled

  override fun getDisplayName(): String = message("settings.title")

  override fun createComponent(): JComponent {
    agentBox.renderer = listCellRenderer(message("settings.agent.not.chosen")) {
      val choice = value
      text(if (choice is AgentChoice.Chosen) choice.agent.title else message("settings.agent.none"))
      if (choice is AgentChoice.Chosen && found?.contains(choice.agent) == false) {
        text(message("settings.agent.absent")) { foreground = greyForeground }
      }
    }
    agentBox.addActionListener { if (!isFillingIn) showAgent() }
    val descriptor = FileChooserDescriptorFactory.createSingleFileDescriptor().withTitle(message("settings.path.title"))
    pathField.addBrowseFolderListener(null, descriptor)
    onTyping(pathField.textField) { draft, text -> draft.path = text; findAgents() }
    onTyping(modelField) { draft, text -> draft.model = text }

    val content = panel {
      group(message("settings.title")) {
        row(message("settings.agent")) {
          cell(agentBox)
          link(message("settings.find.again")) { findAgents() }
        }
        row("") { status = comment("", LINE_LENGTH).component }
        row(message("settings.path")) { cell(pathField).align(AlignX.FILL) }
        row(message("settings.model")) { cell(modelField).align(AlignX.FILL) }
        row { comment(message("agent.what.it.gets"), LINE_LENGTH) }
      }
    }
    content.border = JBUI.Borders.emptyRight(8)
    reset()
    return content
  }

  private fun onTyping(field: JTextComponent, action: (Draft, String) -> Unit) {
    field.document.addDocumentListener(object : DocumentAdapter() {
      override fun textChanged(e: DocumentEvent) {
        val draft = selectedAgent?.let(drafts::get) ?: return
        if (!isFillingIn) action(draft, field.text.trim())
      }
    })
  }

  private fun findAgents() {
    search?.cancel()
    found = null
    showStatus()
    val paths = drafts.mapValues { it.value.path.ifEmpty { null } }
    search = AssistantBackends.getInstance().findAgents(paths::get) { agents ->
      found = agents.associateBy { it.type }
      if (agentBox.selectedItem == null) showChoiceInUse()
      showAgent()
    }
  }

  /** While the person has not chosen, the page shows the agent only if the registry has made it answer. */
  private fun showChoiceInUse() {
    val choice = settings.choice
    shownChoice = if (choice != AgentChoice.Undecided) choice
    else {
      (AssistantBackends.getInstance().state as? BackendState.Live)?.agent?.let(AgentChoice::Chosen)
    }
    fillIn { agentBox.selectedItem = shownChoice }
  }

  private fun showAgent() {
    val agent = selectedAgent
    val draft = agent?.let(drafts::get)
    fillIn {
      if (pathField.text.trim() != draft?.path.orEmpty()) pathField.text = draft?.path.orEmpty()
      if (modelField.text.trim() != draft?.model.orEmpty()) modelField.text = draft?.model.orEmpty()
    }
    pathField.isEnabled = agent != null
    modelField.isEnabled = agent != null
    (pathField.textField as JBTextField).emptyText.text = agent?.let { found?.get(it) }?.program?.path.orEmpty()
    modelField.emptyText.text = if (agent == null) "" else agent.defaultModel ?: message("settings.model.default")
    showStatus()
    agentBox.repaint()
  }

  private fun showStatus() {
    val agent = selectedAgent
    val found = found
    status?.text = when {
      agentBox.selectedItem == AgentChoice.Prepared -> message("settings.status.prepared")
      found == null -> message("settings.status.searching")
      agent == null -> when (found.size) {
        0 -> message("settings.status.no.agents")
        1 -> message("settings.status.not.chosen.one", found.keys.single().title)
        else -> message("settings.status.not.chosen")
      }
      else -> found[agent]?.describe() ?: message("agent.not.found")
    }
  }

  private fun fillIn(action: () -> Unit) {
    isFillingIn = true
    try {
      action()
    }
    finally {
      isFillingIn = false
    }
  }

  override fun isModified(): Boolean = agentBox.selectedItem != shownChoice || drafts.any { (agent, draft) -> draft != savedDraft(agent) }

  override fun apply() {
    val choice = agentBox.selectedItem as AgentChoice?
    if (choice != null && choice != shownChoice) settings.choice = choice
    shownChoice = choice
    for ((agent, draft) in drafts) settings.set(agent, draft.path, draft.model)
    AssistantBackends.getInstance().settingsChanged()
  }

  override fun reset() {
    for (agent in AgentType.entries) drafts[agent] = savedDraft(agent)
    showChoiceInUse()
    showAgent()
    findAgents()
  }

  private fun savedDraft(agent: AgentType) = Draft(settings.pathOf(agent).orEmpty(), settings.modelOf(agent).orEmpty())

  override fun disposeUIResources() {
    search?.cancel()
    status = null
  }

  private data class Draft(var path: String, var model: String)

  companion object {
    /** With the usual 70 characters the page is a little wider than its place in the window of the settings. */
    private const val LINE_LENGTH = 60

    fun open(project: Project) = ShowSettingsUtil.getInstance().showSettingsDialog(project, EduConfigurable::class.java)
  }
}
