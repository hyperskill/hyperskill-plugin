package org.hyperskill.academy.learning.framework.impl

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.logger
import org.hyperskill.academy.learning.Err
import org.hyperskill.academy.learning.Ok
import org.hyperskill.academy.learning.courseFormat.FrameworkLesson
import org.hyperskill.academy.learning.courseFormat.TaskFile
import org.hyperskill.academy.learning.courseFormat.ext.isTestFile
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.framework.propagateFilesOnNavigation
import org.hyperskill.academy.learning.stepik.PyCharmStepOptions
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillConnector
import java.util.concurrent.ConcurrentHashMap

/**
 * The author's texts of the files that the learner edits. [TaskFile.contents] can't be used for that: it may have the
 * learner's changes. They tell what the learner has changed.
 */
internal class OriginalTemplates {
  // By step ID
  private val cache = ConcurrentHashMap<Int, Map<String, String>>()

  // Author files that a course update removed from a task (by step ID): path -> the author's last text.
  // `cache` no longer has them after the update. A copy of such a file that the learner
  // never changed is dropped from disk and snapshot states, see withoutDeletedFiles.
  private val removedFiles = ConcurrentHashMap<Int, Map<String, String>>()

  fun get(task: Task): Map<String, String>? = cache[task.id]

  fun clear() {
    cache.clear()
    removedFiles.clear()
  }

  /**
   * Stores original template files (visible non-test files) for the task, if it has none yet.
   *
   * IMPORTANT: Call this when task files are loaded from API (fresh data).
   * Do NOT call after user may have modified files, as TaskFile.contents may be stale.
   *
   * @return the templates that were stored, or null if there was nothing to store
   */
  fun store(task: Task): Map<String, String>? {
    // Don't overwrite cache if it already contains data
    if (cache.containsKey(task.id)) {
      LOG.info("Template cache already contains files for task '${task.name}' (step ${task.id}), not overwriting")
      return null
    }

    LOG.debug("storeOriginalTemplateFiles: task='${task.name}', taskFiles=${task.taskFiles.keys}")
    task.taskFiles.forEach { (name, taskFile) ->
      LOG.debug("storeOriginalTemplateFiles: file='$name', isVisible=${taskFile.isVisible}, isTestFile=${taskFile.isTestFile}")
    }

    val templateFiles = task.taskFiles.filterValues { taskFile ->
      taskFile.isVisible && !taskFile.isTestFile && !taskFile.isLearnerCreated
    }
    LOG.debug("storeOriginalTemplateFiles: filtered templateFiles=${templateFiles.keys}")

    if (templateFiles.isNotEmpty()) {
      // Store only the content (as String), not the TaskFile objects
      val cachedTemplates = templateFiles.mapValues { (_, taskFile) ->
        taskFile.contents.textualRepresentation
      }
      cache[task.id] = cachedTemplates
      val filesInfo = cachedTemplates.entries.joinToString { (name, content) ->
        "$name:size=${content.length}"
      }
      LOG.info("Stored ${cachedTemplates.size} original template files for task '${task.name}' (step ${task.id}): [$filesInfo]")
      return cachedTemplates
    }
    return null
  }

  /** Overwrites the cached templates */
  fun update(task: Task, taskFiles: Map<String, TaskFile> = task.taskFiles) {
    val templateFiles = taskFiles.filterValues { taskFile ->
      taskFile.isVisible && !taskFile.isTestFile && !taskFile.isLearnerCreated
    }

    val cachedTemplates = templateFiles.mapValues { (_, taskFile) ->
      taskFile.contents.textualRepresentation
    }
    cache[task.id] = cachedTemplates
    val filesInfo = cachedTemplates.entries.joinToString { (name, content) ->
      "$name:size=${content.length}"
    }
    LOG.info("Updated ${cachedTemplates.size} original template files for task '${task.name}' (step ${task.id}): [$filesInfo]")
  }

  /**
   * Ensures template files are cached for the task.
   * If not cached, attempts to load from API.
   */
  fun ensureCached(task: Task): Boolean {
    if (cache.containsKey(task.id)) {
      return true
    }
    return loadFromApi(task) != null
  }

  /**
   * Loads template files from API and caches them.
   * This is used as a fallback when the cache is empty.
   *
   * IMPORTANT: This method must NOT block EDT. If called from EDT, it starts async loading
   * and returns null immediately. The caller should use task.taskFiles as fallback.
   */
  private fun loadFromApi(task: Task): Map<String, String>? {
    val stepId = task.id
    if (stepId <= 0) {
      LOG.warn("Cannot load template files from API: task '${task.name}' has invalid step ID: $stepId")
      return null
    }

    // Don't block EDT - start async loading and return null
    if (ApplicationManager.getApplication().isDispatchThread) {
      LOG.info("On EDT, starting async load for template files of task '${task.name}' (step $stepId)")
      ApplicationManager.getApplication().executeOnPooledThread {
        loadFromApiSync(task)
      }
      return null
    }

    return loadFromApiSync(task)
  }

