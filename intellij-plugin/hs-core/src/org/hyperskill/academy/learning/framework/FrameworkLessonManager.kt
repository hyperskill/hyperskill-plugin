package org.hyperskill.academy.learning.framework

import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import org.hyperskill.academy.learning.EduTestAware
import org.hyperskill.academy.learning.courseFormat.FrameworkLesson
import org.hyperskill.academy.learning.courseFormat.TaskFile
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import java.util.concurrent.CompletableFuture

interface FrameworkLessonManager : EduTestAware {
  fun prepareNextTask(lesson: FrameworkLesson, taskDir: VirtualFile, showDialogIfConflict: Boolean)
  fun preparePrevTask(lesson: FrameworkLesson, taskDir: VirtualFile, showDialogIfConflict: Boolean)

  fun saveExternalChanges(task: Task, externalState: Map<String, String>, submissionId: Long? = null)
  fun updateUserChanges(task: Task, newInitialState: Map<String, String>, newTaskFiles: Map<String, TaskFile> = emptyMap())

  /**
   * Adds new files to an existing snapshot without overwriting existing files.
   * Used when server adds new template files to a task that user has already visited.
   *
   * @param task the task whose snapshot should be updated
   * @param newFiles map of new file paths to their contents
   */
  fun addNewFilesToSnapshot(task: Task, newFiles: Map<String, String>)

  fun getChangesTimestamp(task: Task): Long

  /**
   * Retrieves the state of a given task in a framework lesson.
   *
   * @param lesson the framework lesson containing the task
   * @param task the task for which to retrieve the state
   * @return a map representing the state of the task, where the keys are the file paths, and the values are the file contents
   */
  fun getTaskState(lesson: FrameworkLesson, task: Task): Map<String, String>

  /**
   * Stores original test files from API for a task.
   * These files will be used to recreate test files with correct content when navigating between stages.
   * Should be called after creating tasks from API response.
   *
   * Note: This method does NOT overwrite existing cache entries to protect API data.
   * Use [updateOriginalTestFiles] when you need to update cache with fresh data (e.g., after course update).
   *
   * @param task the task whose test files should be stored
   */
  fun storeOriginalTestFiles(task: Task)

  /**
   * Updates original test files cache for a task, overwriting any existing cached data.
   * Use this method when updating test files from remote server (e.g., during course update).
   * Unlike [storeOriginalTestFiles], this method WILL overwrite existing cache entries.
   *
   * @param task the task whose test files cache should be updated
   */
  fun updateOriginalTestFiles(task: Task)

  /**
   * Updates test files in an existing storage snapshot for a task.
   * Used when server updates test files - we need to update the persisted snapshot
   * so that navigation uses the new test files.
   *
   * @param task the task whose snapshot should be updated with new test files
   */
  fun updateSnapshotTestFiles(task: Task)

  /**
   * Updates original template files cache for a task, overwriting any existing cached data.
   * Use this method when updating template files from remote server (e.g., during course update).
   * Unlike [storeOriginalTemplateFiles], this method WILL overwrite existing cache entries.
   *
   * @param task the task whose template files cache should be updated
   */
  fun updateOriginalTemplateFiles(task: Task)

  /**
   * Stores original template files (visible non-test files) from API for a task.
   * These templates are used for calculating user changes correctly in [saveExternalChanges].
   * Should be called after creating tasks from API response.
   *
   * IMPORTANT: Call this when task files are loaded from API (fresh data).
   * Do NOT call after user may have modified files, as TaskFile.contents may be stale.
   *
   * @param task the task whose template files should be stored
   */
  fun storeOriginalTemplateFiles(task: Task)

  /**
   * Retrieves cached original test files for a task.
   * These are the test files that were stored from API response when the task was created/updated.
   *
   * @param task the task whose test files should be retrieved
   * @return collection of cached test files, or null if no cached files exist for this task
   */
  fun getOriginalTestFiles(task: Task): Collection<TaskFile>?

  /**
   * Ensures test files are cached for a task, loading from API if necessary.
   * This should be called before using [getOriginalTestFiles] when the cache might be empty
   * (e.g., after IDE restart when data is loaded from YAML instead of API).
   *
   * IMPORTANT (ALT-10961): Never falls back to task.taskFiles as it may be corrupted
   * with test content from another stage in framework lessons.
   *
   * @param task the task whose test files should be cached
   * @return true if test files are now cached (either already were or successfully loaded from API),
   *         false if loading from API failed
   */
  fun ensureTestFilesCached(task: Task): Boolean

  /**
   * Starts loading test files of all tasks of [lesson] from API in the background, except for those already cached.
   * The cache lives as long as the project is open, so call this when it opens: switching stages and saving files
   * happen on EDT, which must not wait for the server.
   *
   * @return the loading. It ends normally even if the files can't be loaded
   */
  fun preloadOriginalTestFiles(lesson: FrameworkLesson): CompletableFuture<Void>

  /** Whether [waitForOriginalTestFiles] has nothing to wait for: test files of all [tasks] are in the cache or in the storage */
  fun areOriginalTestFilesAvailable(tasks: List<Task>): Boolean

  /**
   * Makes test files of [tasks] available before [prepareNextTask] and [preparePrevTask], which run on EDT.
   * If a task has neither cached files nor a snapshot in the storage to take them from, waits for API under a progress
   * dialog: it keeps the IDE alive and the learner can cancel it. When the files can't be loaded, or the learner
   * cancels, the files of the task itself are used.
   *
   * It rarely has to wait, see [preloadOriginalTestFiles]. When the learner hasn't asked for another stage, don't make them
   * look at the dialog: check [areOriginalTestFilesAvailable] and wait for the loading in the background.
   */
  fun waitForOriginalTestFiles(lesson: FrameworkLesson, tasks: List<Task>)

  /**
   * Ensures template files (visible non-test files) are cached for a task, loading from API if necessary.
   * This should be called before [saveExternalChanges] when the cache might be empty
   * (e.g., after IDE restart when data is loaded from YAML instead of API).
   *
   * Unlike [storeOriginalTemplateFiles], this method loads fresh data from API
   * instead of using potentially stale task.taskFiles.
   *
   * @param task the task whose template files should be cached
   * @return true if template files are now cached (either already were or successfully loaded from API),
   *         false if loading from API failed
   */
  fun ensureTemplateFilesCached(task: Task): Boolean

  /**
   * Synchronizes the lesson's currentTaskIndex with the storage HEAD.
   * This should be called when opening a project to ensure the in-memory state
   * matches the persisted storage state.
   *
   * @param lesson the framework lesson to synchronize
   * @return true if synchronization was successful, false if HEAD is not set or doesn't match any task
   */
  fun syncCurrentTaskIndexFromStorage(lesson: FrameworkLesson): Boolean

  /**
   * Returns the task whose files the storage HEAD says are in the lesson's task directory, or `null` if the storage has
   * no HEAD yet or the HEAD matches no task of the lesson.
   * Unlike [syncCurrentTaskIndexFromStorage], it changes neither the lesson nor the storage.
   */
  fun findTaskAtStorageHead(lesson: FrameworkLesson): Task?

  companion object {
    fun getInstance(project: Project): FrameworkLessonManager = project.service()
  }
}
