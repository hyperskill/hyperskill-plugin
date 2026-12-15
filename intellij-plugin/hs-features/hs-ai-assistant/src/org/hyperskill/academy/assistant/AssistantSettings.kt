package org.hyperskill.academy.assistant

import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Condition
import com.intellij.openapi.util.registry.Registry
import org.hyperskill.academy.learning.EduUtilsKt.isEduProject

/**
 * The switches of the prototype. All of them are registry keys from `hs-ai-assistant.xml`.
 */
internal object AssistantSettings {
  val isEnabled: Boolean
    get() = Registry.`is`("hyperskill.assistant.enabled", false)

  val backend: BackendChoice
    get() = when (Registry.get("hyperskill.assistant.backend").selectedOption) {
      "claude" -> BackendChoice.CLAUDE
      "prepared" -> BackendChoice.PREPARED
      else -> BackendChoice.AUTO
    }

  val claudePath: String? get() = text("hyperskill.assistant.claude.path")
  val claudeModel: String? get() = text("hyperskill.assistant.claude.model")
  val claudeEffort: String? get() = text("hyperskill.assistant.claude.effort")

  private fun text(key: String): String? = Registry.stringValue(key).trim().ifEmpty { null }

  enum class BackendChoice { AUTO, CLAUDE, PREPARED }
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
