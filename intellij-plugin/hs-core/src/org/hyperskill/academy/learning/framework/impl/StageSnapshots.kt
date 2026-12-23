package org.hyperskill.academy.learning.framework.impl

import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import org.hyperskill.academy.learning.EduUtilsKt
import org.hyperskill.academy.learning.configuration.excludeFromArchive
import org.hyperskill.academy.learning.courseFormat.ext.configurator
import org.hyperskill.academy.learning.courseFormat.ext.testDirs
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.framework.storage.FileEntry
import org.hyperskill.academy.learning.isToEncodeContent
import org.hyperskill.academy.learning.loadEncodedContent
import org.hyperskill.academy.learning.yaml.YamlFormatSynchronizer

/**
 * Collects what a stage consists of: the learner's files are read from disk, and the author's files that the learner
 * doesn't edit are taken from [nonPropagatableFiles].
 */
internal class StageSnapshots(
  private val project: Project,
  private val nonPropagatableFiles: NonPropagatableFiles,
  private val templates: OriginalTemplates
) {
  /**
   * Reads ALL files from task directory, including user-created files.
   * This is needed to capture user-created files that are not in the template.
   *
   * @param taskDir The task directory to read files from
   * @param task The task (used to filter out test directories)
   * @return Map of file paths to content
   */
  fun readFromDisk(taskDir: VirtualFile, task: Task): FLTaskState {
    val result = HashMap<String, String>()
    val documentManager = FileDocumentManager.getInstance()
    val testDirs = task.testDirs
    val configurator = task.course.configurator

    // Recursively collect all files from task directory
    fun collectFiles(dir: VirtualFile, pathPrefix: String = "") {
      for (child in dir.children) {
        if (configurator?.excludeFromArchive(project, child) == true) continue
        val relativePath = if (pathPrefix.isEmpty()) child.name else "$pathPrefix/${child.name}"

        if (child.isDirectory) {
          // Skip test directories - they will be handled separately
          val isTestDir = testDirs.any { testDir ->
            relativePath == testDir || relativePath.startsWith("$testDir/")
          }
          if (!isTestDir) {
            collectFiles(child, relativePath)
          }
        }
        else {
          // Read file content
          val text = if (child.isToEncodeContent) {
            child.loadEncodedContent(isToEncodeContent = true)
          }
          else {
            runReadAction { documentManager.getDocument(child)?.text }
          }

          if (text != null) {
            result[relativePath] = text
          }
        }
      }
    }

    collectFiles(taskDir)
    return templates.withoutDeletedFiles(result, task)
  }

  /**
   * Builds complete task state for snapshot: user files from disk + non-propagatable files from cache.
   * Non-propagatable files (test files, hidden files) are taken from cache (not disk)
   * because disk may have files from another stage.
   *
   * Returns FileEntry objects with metadata (visible, editable, propagatable) extracted from TaskFile objects.
   *
   * @param task The task to build state for
   * @param userFilesFromDisk User files read from disk (propagatable files)
   * @return Complete state with user files and non-propagatable files as FileEntry objects
   */
  fun build(
    task: Task,
    userFilesFromDisk: FLTaskState
  ): Map<String, FileEntry> {
    val result = HashMap<String, FileEntry>()
    val testDirs = task.testDirs

    // Add user files with metadata from task.taskFiles or path patterns
    for ((path, content) in userFilesFromDisk) {
      result[path] = resolveFileEntryMetadata(path, content, task, testDirs)
    }

    // Add non-propagatable files from cache, API, storage, or task.taskFiles (in that priority order)
    for ((path, taskFile) in nonPropagatableFiles.get(task)) {
      val content = taskFile.contents.textualRepresentation
      result[path] = resolveFileEntryMetadata(path, content, task, testDirs)
    }

    return result
  }

  /**
   * Registers the learner's files on disk that [task] does not list as learner-created and writes them to
   * task-info.yaml, as [org.hyperskill.academy.learning.handlers.UserCreatedFileListener] does for a file created
   * in the IDE. A file created by the Hyperskill extension for VS Code, git or a command line tool never reaches
   * the listener; once registered, it is submitted with the stage and carried to the next one like any other.
   *
   * @param propagatableFiles the propagatable files of [task] read from disk
   */
  fun registerUntrackedLearnerFiles(task: Task, propagatableFiles: FLTaskState) {
    val untrackedPaths = propagatableFiles.keys.filter { path ->
      task.getTaskFile(path) == null && !EduUtilsKt.isTaskDescriptionFile(path)
    }
    if (untrackedPaths.isEmpty()) return

    for (path in untrackedPaths.sorted()) {
      task.addTaskFile(path).isLearnerCreated = true
    }
    LOG.info("Registered learner files missing from the task files of '${task.name}': ${untrackedPaths.joinToString()}")
    YamlFormatSynchronizer.saveItem(task)
  }

  companion object {
    private val LOG = logger<FrameworkLessonManagerImpl>()
  }
}