  /**
   * Synchronously loads template files from API. Must NOT be called from EDT.
   */
  private fun loadFromApiSync(task: Task): Map<String, String>? {
    val stepId = task.id
    LOG.info("Loading template files from API for task '${task.name}' (step $stepId)")

    return try {
      val stepSourceResult = HyperskillConnector.getInstance().getStepSourceAnonymous(stepId)
      if (stepSourceResult is Err) {
        LOG.warn("Failed to load step source from API for step $stepId: ${stepSourceResult.error}")
        return null
      }

      val stepSource = (stepSourceResult as Ok).value
      val options = stepSource.block?.options as? PyCharmStepOptions
      if (options == null) {
        LOG.warn("Step $stepId has no PyCharmStepOptions")
        return null
      }

      val allFiles = options.files
      if (allFiles.isNullOrEmpty()) {
        LOG.warn("Step $stepId has no files in options")
        return null
      }

      // Filter visible non-test files
      val templateFiles = allFiles.filter { taskFile ->
        taskFile.isVisible && !taskFile.isLearnerCreated && "test" !in taskFile.name.lowercase()
      }

      if (templateFiles.isEmpty()) {
        LOG.warn("Step $stepId has no template files")
        return null
      }

      val cachedTemplates = templateFiles.associate { taskFile ->
        taskFile.name to taskFile.contents.textualRepresentation
      }

      cache[stepId] = cachedTemplates
      val filesInfo = cachedTemplates.entries.joinToString { (name, content) ->
        "$name:size=${content.length}"
      }
      LOG.info("Loaded and cached ${cachedTemplates.size} template files from API for task '${task.name}' (step $stepId): [$filesInfo]")

      cachedTemplates
    }
    catch (e: Exception) {
      LOG.warn("Exception while loading template files from API for step $stepId", e)
      null
    }
  }

  /**
   * Remembers the author files of [task] that a course update removes, with the author's text before the update.
   * [oldAuthorFiles] are the task's author files before the update, [newPaths] the paths the task has after it.
   * A file the author brings back is forgotten.
   */
  fun rememberRemovedFiles(task: Task, oldAuthorFiles: FLTaskState, newPaths: Set<String>) {
    val removedNow = oldAuthorFiles.filterKeys { it !in newPaths }
    val stillRemoved = removedFiles[task.id].orEmpty().filterKeys { it !in newPaths }
    val removed = stillRemoved + removedNow
    if (removed.isEmpty()) {
      removedFiles.remove(task.id)
    }
    else {
      removedFiles[task.id] = removed
      LOG.info("Author files removed from '${task.name}' by course updates: ${removed.keys.joinToString()}")
    }
  }

  /**
   * The author's texts, by path, of the files that course updates removed from the stages before [task].
   * In a lesson that carries files to the next stages, [task]'s stage got a copy of such a file by navigation:
   * a copy that still has one of these texts was never changed by the learner.
   */
  fun removedTextsOfEarlierStages(task: Task): Map<String, Set<String>> {
    if (removedFiles.isEmpty()) return emptyMap()
    val lesson = task.lesson as? FrameworkLesson ?: return emptyMap()
    val earlierRemovedFiles = lesson.taskList.take(task.index - 1).mapNotNull { removedFiles[it.id] }
    // Checked last: for a Hyperskill course it needs the Hyperskill project, which a course without updates may lack
    if (earlierRemovedFiles.isEmpty() || !lesson.propagateFilesOnNavigation) return emptyMap()

    val texts = mutableMapOf<String, MutableSet<String>>()
    for (files in earlierRemovedFiles) {
      for ((path, text) in files) {
        texts.getOrPut(path) { mutableSetOf() } += text
      }
    }
    return texts
  }

  /**
   * Drops the author files that [task] no longer lists and that still have the author's text: the files a course
   * update removed (see [rememberRemovedFiles]), also from an earlier stage that carried them to this one,
   * and the files of the task's original template that were removed from it. A file the learner changed stays.
   *
   * Every other file that [task] does not list is the learner's and stays too: the Hyperskill extension
   * for VS Code, git or a command line tool may have created it, so the file listener never registered it.
   */
  fun withoutDeletedFiles(state: FLTaskState, task: Task): FLTaskState {
    val authorTexts = removedFiles[task.id].orEmpty() + cache[task.id].orEmpty()
    val earlierRemovedTexts = removedTextsOfEarlierStages(task)
    if (authorTexts.isEmpty() && earlierRemovedTexts.isEmpty()) return state

    val filtered = state.filter { (path, text) ->
      path in task.taskFiles || authorTexts[path] != text && text !in earlierRemovedTexts[path].orEmpty()
    }
    if (filtered.size != state.size) {
      LOG.info(
        "Dropped author files that '${task.name}' no longer lists: " +
        (state.keys - filtered.keys).joinToString()
      )
    }
    return filtered
  }

  companion object {
    private val LOG = logger<FrameworkLessonManagerImpl>()
  }
}
