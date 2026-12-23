package org.hyperskill.academy.learning.framework.impl

import com.intellij.openapi.Disposable
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.fileEditor.FileDocumentManagerListener
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.concurrency.annotations.RequiresEdt
import org.hyperskill.academy.learning.StudyTaskManager
import org.hyperskill.academy.learning.courseDir
import org.hyperskill.academy.learning.courseFormat.CheckStatus
import org.hyperskill.academy.learning.courseFormat.FrameworkLesson
import org.hyperskill.academy.learning.courseFormat.TaskFile
import org.hyperskill.academy.learning.courseFormat.ext.getDir
import org.hyperskill.academy.learning.courseFormat.ext.shouldBePropagated
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.framework.FrameworkLessonManager
import org.hyperskill.academy.learning.framework.storage.Change
import org.hyperskill.academy.learning.framework.storage.FileEntry
import org.hyperskill.academy.learning.yaml.YamlFormatSynchronizer
import org.jetbrains.annotations.TestOnly
import org.jetbrains.annotations.VisibleForTesting
import java.io.IOException
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.CompletableFuture

/**
 * Keeps list of [Change]s for each task. Change list is difference between initial task state and latest one.
 *
 * Allows navigating between tasks in framework lessons in learner mode (where only current task is visible for a learner)
 * without rewriting whole task content.
 * It can be essential in large projects like Android applications where a lot of files are the same between two consecutive tasks
 */
class FrameworkLessonManagerImpl(private val project: Project) : FrameworkLessonManager, Disposable {
  private var storage: FrameworkStorage = createStorage(project)

  private val nonPropagatableFiles = NonPropagatableFiles(project) { storage }
  private val templates = OriginalTemplates()
  private val snapshots = StageSnapshots(project, nonPropagatableFiles, templates)
  private val navigation = StageNavigation(
    project,
    { storage },
    nonPropagatableFiles,
    templates,
    snapshots,
    StagePropagation(project, { storage }, snapshots, templates)
  )

  // Flag to skip auto-save during navigation (prevents auto-save from creating commits
  // with "Auto-save" message when navigation code should be creating commits)
  private var isNavigating = false

  // Flag to track if currentTaskIndex has been synced with storage HEAD.
  // Auto-save is skipped until sync is done to prevent saving wrong stage content.
  private var isStorageSynced = false

  init {
    // Subscribe to file save events to persist changes to storage
    val connection = project.messageBus.connect(this)
    connection.subscribe(FileDocumentManagerListener.TOPIC, object : FileDocumentManagerListener {
      override fun beforeAllDocumentsSaving() {
        // Called when user saves all documents (Ctrl+S) or before IDE closes
        saveCurrentTaskSnapshot()
      }
    })
  }

  override fun prepareNextTask(lesson: FrameworkLesson, taskDir: VirtualFile, showDialogIfConflict: Boolean) {
    applyTargetTaskChanges(lesson, 1, taskDir, showDialogIfConflict)
  }

  override fun preparePrevTask(lesson: FrameworkLesson, taskDir: VirtualFile, showDialogIfConflict: Boolean) {
    applyTargetTaskChanges(lesson, -1, taskDir, showDialogIfConflict)
  }

  /**
   * Check if a task has data in storage.
   */
  private fun hasStorageData(task: Task): Boolean {
    return storage.hasRef(task.getStorageRef())
  }

