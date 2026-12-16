package org.hyperskill.academy.learning

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ThreeComponentsSplitter
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowAnchor
import com.intellij.openapi.wm.ToolWindowType
import com.intellij.openapi.wm.ex.ToolWindowManagerListener
import com.intellij.toolWindow.ToolWindowHeadlessManagerImpl
import javax.swing.JComponent
import javax.swing.JPanel

class EduToolWindowHeadlessManager(private val project: Project) : ToolWindowHeadlessManagerImpl(project) {

  private val toolWindowsMap: MutableMap<String, ToolWindow> = mutableMapOf()

  /** The middle of the IDE window: the editor, and the tool window on the right, which is the last one that was shown */
  val splitter: ThreeComponentsSplitter = ThreeComponentsSplitter(false, true)
  val editor: JComponent = JPanel()

  init {
    splitter.setSize(2000, 1000)
    splitter.lastSize = 500
    splitter.innerComponent = editor
  }

  override val toolWindowIds: Array<String>
    get() = toolWindowsMap.keys.toTypedArray()
  override val toolWindowIdSet: Set<String>
    get() = toolWindowIds.toSet()
  override val toolWindows: List<ToolWindow>
    get() = toolWindowsMap.values.toList()

  override fun doRegisterToolWindow(id: String): ToolWindow {
    val toolWindow = EduMockToolWindow(id, project, this)
    toolWindowsMap[id] = toolWindow
    return toolWindow
  }

  @Suppress("OVERRIDE_DEPRECATION")
  override fun unregisterToolWindow(id: String) {
    toolWindowsMap.remove(id)
  }

  override fun getToolWindow(id: String?): ToolWindow? = toolWindowsMap[id]
}

private class EduMockToolWindow(
  private val id: String,
  private val project: Project,
  private val manager: EduToolWindowHeadlessManager
) : ToolWindowHeadlessManagerImpl.MockToolWindow(project) {

  private var isShown: Boolean = false
  private var type: ToolWindowType = ToolWindowType.DOCKED
  private val component = JPanel()

  override fun show(runnable: Runnable?) {
    if (isShown) return
    isShown = true
    manager.splitter.lastComponent = component
    project.messageBus.syncPublisher(ToolWindowManagerListener.TOPIC).toolWindowShown(this)
  }

  override fun hide(runnable: Runnable?) {
    if (!isShown) return
    isShown = false
    if (manager.splitter.lastComponent == component) {
      manager.splitter.lastComponent = null
    }
    project.messageBus.syncPublisher(ToolWindowManagerListener.TOPIC).stateChanged(manager)
  }

  override fun isVisible(): Boolean = isShown
  override fun getId(): String = id
  override fun getComponent(): JComponent = component
  override fun getAnchor(): ToolWindowAnchor = ToolWindowAnchor.RIGHT
  override fun getType(): ToolWindowType = type

  override fun setType(type: ToolWindowType, runnable: Runnable?) {
    this.type = type
    project.messageBus.syncPublisher(ToolWindowManagerListener.TOPIC).stateChanged(manager)
  }
}
