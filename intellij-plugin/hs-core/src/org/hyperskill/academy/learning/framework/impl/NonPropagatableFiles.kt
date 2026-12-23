package org.hyperskill.academy.learning.framework.impl

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ex.ApplicationUtil
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.project.Project
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.concurrency.annotations.RequiresEdt
import org.hyperskill.academy.learning.Err
import org.hyperskill.academy.learning.Ok
import org.hyperskill.academy.learning.computeUnderProgress
import org.hyperskill.academy.learning.courseFormat.FrameworkLesson
import org.hyperskill.academy.learning.courseFormat.TaskFile
import org.hyperskill.academy.learning.courseFormat.ext.shouldBePropagated
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.hyperskill.academy.learning.onError
import org.hyperskill.academy.learning.stepik.PyCharmStepOptions
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillConnector
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillStepSource
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap

/**
 * The author's files that every stage has its own version of: the tests and the files that the learner doesn't see or
 * can't edit (non-propagatable files, i.e. `!shouldBePropagated()`).
 *
 * All the stages share one directory, so the files on disk may belong to another stage. The original ones come from API and
 * stay in memory while the project is open.
 */
internal class NonPropagatableFiles(private val project: Project, private val storage: () -> FrameworkStorage) {
  // By step ID
  private val cache = ConcurrentHashMap<Int, Map<String, TaskFile>>()

  // Steps that the server returned without any files, e.g. code problems: there is nothing to load for them
  private val stepsWithoutFiles: MutableSet<Int> = ConcurrentHashMap.newKeySet()

  // Running loads of files of several tasks (by step ID). Guarded by itself
  private val runningLoads = HashMap<Int, CompletableFuture<Void>>()

  fun getCached(task: Task): Map<String, TaskFile>? = cache[task.id]

  fun clear() {
    cache.clear()
    stepsWithoutFiles.clear()
  }

  /** Doesn't overwrite the files that are cached already */
  fun store(task: Task) {
    // ALT-10961: Don't overwrite cache if it already contains data loaded from API.
    // This is important because task.taskFiles may contain stale data from disk
    // (in framework lessons, all stages share the same task directory).
    // Data loaded from API via loadFromApi() is always correct.
    if (cache.containsKey(task.id)) {
      LOG.info("Cache already contains non-propagatable files for task '${task.name}' (step ${task.id}), not overwriting")
      return
    }
    putToCache(task)
  }

  /** Overwrites the cached files */
  fun update(task: Task) {
    // Force update the cache, used when task files are updated from remote server
    // (e.g., during course update). Unlike store, this WILL overwrite.
    // Pass forceUpdate=true to handle the case when author removes all non-propagatable files.
    LOG.info("Force updating non-propagatable files cache for task '${task.name}' (step ${task.id})")
    putToCache(task, forceUpdate = true)
  }

  private fun putToCache(task: Task, forceUpdate: Boolean = false) {
    // Non-propagatable files: test files + hidden files (invisible or non-editable)
    val nonPropagatableFiles = task.taskFiles.filterValues { taskFile ->
      !taskFile.isLearnerCreated && !taskFile.shouldBePropagated()
    }
    if (nonPropagatableFiles.isNotEmpty()) {
      // Create copies of TaskFile objects to prevent modification when original task.taskFiles changes
      // This is important because task.taskFiles contents can be updated (e.g., during Update Course)
      // and we want to preserve the original file contents
      val copiedFiles = nonPropagatableFiles.mapValues { (_, taskFile) ->
        TaskFile(taskFile.name, taskFile.contents).also {
          it.isVisible = taskFile.isVisible
          it.isEditable = taskFile.isEditable
          it.isLearnerCreated = taskFile.isLearnerCreated
        }
      }
      cache[task.id] = copiedFiles
      val filesInfo = copiedFiles.entries.joinToString { (name, file) ->
        "$name:size=${file.contents.textualRepresentation.length}"
      }
      LOG.info("Stored ${copiedFiles.size} original non-propagatable files for task '${task.name}' (step ${task.id}): [$filesInfo]")
    } else if (forceUpdate) {
      // Author removed all non-propagatable files - store empty map to reflect this
      cache[task.id] = emptyMap()
      LOG.info("Stored empty non-propagatable files cache for task '${task.name}' (step ${task.id})")
    }
  }

  fun ensureCached(task: Task): Boolean {
    if (cache.containsKey(task.id)) {
      return true
    }
    // Cache is empty, try to load from API
    return loadFromApi(task) != null
  }