  override fun saveExternalChanges(task: Task, externalState: Map<String, String>, submissionId: Long?) {
    require(task.lesson is FrameworkLesson) {
      "Only solutions of framework tasks can be saved"
    }

    val ref = task.getStorageRef()
    val parentRef = getParentRef(task)
    LOG.debug("saveExternalChanges: task='${task.name}', ref=$ref, submissionId=$submissionId, externalState.keys=${externalState.keys}")

    // Filter external state to only include propagatable files (exclude test files from submission)
    val externalPropagatableFiles = externalState.split(task).first
    LOG.debug("saveExternalChanges: externalPropagatableFiles.keys=${externalPropagatableFiles.keys}")

    // Build full snapshot: user files from submission + non-propagatable files from cache.
    // Submission test files are intentionally ignored; API-provided tests stay authoritative.
    val (templatePropagatableFiles, _) = task.allFiles.split(task)
    val fullSnapshot = snapshots.build(task, templatePropagatableFiles + externalPropagatableFiles)

    // Save the full snapshot
    val submissionInfo = if (submissionId != null) " (submission #$submissionId)" else ""
    val message = "Load submission from server for '${task.name}'$submissionInfo"
    try {
      storage.saveSnapshot(ref, fullSnapshot, parentRef, message)
      LOG.info("Saved full snapshot for external changes: ${fullSnapshot.size} files")
    }
    catch (e: IOException) {
      LOG.error("Failed to save solution for task `${task.name}`", e)
    }

    // Migration: If legacy storage has changes for this task's old refId, apply them on top.
    // This preserves user's local changes that weren't submitted to the server.
    val legacyRefId = task.record
    if (legacyRefId != -1 && storage.hasLegacyChanges(legacyRefId)) {
      LOG.info("Migrating legacy changes for task '${task.name}' (legacyRefId=$legacyRefId)")
      try {
        // Convert to content-only map for legacy migration (metadata will use defaults)
        storage.applyLegacyChangesAndSave(ref, legacyRefId, fullSnapshot.toContentMap(), parentRef)
      }
      catch (e: IOException) {
        LOG.error("Failed to apply legacy changes for task `${task.name}`", e)
      }
    }

    // Clear legacy record since we now use computed refs
    if (task.record != -1) {
      task.record = -1
      YamlFormatSynchronizer.saveItem(task)
    }
    LOG.debug("saveExternalChanges: task='${task.name}', saved to ref=$ref, parentRef=$parentRef")
  }

  override fun updateUserChanges(task: Task, newInitialState: Map<String, String>, newTaskFiles: Map<String, TaskFile>) {
    require(task.lesson is FrameworkLesson) {
      "Only framework task snapshots can be updated"
    }

    val ref = task.getStorageRef()
    val oldInitialState = task.allFilesIncludingTests
    val currentSnapshot = try {
      if (storage.hasRef(ref)) storage.getSnapshot(ref) else oldInitialState.toFileEntries(task)
    }
    catch (e: IOException) {
      LOG.warn("Failed to load snapshot for task '${task.name}' before update, using task files", e)
      oldInitialState.toFileEntries(task)
    }

    val updatedSnapshot = linkedMapOf<String, FileEntry>()
    val paths = LinkedHashSet<String>().apply {
      addAll(currentSnapshot.keys)
      addAll(newInitialState.keys)
    }

    val metadataTaskFiles = newTaskFiles.ifEmpty { task.taskFiles }
    val earlierRemovedTexts = templates.removedTextsOfEarlierStages(task)

    for (path in paths) {
      val currentEntry = currentSnapshot[path]
      val oldText = oldInitialState[path]
      val newText = newInitialState[path]

      if (newText == null) {
        // The update removes the file: the stage keeps its copy only if the learner changed it. A copy with the
        // stage's own author text is untouched, and so is a copy carried from an earlier stage that lost the file too
        if (currentEntry != null &&
            (oldText == null || currentEntry.content != oldText && currentEntry.content !in earlierRemovedTexts[path].orEmpty())) {
          updatedSnapshot[path] = currentEntry.withLearnerModification()
        }
        continue
      }

      updatedSnapshot[path] = when {
        currentEntry == null -> resolveFileEntryMetadata(path, newText, task, taskFiles = metadataTaskFiles)
        oldText == null -> currentEntry.withLearnerModification()
        currentEntry.content == oldText -> resolveFileEntryMetadata(path, newText, task, taskFiles = metadataTaskFiles)
        else -> currentEntry.withLearnerModification()
      }
    }

    templates.rememberRemovedFiles(task, oldInitialState, if (newTaskFiles.isNotEmpty()) newTaskFiles.keys else newInitialState.keys)

    try {
      storage.saveSnapshot(ref, updatedSnapshot, getParentRef(task), "Update initial files for '${task.name}'")
      templates.update(task, metadataTaskFiles)
    }
    catch (e: IOException) {
      LOG.error("Failed to update snapshot for task '${task.name}'", e)
    }
  }

