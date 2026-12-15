package org.hyperskill.academy.learning.storage

import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.testFramework.PlatformTestUtil
import org.hyperskill.academy.coursecreator.yaml.createConfigFiles
import org.hyperskill.academy.learning.EduTestCase
import org.hyperskill.academy.learning.courseDir
import org.hyperskill.academy.learning.courseFormat.InMemoryTextualContents
import org.hyperskill.academy.learning.courseFormat.TaskFile
import org.hyperskill.academy.learning.courseFormat.ext.getDir
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.yaml.YamlConfigSettings.configFileName
import org.hyperskill.academy.learning.yaml.YamlFormatSynchronizer
import org.junit.Test
import java.util.concurrent.Executor
import kotlin.concurrent.thread

/**
 * Saving a config writes the contents of its files to the storage off the calling thread (#14).
 * The tests hold the writes in [ManualExecutor] to see what happens while they are not done.
 */
class LearningObjectsPersistenceTest : EduTestCase() {

  private val executor = ManualExecutor()

  override fun createCourse() {
    courseWithFiles {
      lesson {
        eduTask {
          taskFile("a.txt", "initial")
        }
      }
    }
    createConfigFiles(project)
  }

  @Test
  fun `test config is written only after the contents of its files are in the storage`() {
    val task = findTask(0, 0)
    storageManager.setPersistenceExecutor(executor)

    task.addTaskFile(TaskFile("b.txt", InMemoryTextualContents("new file")))
    YamlFormatSynchronizer.saveItem(task)
    PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()

    // The save returned while the contents were not written yet, and the config does not list the file so far
    assertEquals(1, executor.pending)
    assertFalse(taskConfigText(task).contains("b.txt"))

    executor.runAll()
    PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()

    assertTrue(taskConfigText(task).contains("b.txt"))
    val contents = task.taskFiles.getValue("b.txt").contents
    assertTrue(contents is ContentsFromLearningObjectsStorage)
    assertEquals("new file", contents.textualRepresentation)
  }

  @Test
  fun `test the storage gets the latest contents when two saves overlap`() {
    val task = findTask(0, 0)
    val taskFile = task.taskFiles.getValue("a.txt")
    storageManager.setPersistenceExecutor(executor)

    taskFile.contents = InMemoryTextualContents("first")
    YamlFormatSynchronizer.saveItem(task)
    taskFile.contents = InMemoryTextualContents("second")
    YamlFormatSynchronizer.saveItem(task)

    // If both writes ran at once, the first one could end last. Newest first models that
    executor.runAll(newestFirst = true)
    PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()

    val contents = taskFile.contents
    assertTrue(contents is ContentsFromLearningObjectsStorage)
    assertEquals("second", contents.textualRepresentation)
  }

  @Test
  fun `test contents that are being written are not written again`() {
    val task = findTask(0, 0)
    storageManager.setPersistenceExecutor(executor)

    task.taskFiles.getValue("a.txt").contents = InMemoryTextualContents("changed")
    YamlFormatSynchronizer.saveItem(task)
    YamlFormatSynchronizer.saveItem(task)

    assertEquals(1, executor.pending)
    executor.runAll()
    PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
  }

  @Test
  fun `test disposing waits for the contents to be written`() {
    val task = findTask(0, 0)
    val taskFile = task.taskFiles.getValue("a.txt")
    taskFile.contents = InMemoryTextualContents("written at close")

    // Another instance, so that disposing it leaves the project's own storage manager to the other tests
    val manager = LearningObjectsStorageManager(project)
    manager.setPersistenceExecutor { write -> thread { Thread.sleep(300); write.run() } }
    manager.persistTaskEduFiles(task)
    Disposer.dispose(manager)

    assertTrue(taskFile.contents is ContentsFromLearningObjectsStorage)
  }

  private val storageManager: LearningObjectsStorageManager
    get() = LearningObjectsStorageManager.getInstance(project)

  private fun taskConfigText(task: Task): String {
    val configFile = task.getDir(project.courseDir)!!.findChild(task.configFileName)!!
    return VfsUtil.loadText(configFile)
  }

  private class ManualExecutor : Executor {
    private val writes = ArrayDeque<Runnable>()

    val pending: Int get() = synchronized(writes) { writes.size }

    override fun execute(command: Runnable) {
      synchronized(writes) { writes.add(command) }
    }

    /**
     * Runs the writes, including those that the ones it runs start
     */
    fun runAll(newestFirst: Boolean = false) {
      while (true) {
        val next = synchronized(writes) { if (newestFirst) writes.removeLastOrNull() else writes.removeFirstOrNull() } ?: break
        next.run()
      }
    }
  }
}
