package org.hyperskill.academy.learning.framework.impl

import com.intellij.openapi.diagnostic.logger
import org.hyperskill.academy.learning.courseFormat.FrameworkLesson
import org.hyperskill.academy.learning.courseFormat.TaskFile
import org.hyperskill.academy.learning.courseFormat.ext.isTestFile
import org.hyperskill.academy.learning.courseFormat.ext.shouldBePropagated
import org.hyperskill.academy.learning.courseFormat.ext.testDirs
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.framework.storage.FileEntry

private val LOG = logger<FrameworkLessonManagerImpl>()

// PERSISTED - do not rename; stored in framework storage snapshots.
private const val LEARNER_MODIFIED_METADATA_KEY = "learnerModified"

/**
 * Returns the state of all non-test files for this task (user-editable files).
 * This includes both template files (visible, editable) and learner-created files.
 *
 * Test files are excluded here because they are handled separately.
 * For full snapshot including tests, use [allFilesIncludingTests].
 */
internal val Task.allFiles: FLTaskState
  get() = taskFiles
    .filterValues { !it.isTestFile }
    .mapValues { it.value.contents.textualRepresentation }

/**
 * Returns ALL files for this task including test files.
 * Used for creating complete snapshots. Learner-created files are excluded because
 * this task model state represents author-provided files; learner files are read from disk.
 */
internal val Task.allFilesIncludingTests: FLTaskState
  get() = taskFiles
    .filterValues { !it.isLearnerCreated }
    .mapValues { it.value.contents.textualRepresentation }

/**
 * Splits the files into the ones that go to the next stages together with the learner's changes, and the ones that every
 * stage has its own version of: the tests and the files that the learner doesn't see or can't edit.
 */
internal fun FLTaskState.split(task: Task) = splitByKey { path ->
  val taskFile = task.taskFiles[path]
  // ALT-10961: Also filter out test files by path pattern, not just by taskFile properties.
  // This handles the case where test files exist in externalState (submission) but not in task.taskFiles.
  val taskTestDirs = task.testDirs
  // Check if file is in a test directory
  val isInTestDir = taskTestDirs.any { testDir -> path.startsWith("$testDir/") || path == testDir }
  // Also check for common test file patterns (tests.py, test_*.py, *_test.py)
  val fileName = path.substringAfterLast('/')
  val isTestFileName = fileName == "tests.py" || fileName.startsWith("test_") || fileName.endsWith("_test.py")
  val isTestFilePath = isInTestDir || isTestFileName
  if (isTestFilePath) {
    LOG.info("split: path='$path' excluded as test file")
    return@splitByKey false
  }
  val result = taskFile?.shouldBePropagated() ?: true
  if (!result) {
    LOG.debug("split: path='$path' excluded, isVisible=${taskFile.isVisible}, isEditable=${taskFile.isEditable}")
  }
  result
}

private fun FLTaskState.splitByKey(predicate: (String) -> Boolean): Pair<FLTaskState, FLTaskState> {
  val positive = HashMap<String, String>()
  val negative = HashMap<String, String>()

  for ((path, text) in this) {
    val state = if (predicate(path)) positive else negative
    state[path] = text
  }

  return positive to negative
}

/**
 * Resolves metadata for a file entry using the following priority:
 * 1. Path patterns (test files are ALWAYS non-visible, non-propagatable)
 * 2. task.taskFiles (from API)
 * 3. Default metadata (visible, editable, propagatable)
 */
internal fun resolveFileEntryMetadata(
  path: String,
  content: String,
  task: Task,
  testDirs: List<String> = task.testDirs,
  taskFiles: Map<String, TaskFile> = task.taskFiles
): FileEntry {
  // 1. Path patterns have highest priority - test files are ALWAYS hidden/non-propagatable
  if (FileEntry.isTestFilePath(path, testDirs)) {
    return FileEntry.create(content, visible = false, editable = false, propagatable = false)
  }

  // 2. Check task.taskFiles - metadata from API (author's intent)
  val taskFile = taskFiles[path]
  if (taskFile != null) {
    return FileEntry.create(
      content = content,
      visible = taskFile.isVisible,
      editable = taskFile.isEditable,
      propagatable = taskFile.shouldBePropagated()
    )
  }

  // 3. Default: user file (visible, editable, propagatable)
  return FileEntry(content)
}

internal fun FileEntry.withLearnerModification(): FileEntry {
  return copy(metadata = metadata + (LEARNER_MODIFIED_METADATA_KEY to true))
}

internal val FileEntry.hasLearnerModification: Boolean
  get() = metadata[LEARNER_MODIFIED_METADATA_KEY] as? Boolean == true

/**
 * Get the parent task's storage ref.
 * For a task at index N, the parent is the task at index N-1.
 * Returns null if there's no parent (first task in lesson).
 */
internal fun getParentRef(task: Task): String? {
  val lesson = task.lesson as? FrameworkLesson ?: return null
  val taskIndex = task.index
  return if (taskIndex > 1) {
    lesson.taskList.getOrNull(taskIndex - 2)?.getStorageRef()
  } else null
}