  override fun addNewFilesToSnapshot(task: Task, newFiles: Map<String, String>) {
    if (newFiles.isEmpty()) return

    require(task.lesson is FrameworkLesson) {
      "Only framework task snapshots can be updated"
    }

    val ref = task.getStorageRef()

    // Only update if snapshot exists (user visited this task before)
    if (!storage.hasRef(ref)) {
      LOG.info("addNewFilesToSnapshot: No snapshot exists for task '${task.name}' (ref=$ref), skipping")
      return
    }

    try {
      // Get current snapshot (Map<String, FileEntry>)
      val currentSnapshot = storage.getSnapshot(ref)

      // Add only files that don't exist in the snapshot
      val filesToAdd = newFiles.filterKeys { it !in currentSnapshot }
      if (filesToAdd.isEmpty()) {
        LOG.info("addNewFilesToSnapshot: All new files already exist in snapshot for task '${task.name}'")
        return
      }

      // Convert new files to FileEntry with metadata from task
      val filesToAddWithMetadata = filesToAdd.toFileEntries(task)

      // Merge: existing snapshot + new files
      val mergedSnapshot = currentSnapshot + filesToAddWithMetadata

      // Save updated snapshot
      val message = "Add ${filesToAdd.size} new template files from server"
      storage.saveSnapshot(ref, mergedSnapshot, null, message)
      LOG.info("addNewFilesToSnapshot: Added ${filesToAdd.size} new files to snapshot for task '${task.name}': ${filesToAdd.keys}")
    }
    catch (e: IOException) {
      LOG.error("Failed to add new files to snapshot for task '${task.name}'", e)
    }
  }

  override fun getChangesTimestamp(task: Task): Long {
    require(task.lesson is FrameworkLesson) {
      "Changes timestamp makes sense only for framework tasks"
    }

    val ref = task.getStorageRef()
    return try {
      storage.getSnapshotTimestamp(ref)
    }
    catch (e: IOException) {
      LOG.warn("Failed to get snapshot timestamp for task `${task.name}` (ref=$ref)", e)
      0L
    }
  }

  override fun getTaskState(lesson: FrameworkLesson, task: Task): Map<String, String> {
    require(task.lesson == lesson) {
      "The task is not a part of this lesson"
    }

    val ref = task.getStorageRef()
    if (storage.hasRef(ref)) {
      try {
        val snapshotState = storage.getSnapshot(ref).toContentMap()
        if (lesson.currentTaskIndex + 1 == task.index) {
          val taskDir = task.getDir(project.courseDir) ?: return snapshotState
          val diskState = snapshots.readFromDisk(taskDir, task)
          // Compare only propagatable (user-editable) files: test/hidden files on disk are
          // stage-specific and absent from the template (task.allFiles), so including them would
          // make this "disk still holds the pristine template" check effectively never match.
          val diskPropagatableFiles = diskState.split(task).first
          val templatePropagatableFiles = task.allFiles.split(task).first
          val snapshotPropagatableFiles = snapshotState.split(task).first
          val diskIsPristineTemplate = diskPropagatableFiles == templatePropagatableFiles
          return if (diskIsPristineTemplate && snapshotPropagatableFiles != diskPropagatableFiles) snapshotState else diskState
        }
        return snapshotState
      } catch (e: IOException) {
        LOG.warn("Failed to get snapshot for task '${task.name}' (ref=$ref), falling back to templates", e)
      }
    }

    // Current task may contain unsaved editor changes; read disk/documents before storage.
    if (lesson.currentTaskIndex + 1 == task.index) {
      val taskDir = task.getDir(project.courseDir) ?: return emptyMap()
      return snapshots.readFromDisk(taskDir, task)
    }

    return task.allFiles
  }