  /**
   * Gets non-propagatable file names for a task (for deletion during navigation).
   */
  fun getNames(task: Task): Set<String> {
    // Try cache first
    val cached = cache[task.id]
    if (cached != null) {
      return cached.keys
    }

    // Fallback to task model
    return task.taskFiles.filterValues { taskFile ->
      !taskFile.isLearnerCreated && !taskFile.shouldBePropagated()
    }.keys
  }

  /**
   * Gets non-propagatable files with metadata (TaskFile objects) for a task.
   * Used when creating files to preserve isEditable property.
   * Returns map of path -> TaskFile.
   */
  fun get(task: Task): Map<String, TaskFile> {
    // 1. Try in-memory cache
    val cached = cache[task.id]
    if (cached != null) {
      LOG.info("Got ${cached.size} non-propagatable files from cache for task '${task.name}'")
      return cached
    }

    // 2. Try loading from API. EDT must not wait for the server: this is also called when files are saved
    if (!ApplicationManager.getApplication().isDispatchThread) {
      LOG.info("No cached non-propagatable files for task '${task.name}', loading from API...")
      loadFromApi(task)?.let { return it }
    }

    // 3. Take the files saved with the previous snapshot of the stage
    val savedFiles = getFromStorage(task)
    if (savedFiles.isNotEmpty()) {
      LOG.info("Got ${savedFiles.size} non-propagatable files from storage for task '${task.name}'")
      return savedFiles
    }

    // 4. Fallback to task.taskFiles
    LOG.warn("All sources failed, falling back to task.taskFiles for task '${task.name}'")
    return task.taskFiles.filterValues { taskFile ->
      !taskFile.isLearnerCreated && !taskFile.shouldBePropagated()
    }
  }

  /**
   * The author's files that the last snapshot of [task] has.
   *
   * A snapshot marks every file with a test-like name as non-propagatable, see [resolveFileEntryMetadata].
   * Such a file can still be the learner's, or a file the learner is supposed to edit: the task itself tells.
   */
  private fun getFromStorage(task: Task): Map<String, TaskFile> {
    val storage = storage()
    val ref = task.getStorageRef()
    if (!storage.hasRef(ref)) return emptyMap()
    val snapshot = try {
      storage.getSnapshot(ref)
    }
    catch (e: IOException) {
      LOG.warn("Failed to get non-propagatable files of task '${task.name}' from storage", e)
      return emptyMap()
    }

    return snapshot
      .filter { (path, entry) ->
        val taskFile = task.taskFiles[path]
        !entry.isPropagatable && (taskFile == null || !taskFile.isLearnerCreated && !taskFile.shouldBePropagated())
      }
      .mapValues { (path, entry) ->
        TaskFile(path, entry.content).also {
          it.isVisible = entry.isVisible
          it.isEditable = entry.isEditable
        }
      }
  }

  /**
   * Loads non-propagatable files (test files + hidden files) from API for a task and caches them.
   * This is used as a fallback when the cache is empty (e.g., after IDE restart).
   *
   * IMPORTANT: This method must NOT block EDT. If called from EDT, it starts async loading
   * and returns null immediately. The caller should use task.taskFiles as fallback.
   *
   * @param task the task whose non-propagatable files should be loaded
   * @return map of non-propagatable files (filename -> TaskFile), or null if loading failed or is in progress
   */
  private fun loadFromApi(task: Task): Map<String, TaskFile>? {
    val stepId = task.id
    if (stepId <= 0) {
      LOG.warn("Cannot load non-propagatable files from API: task '${task.name}' has invalid step ID: $stepId")
      return null
    }

    // Don't block EDT - start async loading and return null
    // The caller will use task.taskFiles as fallback
    if (ApplicationManager.getApplication().isDispatchThread) {
      LOG.info("On EDT, starting async load for non-propagatable files of task '${task.name}' (step $stepId)")
      ApplicationManager.getApplication().executeOnPooledThread {
        loadFromApiSync(task)
      }
      return null
    }

    return loadFromApiSync(task)
  }

  /**
   * Synchronously loads non-propagatable files from API. Must NOT be called from EDT.
   */
  private fun loadFromApiSync(task: Task): Map<String, TaskFile>? {
    val stepId = task.id
    LOG.info("Loading non-propagatable files from API for task '${task.name}' (step $stepId)")

    return try {
      // ALT-10961: Use anonymous request to get original files from API.
      // Authenticated requests return files from user's last submission instead of original stage files.
      val stepSourceResult = HyperskillConnector.getInstance().getStepSourceAnonymous(stepId)
      if (stepSourceResult is Err) {
        LOG.warn("Failed to load step source from API for step $stepId: ${stepSourceResult.error}")
        return null
      }

      putToCache(task, (stepSourceResult as Ok).value)
    }
    catch (e: Exception) {
      LOG.warn("Exception while loading non-propagatable files from API for step $stepId", e)
      null
    }
  }

