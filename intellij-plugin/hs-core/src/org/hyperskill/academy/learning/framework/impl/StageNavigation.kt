package org.hyperskill.academy.learning.framework.impl

import com.intellij.openapi.application.invokeAndWaitIfNeeded
import com.intellij.openapi.application.runWriteAction
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import org.hyperskill.academy.learning.courseFormat.FrameworkLesson
import org.hyperskill.academy.learning.courseFormat.ext.shouldBePropagated
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.courseGeneration.GeneratorUtils
import org.hyperskill.academy.learning.framework.FrameworkStorageListener
import org.hyperskill.academy.learning.framework.propagateFilesOnNavigation
import org.hyperskill.academy.learning.framework.storage.Change
import org.hyperskill.academy.learning.yaml.YamlFormatSynchronizer
import java.io.IOException

/**
 * Turns the files of one stage into the files of another one. All the stages of a project share one directory, so moving
 * to another stage changes what is on disk and keeps the learner's files of every stage in the storage.
 */
internal class StageNavigation(
  private val project: Project,
  private val storage: () -> FrameworkStorage,
  private val nonPropagatableFiles: NonPropagatableFiles,
  private val templates: OriginalTemplates,
  private val snapshots: StageSnapshots,
  private val propagation: StagePropagation
) {
  fun applyTargetTaskChanges(
    lesson: FrameworkLesson,
    currentTask: Task,
    targetTask: Task,
    targetTaskIndex: Int,
    taskIndexDelta: Int,
    taskDir: VirtualFile,
    showDialogIfConflict: Boolean
  ) {
    val storage = storage()
    val navigationStartTime = System.currentTimeMillis()
    var lastStepTime = navigationStartTime

    fun logTiming(step: String) {
      val now = System.currentTimeMillis()
      val stepDuration = now - lastStepTime
      val totalDuration = now - navigationStartTime
      LOG.info("Navigation timing: $step took ${stepDuration}ms (total: ${totalDuration}ms)")
      lastStepTime = now
    }

    // Reset propagation flag on backward navigation
    if (taskIndexDelta < 0) {
      propagation.resetChoice()
    }

    lesson.currentTaskIndex = targetTaskIndex
    YamlFormatSynchronizer.saveItem(lesson)
    logTiming("saveLesson")

    val currentRef = currentTask.getStorageRef()
    val targetRef = targetTask.getStorageRef()
    val currentHasStorage = storage.hasRef(currentRef)
    val targetHasStorage = storage.hasRef(targetRef)

    LOG.info("Navigation refs: current=$currentRef (hasStorage=$currentHasStorage), target=$targetRef (hasStorage=$targetHasStorage)")

    // 1. Get current disk state (what's currently on disk)
    // Read ALL files from disk, including user-created files
    val currentDiskState = snapshots.readFromDisk(taskDir, currentTask)
    val (currentPropagatableFiles, _) = currentDiskState.split(currentTask)
    val currentSnapshotState = if (currentHasStorage) {
      try {
        storage.getSnapshot(currentRef).toContentMap()
      }
      catch (e: IOException) {
        LOG.warn("Failed to get snapshot for current task '${currentTask.name}' (ref=$currentRef), using disk state", e)
        null
      }
    }
    else {
      null
    }
    val currentSnapshotPropagatableFiles = currentSnapshotState?.split(currentTask)?.first
    val (currentTemplatePropagatableFiles, _) = currentTask.allFiles.split(currentTask)
    val useStoredCurrentState = currentSnapshotPropagatableFiles != null &&
      currentPropagatableFiles == currentTemplatePropagatableFiles &&
      currentSnapshotPropagatableFiles != currentPropagatableFiles
    val effectiveCurrentPropagatableFiles = if (useStoredCurrentState) {
      LOG.info("Navigation: using saved snapshot for current task '${currentTask.name}' instead of unchanged template on disk")
      currentSnapshotPropagatableFiles
    }
    else {
      currentPropagatableFiles
    }
    snapshots.registerUntrackedLearnerFiles(currentTask, currentPropagatableFiles)
    logTiming("readCurrentDiskState")

    // 2. Save current state to storage before leaving the stage.
    if (!useStoredCurrentState) {
      // Build full snapshot: user files from disk + non-propagatable files from cache
      val fullSnapshot = snapshots.build(currentTask, effectiveCurrentPropagatableFiles)
      logTiming("buildFullSnapshotState(current)")
      val navMessage = "Save changes before navigating from '${currentTask.name}' to '${targetTask.name}'"
      try {
        storage.saveSnapshot(currentRef, fullSnapshot, getParentRef(currentTask), navMessage)
        LOG.info("Saved full snapshot for current task '${currentTask.name}' (ref=$currentRef): ${fullSnapshot.size} files")
      }
      catch (e: IOException) {
        LOG.error("Failed to save snapshot for task `${currentTask.name}`", e)
      }
      logTiming("saveSnapshot(current)")
    }
    else {
      val reason = "saved snapshot is newer than unchanged template on disk"
      LOG.info("Navigation: not saving current task '${currentTask.name}': $reason")
    }

    // 3. Get current state for diff calculation
    // For forward navigation: use disk state (we just saved it)
    // For backward navigation: use disk state (what's currently there)
    val currentState: FLTaskState = effectiveCurrentPropagatableFiles
    LOG.debug("Navigation: currentState=${currentState.mapValues { "${it.key}:${it.value.length}chars" }}")

    // 4. Get target state directly from storage snapshot (no template-based diff calculation needed)
    // This is simpler and more reliable than calculating diffs from templates.
    val targetState: FLTaskState = if (targetHasStorage) {
      try {
        templates.withoutDeletedFiles(storage.getSnapshot(targetRef).toContentMap(), targetTask)
      } catch (e: IOException) {
        LOG.error("Failed to get snapshot for target task '${targetTask.name}' (ref=$targetRef), falling back to templates", e)
        targetTask.allFiles
      }
    } else {
      // No storage data for target - use template files
      targetTask.allFiles
    }
    logTiming("getTargetState")
    LOG.debug("Navigation: targetState=${targetState.mapValues { "${it.key}:${it.value.length}chars" }}, fromStorage=$targetHasStorage")

    // 5. Calculate difference between latest states of current and target tasks
    // Note, there are special rules for hyperskill courses for now
    // All user changes from the current task should be propagated to next task as is
    //
    // Check if merge is needed using git-like ancestor check:
    // - If current commit is ancestor of target commit → no merge needed (changes already propagated)
    // - If current commit is NOT ancestor of target commit → check if propagatable files changed
    // - If only test/hidden files changed (not user code) → auto-Keep merge (record ancestry, keep target's code)
    val currentCommitIsAncestorOfTarget = targetHasStorage && storage.isAncestor(currentRef, targetRef)
    val needsMerge = !currentCommitIsAncestorOfTarget && targetHasStorage && taskIndexDelta == 1 && lesson.propagateFilesOnNavigation
    LOG.info("Merge check: currentRef=$currentRef, targetRef=$targetRef, isAncestor=$currentCommitIsAncestorOfTarget, needsMerge=$needsMerge")

    // Track if merge commit was created (to skip redundant snapshot save in step 10)
    var mergeCommitCreated = false

    val changes = when {
      needsMerge -> {
        mergeCommitCreated = true // Merge commit will be created in calculatePropagationChanges
        val fullCurrentState = snapshots.build(currentTask, effectiveCurrentPropagatableFiles).toContentMap()
        propagation.calculatePropagationChanges(targetTask, currentTask, fullCurrentState, targetState, showDialogIfConflict, targetHasStorage, currentRef, targetRef)
      }
      // First visit to new stage (forward navigation with propagation enabled):
      // Keep all current files and add only NEW files from target templates
      !targetHasStorage && taskIndexDelta > 0 && lesson.propagateFilesOnNavigation -> {
        LOG.info("First visit to '${targetTask.name}': propagating current state")
        propagation.calculateFirstVisitChanges(currentState, targetState, currentTask, targetTask)
      }
      else -> {
        propagation.resetChoice() // No propagation happening, reset for next navigation
        calculateChanges(currentState, targetState)
      }
    }
    logTiming("calculateChanges")

    // 6. Apply difference between latest states of current and target tasks on local FS
    val taskFilesChanged = changes.changes.any { it is Change.PropagateLearnerCreatedTaskFile || it is Change.RemoveTaskFile }
    changes.apply(project, taskDir, targetTask)
    if (taskFilesChanged) {
      YamlFormatSynchronizer.saveItem(targetTask)
    }
    logTiming("applyChanges")

    // 7. Recreate non-propagatable files (test files, hidden files) from target task definition
    // These files are stage-specific, so we need to recreate them explicitly during navigation
    recreateNonPropagatableFiles(taskDir, currentTask, targetTask)
    logTiming("recreateNonPropagatableFiles")

    // 8. ALT-10961: Force save all documents and refresh VFS to ensure changes are visible in editor
    // Document changes may be in memory but not persisted or reflected in the editor
    invokeAndWaitIfNeeded {
      FileDocumentManager.getInstance().saveAllDocuments()
      VfsUtil.markDirtyAndRefresh(false, true, true, taskDir)
      LOG.info("Navigation: Saved documents and refreshed VFS for taskDir=${taskDir.path}")
    }
    logTiming("saveDocumentsAndRefreshVFS")

    // 9. Save snapshot for target stage after forward navigation.
    // Skip if merge commit was already created (to avoid redundant commits).
    // Only save for:
    // - Target without storage (first visit to this stage)
    // - Navigation without merge (ancestor check passed, no Keep/Replace dialog)
    if (taskIndexDelta > 0 && !mergeCommitCreated) {
      // Read ALL files from disk, including user-created files
      val finalDiskState = snapshots.readFromDisk(taskDir, targetTask)
      val (finalPropagatableFiles, _) = finalDiskState.split(targetTask)
      val fullSnapshot = snapshots.build(targetTask, finalPropagatableFiles)
      logTiming("buildFullSnapshotState(target)")
      val message = "Navigate to '${targetTask.name}'"
      try {
        storage.saveSnapshot(targetRef, fullSnapshot, getParentRef(targetTask), message)
        LOG.info("Saved full snapshot for target task '${targetTask.name}' (ref=$targetRef): ${fullSnapshot.size} files")
      }
      catch (e: IOException) {
        LOG.error("Failed to save snapshot for target task '${targetTask.name}'", e)
      }
      logTiming("saveSnapshot(target)")
    }

    // Update HEAD to point to the current (target) task
    storage.head = targetRef
    LOG.info("HEAD updated to ref $targetRef (task '${targetTask.name}')")
    project.messageBus.syncPublisher(FrameworkStorageListener.TOPIC).headUpdated(targetRef)

    val totalTime = System.currentTimeMillis() - navigationStartTime
    LOG.info("Navigation timing: TOTAL ${totalTime}ms for '${currentTask.name}' -> '${targetTask.name}'")
  }

  /**
   * Recreates non-propagatable files (test files, hidden files) from cache, API, or storage snapshot.
   * Non-propagatable files are provided by the course author and should not be modified by students.
   *
   * Priority for getting files:
   * 1. In-memory cache - most reliable for current session
   * 2. API request - fresh data from server, never on EDT
   * 3. Storage snapshot - the files the stage had the last time
   * 4. task.taskFiles - last resort fallback
   *
   * @param currentTask The task we're navigating FROM (used to identify old files to delete)
   * @param targetTask The task we're navigating TO (used to identify new files to create)
   */
  private fun recreateNonPropagatableFiles(taskDir: VirtualFile, currentTask: Task, targetTask: Task) {
    // Get non-propagatable files for current task (to know what to delete)
    val currentNonPropagatableFileNames = nonPropagatableFiles.getNames(currentTask)

    // Get non-propagatable files for target task from cache or API
    val targetNonPropagatableFiles = nonPropagatableFiles.get(targetTask)
    val targetNonPropagatableFileNames = targetNonPropagatableFiles.keys

    // Delete files from current task that are not in target task
    val targetPropagatableFileNames = targetTask.taskFiles
      .filterValues { taskFile -> taskFile.shouldBePropagated() }
      .keys
    val filesToDelete = currentNonPropagatableFileNames - targetNonPropagatableFileNames - targetPropagatableFileNames
    if (filesToDelete.isNotEmpty()) {
      LOG.info("Deleting ${filesToDelete.size} old non-propagatable files: $filesToDelete")
      invokeAndWaitIfNeeded {
        runWriteAction {
          // Collect parent directories that may become empty after file deletion
          val potentiallyEmptyDirs = mutableSetOf<VirtualFile>()
          for (fileName in filesToDelete) {
            try {
              val file = taskDir.findFileByRelativePath(fileName)
              if (file != null) {
                file.parent?.let { parent ->
                  if (parent != taskDir) {
                    potentiallyEmptyDirs.add(parent)
                  }
                }
                file.delete(this)
              }
            }
            catch (e: Exception) {
              LOG.warn("Failed to delete old non-propagatable file $fileName", e)
            }
          }
          // Delete empty parent directories (in reverse depth order to handle nested dirs)
          val sortedDirs = potentiallyEmptyDirs.sortedByDescending { it.path.count { c -> c == '/' } }
          for (dir in sortedDirs) {
            try {
              if (dir.isValid && dir.children.isEmpty()) {
                LOG.info("Deleting empty directory: ${dir.name}")
                dir.delete(this)
              }
            }
            catch (e: Exception) {
              LOG.warn("Failed to delete empty directory ${dir.name}", e)
            }
          }
        }
      }
    }

    // Create non-propagatable files for target task
    if (targetNonPropagatableFiles.isNotEmpty()) {
      val filesInfo = targetNonPropagatableFiles.entries.joinToString { "${it.key}:${it.value.contents.textualRepresentation.hashCode()}" }
      LOG.info("Recreating ${targetNonPropagatableFiles.size} non-propagatable files for task '${targetTask.name}' (step ${targetTask.id}): [$filesInfo]")

      for ((filePath, taskFile) in targetNonPropagatableFiles) {
        try {
          // createChildFile handles write action internally via runInWriteActionAndWait
          // Use the file's isEditable property (test files are non-editable, some hidden files may be editable)
          val createdFile = GeneratorUtils.createChildFile(
            project,
            taskDir,
            filePath,
            taskFile.contents.textualRepresentation,
            taskFile.isEditable
          )
          if (createdFile == null) {
            LOG.error("Failed to create non-propagatable file $filePath - createChildFile returned null")
          }
          else {
            LOG.info("Successfully created non-propagatable file: ${createdFile.path}")
          }
        }
        catch (e: Exception) {
          LOG.error("Exception while recreating non-propagatable file $filePath for task ${targetTask.name}", e)
        }
      }
    }
  }

  companion object {
    private val LOG = logger<FrameworkLessonManagerImpl>()
  }
}