  /**
   * Convert the current state on local FS related to current task in framework lesson
   * to a new one, to get state of next/previous (target) task.
   */
  private fun applyTargetTaskChanges(
    lesson: FrameworkLesson,
    taskIndexDelta: Int,
    taskDir: VirtualFile,
    showDialogIfConflict: Boolean
  ) {
    val currentTaskIndex = lesson.currentTaskIndex
    val targetTaskIndex = currentTaskIndex + taskIndexDelta

    val currentTask = lesson.taskList[currentTaskIndex]
    val targetTask = lesson.taskList[targetTaskIndex]

    LOG.info("=== Stage switch: '${currentTask.name}' (idx=$currentTaskIndex) -> '${targetTask.name}' (idx=$targetTaskIndex), delta=$taskIndexDelta ===")

    // Set navigation flag to prevent auto-save from creating commits during navigation
    // Use try-finally to guarantee the flag is reset even if an exception occurs
    isNavigating = true
    try {
      navigation.applyTargetTaskChanges(
        lesson, currentTask, targetTask, targetTaskIndex, taskIndexDelta, taskDir, showDialogIfConflict
      )
    }
    finally {
      isNavigating = false
      // After navigation, currentTaskIndex is correct - enable auto-save
      isStorageSynced = true
    }

    LOG.info("=== Stage switch complete ===")
  }

  override fun preloadOriginalTestFiles(lesson: FrameworkLesson): CompletableFuture<Void> =
    nonPropagatableFiles.loadInBackground(lesson.taskList)

  @RequiresEdt
  override fun waitForOriginalTestFiles(lesson: FrameworkLesson, tasks: List<Task>) = nonPropagatableFiles.waitFor(lesson, tasks)

  override fun storeOriginalTestFiles(task: Task) = nonPropagatableFiles.store(task)

  override fun updateOriginalTestFiles(task: Task) = nonPropagatableFiles.update(task)

  override fun updateSnapshotTestFiles(task: Task) {
    require(task.lesson is FrameworkLesson) {
      "Only framework task snapshots can be updated"
    }

    val ref = task.getStorageRef()

    // Only update if snapshot exists (user visited this task before)
    if (!storage.hasRef(ref)) {
      LOG.info("updateSnapshotTestFiles: No snapshot exists for task '${task.name}' (ref=$ref), skipping")
      return
    }

    // Get cached non-propagatable files (should be updated via updateOriginalTestFiles before calling this)
    // Note: null means cache wasn't updated (can't proceed), empty map means author removed all non-propagatable files
    val cachedNonPropagatableFiles = nonPropagatableFiles.getCached(task)
    if (cachedNonPropagatableFiles == null) {
      LOG.warn("updateSnapshotTestFiles: No cached non-propagatable files for task '${task.name}', cannot update snapshot")
      return
    }

    try {
      // Get current snapshot (Map<String, FileEntry>)
      val currentSnapshot = storage.getSnapshot(ref)

      // Get propagatable file names from task model to identify user files
      val propagatableFileNames = task.taskFiles.filterValues { it.shouldBePropagated() }.keys

      // Keep user files from existing snapshot. A learner-modified file can disappear from
      // task.taskFiles after a course update, but must stay in the snapshot for navigation.
      val userFiles = currentSnapshot.filter { (path, entry) ->
        path in propagatableFileNames || entry.isPropagatable && entry.hasLearnerModification
      }

      // Combine user files with new non-propagatable files from cache
      // If cache is empty, this effectively removes all non-propagatable files from snapshot
      val updatedSnapshot = HashMap(userFiles)
      for ((path, taskFile) in cachedNonPropagatableFiles) {
        updatedSnapshot[path] = FileEntry.create(
          content = taskFile.contents.textualRepresentation,
          visible = taskFile.isVisible,
          editable = taskFile.isEditable,
          propagatable = taskFile.shouldBePropagated()
        )
      }

      // Save updated snapshot
      val message = if (cachedNonPropagatableFiles.isEmpty()) {
        "Remove all non-propagatable files from server for '${task.name}'"
      } else {
        "Update non-propagatable files from server for '${task.name}'"
      }
      val created = storage.saveSnapshot(ref, updatedSnapshot, getParentRef(task), message)
      if (created) {
        LOG.info("updateSnapshotTestFiles: Updated snapshot for task '${task.name}' with ${cachedNonPropagatableFiles.size} non-propagatable files")
      } else {
        LOG.info("updateSnapshotTestFiles: Snapshot unchanged for task '${task.name}' (files identical)")
      }
    }
    catch (e: IOException) {
      LOG.error("Failed to update snapshot non-propagatable files for task '${task.name}'", e)
    }
  }

  override fun getOriginalTestFiles(task: Task): Collection<TaskFile>? {
    return nonPropagatableFiles.getCached(task)?.values
  }

  override fun ensureTestFilesCached(task: Task): Boolean = nonPropagatableFiles.ensureCached(task)

