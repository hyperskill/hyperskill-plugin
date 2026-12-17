package org.hyperskill.academy.assistant.ui

import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.ui.content.ContentFactory
import org.hyperskill.academy.assistant.model.ChatMessage

internal class AssistantToolWindowFactory : ToolWindowFactory, DumbAware {
  override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
    val panel = AssistantPanel(project, toolWindow.disposable)
    val content = ContentFactory.getInstance().createContent(panel, null, false)
    content.preferredFocusableComponent = panel.input
    toolWindow.contentManager.addContent(content)
  }

  companion object {
    /** The same as in `hs-ai-assistant.xml`. */
    const val ID = "Assistant"

    fun openChat(project: Project, message: ChatMessage) {
      val toolWindow = ToolWindowManager.getInstance(project).getToolWindow(ID) ?: return
      toolWindow.activate {
        (toolWindow.contentManager.getContent(0)?.component as? AssistantPanel)?.scrollTo(message)
      }
    }
  }
}