  /**
   * Caches the non-propagatable files that [stepSource] has for [task].
   * Files that a course update cached while the request was running are newer and stay.
   *
   * @return the cached files, or null if the step has no files at all
   */
  private fun putToCache(task: Task, stepSource: HyperskillStepSource): Map<String, TaskFile>? {
    val stepId = task.id
    val allFiles = (stepSource.block?.options as? PyCharmStepOptions)?.files
    if (allFiles.isNullOrEmpty()) {
      LOG.warn("Step $stepId has no files in options")
      stepsWithoutFiles += stepId
      return null
    }

    // Filter non-propagatable files: author-created AND (invisible OR non-editable)
    // This includes test files and hidden configuration files.
    // An empty map is cached too, so we don't keep trying to load.
    val nonPropagatableFiles = allFiles
      .filter { taskFile -> !taskFile.isLearnerCreated && (!taskFile.isVisible || !taskFile.isEditable) }
      .associateBy({ it.name }, { taskFile ->
        TaskFile(taskFile.name, taskFile.contents).also {
          it.isVisible = taskFile.isVisible
          it.isEditable = taskFile.isEditable
          it.isLearnerCreated = taskFile.isLearnerCreated
        }
      })

    cache.putIfAbsent(stepId, nonPropagatableFiles)?.let { return it }
    val filesInfo = nonPropagatableFiles.entries.joinToString { (name, file) ->
      "$name:size=${file.contents.textualRepresentation.length}"
    }
    LOG.info("Loaded and cached ${nonPropagatableFiles.size} non-propagatable files from API for task '${task.name}' (step $stepId): [$filesInfo]")
    return nonPropagatableFiles
  }

  private fun canLoad(task: Task): Boolean =
    task.id > 0 && !cache.containsKey(task.id) && task.id !in stepsWithoutFiles

  /**
   * Loads non-propagatable files of those [tasks] that don't have them cached, with one request.
   * A task that is being loaded already is not requested again.
   *
   * @return the loading. It ends normally when the files can't be loaded, too: then they are just not in the cache
   */
  fun loadInBackground(tasks: List<Task>): CompletableFuture<Void> = synchronized(runningLoads) {
    runningLoads.values.removeIf { it.isDone }
    val (runningTasks, newTasks) = tasks.filter(::canLoad).partition { it.id in runningLoads }
    val loads = runningTasks.mapTo(LinkedHashSet()) { runningLoads.getValue(it.id) }
    if (newTasks.isNotEmpty()) {
      val load = CompletableFuture.runAsync({ loadFromApiSync(newTasks) }, AppExecutorUtil.getAppExecutorService())
      newTasks.associateTo(runningLoads) { it.id to load }
      loads += load
    }
    CompletableFuture.allOf(*loads.toTypedArray())
  }

  /**
   * Synchronously loads non-propagatable files of [tasks] from API. Must NOT be called from EDT.
   */
  private fun loadFromApiSync(tasks: List<Task>) {
    val stepIds = tasks.map { it.id }
    LOG.info("Loading non-propagatable files from API for steps $stepIds")
    try {
      // Anonymous, for the same reason as the request for a single step
      val stepSources = HyperskillConnector.getInstance().getStepSourcesAnonymous(stepIds).onError { error ->
        LOG.warn("Failed to load step sources from API for steps $stepIds: $error")
        return
      }
      val tasksById = tasks.associateBy { it.id }
      for (stepSource in stepSources) {
        val task = tasksById[stepSource.id] ?: continue
        putToCache(task, stepSource)
      }
    }
    catch (e: Exception) {
      LOG.warn("Exception while loading non-propagatable files from API for steps $stepIds", e)
    }
  }

  /** Whether the files of all [tasks] are in the cache or in the storage, or there is nowhere to take them from */
  fun areAvailable(tasks: List<Task>): Boolean = tasks.none { canLoad(it) && !storage().hasRef(it.getStorageRef()) }

  /** Waits for the files of [tasks] under a progress dialog, if they are neither cached nor in the storage */
  @RequiresEdt
  fun waitFor(lesson: FrameworkLesson, tasks: List<Task>) {
    if (areAvailable(tasks)) return

    val loading = loadInBackground(lesson.taskList)
    try {
      computeUnderProgress(project, EduCoreBundle.message("hyperskill.loading.stages")) { indicator ->
        ApplicationUtil.runWithCheckCanceled(loading, indicator)
      }
    }
    catch (_: ProcessCanceledException) {
      LOG.info("Loading of non-propagatable files was cancelled, using local files")
    }
  }

  companion object {
    private val LOG = logger<FrameworkLessonManagerImpl>()
  }
}