  override fun storeOriginalTemplateFiles(task: Task) {
    val storedTemplates = templates.store(task) ?: return
    // ALT-10961: If task has no data in storage yet, save these templates as the initial snapshot.
    // This ensures we have a base state even after IDE restart/offline.
    if (!hasStorageData(task)) {
      LOG.info("Task '${task.name}' has no storage data, saving templates as initial snapshot")
      saveExternalChanges(task, storedTemplates)
    }
  }

  override fun updateOriginalTemplateFiles(task: Task) {
    // Force update the cache, used when task files are updated from remote server
    // (e.g., during course update). Unlike storeOriginalTemplateFiles, this WILL overwrite.
    LOG.info("Force updating template files cache for task '${task.name}' (step ${task.id})")
    templates.update(task)
  }

  override fun ensureTemplateFilesCached(task: Task): Boolean = templates.ensureCached(task)

  override fun dispose() {
    Disposer.dispose(storage)
    nonPropagatableFiles.clear()
    templates.clear()
  }

  /**
   * Saves a snapshot of the current task's state from disk.
   * Called when files are saved (Ctrl+S, auto-save, before IDE closes).
   * This ensures user changes are persisted even without navigation.
   */
  private fun saveCurrentTaskSnapshot() {
    // Skip auto-save during navigation - navigation code handles saving with proper messages
    if (isNavigating) return

    // Skip auto-save until currentTaskIndex is synced with storage HEAD.
    // This prevents saving wrong stage content when project opens and currentTaskIndex is still 0.
    if (!isStorageSynced) {
      LOG.info("saveCurrentTaskSnapshot: skipped - storage not synced yet")
      return
    }

    val course = StudyTaskManager.getInstance(project).course ?: return
    val lesson = course.lessons.filterIsInstance<FrameworkLesson>().firstOrNull() ?: return
    val currentTask = lesson.currentTask() ?: return
    val taskDir = currentTask.getDir(project.courseDir) ?: return

    // Read current disk state (all files including user-created).
    // Note: do NOT early-return when propagatableFiles is empty — the user may have legitimately
    // deleted every editable file, and the snapshot must be updated to reflect that. The equality
    // check below will short-circuit cases where there is genuinely nothing to save.
    val currentDiskState = snapshots.readFromDisk(taskDir, currentTask)
    val (propagatableFiles, _) = currentDiskState.split(currentTask)
    // A check saves all documents first, so this also makes such files part of the submission
    snapshots.registerUntrackedLearnerFiles(currentTask, propagatableFiles)

    // Check if there are actual changes compared to saved snapshot (compare only user files)
    val ref = currentTask.getStorageRef()
    val existingSnapshot = try {
      if (storage.hasRef(ref)) storage.getSnapshot(ref).toContentMap() else emptyMap()
    } catch (e: IOException) {
      emptyMap()
    }

    // Extract only user files from existing snapshot for comparison
    val existingUserFiles = existingSnapshot.filterKeys { path ->
      currentTask.getTaskFile(path)?.shouldBePropagated() ?: true
    }
    if (propagatableFiles == existingUserFiles) {
      // No changes to save
      return
    }

    // Build full snapshot: user files from disk + non-propagatable files from cache
    val fullSnapshot = snapshots.build(currentTask, propagatableFiles)

    // Save full snapshot
    try {
      val created = storage.saveSnapshot(ref, fullSnapshot, getParentRef(currentTask), "Auto-save changes for '${currentTask.name}'")
      if (created) {
        LOG.info("Auto-saved full snapshot for task '${currentTask.name}' (ref=$ref): ${fullSnapshot.size} files")
      }
    } catch (e: IOException) {
      LOG.warn("Failed to auto-save snapshot for task '${currentTask.name}'", e)
    }
  }

  @TestOnly
  override fun restoreState() {
    if (storage.isDisposed) {
      storage = createStorage(project)
    }
  }

  @TestOnly
  override fun cleanUpState() {
    storage.closeAndClean()
    forgetLoadedFiles()
  }

  /**
   * Forgets what was loaded since the IDE started and keeps the storage, as a restart of the IDE does.
   */
  @TestOnly
  fun forgetLoadedFiles() {
    nonPropagatableFiles.clear()
    templates.clear()
  }

