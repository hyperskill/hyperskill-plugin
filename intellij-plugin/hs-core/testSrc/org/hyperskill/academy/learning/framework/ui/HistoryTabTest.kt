package org.hyperskill.academy.learning.framework.ui

import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.util.ui.UIUtil
import org.hyperskill.academy.learning.EduTestCase
import org.hyperskill.academy.learning.courseFormat.ext.allTasks
import org.hyperskill.academy.learning.framework.impl.FrameworkLessonManagerImpl
import org.hyperskill.academy.learning.framework.impl.FrameworkStorage
import org.hyperskill.academy.learning.framework.impl.getStorageRef
import org.hyperskill.academy.learning.framework.storage.FileEntry
import org.junit.Test
import javax.swing.JTextPane
import javax.swing.event.HyperlinkEvent

class HistoryTabTest : EduTestCase() {

  @Test
  fun `test history lists every commit of a long history with a merge page by page`() {
    val course = courseWithFiles {
      frameworkLesson("lesson1") {
        eduTask("task1") {
          taskFile("task.txt", "stage 1")
        }
      }
    }
    val task = course.allTasks.single()
    val ref = task.getStorageRef()

    val storagePath = FrameworkLessonManagerImpl.constructStoragePath(project)
    FrameworkStorage.deleteFiles(storagePath)
    Disposer.register(testRootDisposable) { FrameworkStorage.deleteFiles(storagePath) }
    val storage = FrameworkStorage(storagePath, FrameworkLessonManagerImpl.VERSION)
    Disposer.register(testRootDisposable, storage)

    val savedCommits = mutableListOf<String>()
    fun save(ref: String, content: String, parentRef: String? = null) {
      storage.saveSnapshot(ref, mapOf("task.txt" to FileEntry(content)), parentRef, "Auto-save")
      savedCommits += storage.resolveRef(ref)!!
    }
    // A short side and a long side from one base, merged into the stage's ref
    save("base", "base")
    repeat(3) { save("side", "side $it", parentRef = "base") }
    repeat(2 * HistoryTab.PAGE_SIZE + 30) { save(ref, "main $it", parentRef = "base") }
    storage.saveMergeSnapshot(ref, mapOf("task.txt" to FileEntry("merged")), listOf(ref, "side"), "Merge")
    val merge = storage.resolveRef(ref)!!
    savedCommits += merge

    val tab = HistoryTab(project)
    Disposer.register(testRootDisposable, tab)
    tab.update(task)
    PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
    val textPane = UIUtil.findComponentOfType(tab, JTextPane::class.java) ?: error("No text in the History tab")

    assertEquals(HistoryTab.PAGE_SIZE, textPane.commitLinks().size)
    assertEquals(merge, textPane.commitLinks().first())
    assertTrue(textPane.hasShowMoreLink())

    textPane.clickShowMore()
    assertEquals(2 * HistoryTab.PAGE_SIZE, textPane.commitLinks().size)
    assertTrue(textPane.hasShowMoreLink())

    textPane.clickShowMore()
    val commitLinks = textPane.commitLinks()
    assertEquals(savedCommits.size, commitLinks.size)
    assertEquals(savedCommits.toSet(), commitLinks.toSet())
    assertFalse(textPane.hasShowMoreLink())
  }

  private fun JTextPane.commitLinks(): List<String> =
    COMMIT_LINK.findAll(text).map { it.groupValues[1] }.toList()

  private fun JTextPane.hasShowMoreLink(): Boolean = HistoryLinkHandler.SHOW_MORE_LINK in text

  private fun JTextPane.clickShowMore() {
    fireHyperlinkUpdate(HyperlinkEvent(this, HyperlinkEvent.EventType.ACTIVATED, null, HistoryLinkHandler.SHOW_MORE_LINK))
    PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
  }

  companion object {
    private val COMMIT_LINK = Regex("""history://diff/([0-9a-f]+)""")
  }
}