  override fun findTaskAtStorageHead(lesson: FrameworkLesson): Task? {
    val head = storage.head ?: return null
    return lesson.taskList.firstOrNull { it.getStorageRef() == head }
  }

  override fun syncCurrentTaskIndexFromStorage(lesson: FrameworkLesson): Boolean {
    val head = storage.head

    if (head != null) {
      // HEAD exists - find the task whose storageRef matches HEAD
      val taskIndex = lesson.taskList.indexOfFirst { it.getStorageRef() == head }
      if (taskIndex == -1) {
        LOG.debug("syncCurrentTaskIndexFromStorage: HEAD=$head but no task found with matching storageRef")
        // Still mark as synced to allow auto-save to work
        isStorageSynced = true
        return false
      }

      if (lesson.currentTaskIndex != taskIndex) {
        LOG.info("syncCurrentTaskIndexFromStorage: syncing currentTaskIndex from ${lesson.currentTaskIndex} to $taskIndex (HEAD=$head)")
        lesson.currentTaskIndex = taskIndex
      }

      isStorageSynced = true
      return true
    }

    // No HEAD means fresh storage - calculate current task from task statuses
    // (first unsolved task, or last task if all are solved)
    val firstUnsolvedIndex = lesson.taskList.indexOfFirst { it.status != CheckStatus.Solved }
    val calculatedIndex = if (firstUnsolvedIndex != -1) {
      firstUnsolvedIndex
    } else if (lesson.taskList.isNotEmpty()) {
      lesson.taskList.size - 1  // All solved, use last task
    } else {
      0  // Empty lesson, use 0
    }

    LOG.info("syncCurrentTaskIndexFromStorage: no HEAD, calculated currentTaskIndex=$calculatedIndex from task statuses")

    if (lesson.currentTaskIndex != calculatedIndex) {
      LOG.info("syncCurrentTaskIndexFromStorage: updating currentTaskIndex from ${lesson.currentTaskIndex} to $calculatedIndex")
      lesson.currentTaskIndex = calculatedIndex
    }

    // Set HEAD to the calculated task's ref so future syncs use storage
    val calculatedTask = lesson.taskList.getOrNull(calculatedIndex)
    if (calculatedTask != null) {
      val ref = calculatedTask.getStorageRef()
      storage.head = ref
      LOG.info("syncCurrentTaskIndexFromStorage: initialized HEAD to $ref")
    }

    isStorageSynced = true
    return false
  }

  companion object {
    private val LOG: Logger = Logger.getInstance(FrameworkLessonManagerImpl::class.java)

    const val VERSION: Int = 3

    @VisibleForTesting
    fun constructStoragePath(project: Project): Path =
      Paths.get(FileUtil.join(project.basePath!!, Project.DIRECTORY_STORE_FOLDER, "frameworkLessonHistory", "storage"))

    private fun createStorage(project: Project): FrameworkStorage {
      val storageFilePath = constructStoragePath(project)
      val storageExists = storageFilePath.toFile().exists()
      LOG.debug("CREATE_STORAGE: path=$storageFilePath, exists=$storageExists")

      try {
        val storage = FrameworkStorage(storageFilePath)
        storage.migrate(VERSION)
        LOG.debug("CREATE_STORAGE: success, version=${storage.version}")
        return storage
      }
      catch (e: Exception) {
        LOG.error("Failed to initialize storage at $storageFilePath, recreating", e)
        try {
          FrameworkStorage.deleteFiles(storageFilePath)
        }
        catch (deleteError: Exception) {
          LOG.error("Failed to delete old storage files", deleteError)
        }
        resetAllTaskRecords(project)
        return FrameworkStorage(storageFilePath, VERSION)
      }
    }

    private fun resetAllTaskRecords(project: Project) {
      val course = StudyTaskManager.getInstance(project).course ?: return
      for (lesson in course.lessons) {
        if (lesson !is FrameworkLesson) continue
        for (task in lesson.taskList) {
          if (task.record != -1) {
            LOG.info("Resetting task record for '${task.name}' from ${task.record} to -1")
            task.record = -1
          }
        }
        YamlFormatSynchronizer.saveItem(lesson)
      }
    }
  }
}
