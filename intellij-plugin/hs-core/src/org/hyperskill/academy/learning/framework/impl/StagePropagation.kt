package org.hyperskill.academy.learning.framework.impl

import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import org.hyperskill.academy.learning.courseFormat.ext.shouldBePropagated
import org.hyperskill.academy.learning.courseFormat.ext.testDirs
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.framework.storage.Change
import org.hyperskill.academy.learning.framework.storage.UserChanges
import org.hyperskill.academy.learning.framework.ui.PropagationConflictDialog
import org.hyperskill.academy.learning.ui.getUIName
import java.io.IOException

/**
 * Decides what happens to the learner's changes when they go from one stage to the next: are they carried there, does the
 * next stage keep its own version, or does the learner have to choose.
 */
internal class StagePropagation(
  private val project: Project,
  private val storage: () -> FrameworkStorage,
  private val snapshots: StageSnapshots,
  private val templates: OriginalTemplates
) {
  // Flag to track user's propagation choice during multi-stage navigation (jump).
  // - null: no choice made yet (first stage in jump) → show dialog
  // - true: user chose Replace → show dialog for each subsequent stage
  // - false: user chose Keep → auto-Keep for all subsequent stages without dialog
  private var propagationActive: Boolean? = null

  /** Forgets the learner's choice between their changes and the files of the next stage: a new navigation asks again */
  fun resetChoice() {
    propagationActive = null
  }

  /**
   * Returns [Change]s to propagate user changes from [currentState] to [targetTask].
   *
   * In case, when it's impossible due to simultaneous incompatible user changes in [currentState] and [targetState],
   * it asks user to choose what change he wants to apply.
   *
   * Creates merge commits with two parents when user chooses Keep or Replace:
   * - Replace: merge commit with content from current stage (propagate changes)
   * - Keep: merge commit with content from target stage (preserve target's changes)
   *
   * @param targetHasStorage true if target task has saved snapshot in storage
   * @param currentRef ref of the current task (for merge commit parent)
   * @param targetRef ref of the target task (for merge commit parent)
   */
  fun calculatePropagationChanges(
    targetTask: Task,
    currentTask: Task,
    currentState: Map<String, String>,
    targetState: Map<String, String>,
    showDialogIfConflict: Boolean,
    targetHasStorage: Boolean,
    currentRef: String,
    targetRef: String
  ): UserChanges {
    val (currentPropagatableFilesState, currentNonPropagatableFilesState) = currentState.split(currentTask)
    val (targetPropagatableFilesState, targetNonPropagatableFilesState) = targetState.split(targetTask)

    // If user previously chose Keep in this navigation sequence, auto-Keep without showing dialog
    if (propagationActive == false) {
      LOG.info("Auto-Keep for '$targetRef' (user chose Keep in previous step)")
      saveMergeSnapshot(targetTask, targetRef, currentRef, targetPropagatableFilesState, "Merge from '${currentTask.name}': Keep target changes (auto)")
      return calculateChanges(currentState, targetState)
    }

    // A lesson may have files that were non-propagatable in the previous step, but become propagatable in the new one.
    // We allow files to change a propagation flag from false to true (from non-propagatable to propagatable).
    // Course creators often have such use-case:
    // They want to make some files invisible on some prefix of the task list, and then have them visible in the rest of the tasks
    // So that they will be shown to students and will participate in solving the problem
    // For more detailed explanation, see the documentation:
    // https://jetbrains.team/p/edu/repositories/internal-documentation/files/subsystems/Framework%20Lessons/internal-part-ru.md

    // Calculate files that change propagation flag
    // Note: We also check currentTask.taskFiles directly because invisible files are not included
    // in currentNonPropagatableFilesState (since allFiles only returns visible files)
    // We check if file is invisible AND not in a test directory (test files are handled by recreateNonPropagatableFiles)
    val taskTestDirs = currentTask.testDirs
    val fromNonPropagatableToPropagatableFilesState = targetPropagatableFilesState.filter { (path, _) ->
      path in currentNonPropagatableFilesState ||
      (currentTask.taskFiles[path]?.isVisible == false &&
       taskTestDirs.none { testDir -> path.startsWith("$testDir/") || path == testDir })
    }
    val fromPropagatableToNonPropagatableFilesState = targetNonPropagatableFilesState.filter { it.key in currentPropagatableFilesState }

    // We assume that files could not change a propagation flag from true to false (for example, from visible to invisible)
    // This behavior is not intended
    if (fromPropagatableToNonPropagatableFilesState.isNotEmpty()) {
      LOG.error("Propagation flag change from propagatable to non-propagatable during navigation in non-template-based lessons is not supported")
    }

    // Only files that do not change a propagation flag can participate in propagating user changes.
    val newCurrentPropagatableFilesState = currentPropagatableFilesState.filter { it.key !in targetNonPropagatableFilesState }
    val newTargetPropagatableFilesState = targetPropagatableFilesState.filter { it.key !in fromNonPropagatableToPropagatableFilesState }

    // Files that change propagation flag are processed separately:
    // (Non-Propagatable -> Propagatable) - Changes for them are not propagated
    // (Propagatable -> Non-Propagatable) - We assume that there are no such files

    // Creates Changes to propagate all current changes of task files to a target task.
    // During propagation, we assume that in the not-template-based framework lessons, all the initial files are the same for each task.
    // Therefore, we will only add user-created files and remove user-deleted files.
    // During propagation, we do not change the text of the files.
    fun calculateCurrentTaskChanges(): UserChanges {
      val toRemove = HashMap(newTargetPropagatableFilesState)
      val propagatableFileChanges = mutableListOf<Change>()

      for ((path, text) in newCurrentPropagatableFilesState) {
        val targetText = toRemove.remove(path)
        // Propagate user-created files
        if (targetText == null) {
          propagatableFileChanges += Change.PropagateLearnerCreatedTaskFile(path, text)
        }
      }

      // Remove user-deleted files
      for ((path, _) in toRemove) {
        propagatableFileChanges += Change.RemoveTaskFile(path)
      }

      // Calculate diff for invisible files and files that become visible and change them without propagation
      val nonPropagatableFileChanges = calculateChanges(
        currentNonPropagatableFilesState,
        targetNonPropagatableFilesState + fromNonPropagatableToPropagatableFilesState
      )
      return nonPropagatableFileChanges + propagatableFileChanges
    }

    // Target task has no saved state - propagate changes without asking
    if (!targetHasStorage) {
      return calculateCurrentTaskChanges()
    }

    val currentHasLearnerChanges = hasPropagatableChangesFromOriginalTemplate(currentTask, currentPropagatableFilesState)
    val targetHasLearnerChanges = hasPropagatableChangesFromOriginalTemplate(targetTask, targetPropagatableFilesState)
    LOG.info(
      "Merge user-change check: currentRef=$currentRef, targetRef=$targetRef, " +
      "currentHasLearnerChanges=$currentHasLearnerChanges, targetHasLearnerChanges=$targetHasLearnerChanges"
    )

    when {
      currentHasLearnerChanges && !targetHasLearnerChanges -> {
        LOG.info("Auto-Replace for '$targetRef': only current task has learner changes")
        saveMergeSnapshot(
          targetTask,
          targetRef,
          currentRef,
          currentPropagatableFilesState,
          "Merge from '${currentTask.name}': Auto-replace learner changes"
        )
        return calculateCurrentTaskChanges()
      }
      !currentHasLearnerChanges && targetHasLearnerChanges -> {
        LOG.info("Auto-Keep for '$targetRef': only target task has learner changes")
        saveMergeSnapshot(
          targetTask,
          targetRef,
          currentRef,
          targetPropagatableFilesState,
          "Merge from '${currentTask.name}': Auto-keep target learner changes"
        )
        return calculateChanges(currentState, targetState)
      }
      !currentHasLearnerChanges && !targetHasLearnerChanges -> {
        LOG.info("Auto-Replace for '$targetRef': neither task has learner changes")
        saveMergeSnapshot(
          targetTask,
          targetRef,
          currentRef,
          currentPropagatableFilesState,
          "Merge from '${currentTask.name}': Auto-replace author updates"
        )
        return calculateCurrentTaskChanges()
      }
    }

    // If target snapshot has no propagatable files (empty or only test/hidden files) - auto-Replace without dialog
    // Such commits don't represent user changes, so there's nothing meaningful to keep - propagate current state
    if (newTargetPropagatableFilesState.isEmpty()) {
      LOG.info("Target snapshot has no propagatable files, auto-Replace: propagating current state without dialog")
      val mergeMessage = "Merge from '${currentTask.name}': Auto-replace (target had no user files)"
      try {
        val currentFileEntries = currentPropagatableFilesState.toFileEntries(currentTask)
        storage().saveMergeSnapshot(targetRef, currentFileEntries, listOf(targetRef, currentRef), mergeMessage)
        LOG.info("Created auto-Replace merge commit for '$targetRef' with parents [$targetRef, $currentRef]")
      } catch (e: IOException) {
        LOG.error("Failed to create auto-Replace merge commit for '$targetRef'", e)
      }
      return calculateCurrentTaskChanges()
    }

    // If current and target propagatable files are identical - no need for dialog
    // Just calculate diff for non-propagatable files
    if (newCurrentPropagatableFilesState == newTargetPropagatableFilesState) {
      return calculateChanges(
        currentNonPropagatableFilesState,
        targetNonPropagatableFilesState + fromNonPropagatableToPropagatableFilesState
      )
    }

    // Target has saved state with propagatable files AND content differs - ask user before overwriting
    val keepChanges = if (showDialogIfConflict) {
      val currentTaskName = "${currentTask.getUIName()} ${currentTask.index}"
      val targetTaskName = "${targetTask.getUIName()} ${targetTask.index}"
      val result = PropagationConflictDialog.show(
        project,
        currentTaskName,
        targetTaskName,
        newCurrentPropagatableFilesState,
        newTargetPropagatableFilesState
      )
      result == PropagationConflictDialog.Result.KEEP
    }
    else {
      // When dialog is suppressed, default to Keep (preserve target's content).
      // This is the safest default for automated scenarios (e.g., lesson updates).
      // For project open, the caller should pass showDialogIfConflict=true to let user decide.
      LOG.info("Dialog suppressed, using Keep to preserve target content for '${targetTask.name}'")
      true
    }

    return if (keepChanges) {
      // User chose Keep - create merge commit with target's content
      // This records that we "merged" but kept our version (like git merge with "ours" strategy)
      propagationActive = false
      saveMergeSnapshot(targetTask, targetRef, currentRef, targetPropagatableFilesState, "Merge from '${currentTask.name}': Keep target changes")
      calculateChanges(currentState, targetState)
    }
    else {
      // User chose Replace - create merge commit with current's content
      // This propagates changes from current stage to target stage
      propagationActive = true
      saveMergeSnapshot(targetTask, targetRef, currentRef, currentPropagatableFilesState, "Merge from '${currentTask.name}': Replace with propagated changes")
      calculateCurrentTaskChanges()
    }
  }

  /**
   * Calculates changes for first visit to a new stage (forward navigation without existing snapshot).
   *
   * The key difference from [calculateChanges]:
   * - For propagatable files: keep user's current state, only ADD new files from target templates
   * - For non-propagatable files: use target templates (user couldn't modify them anyway)
   *
   * This preserves user's code while adding any new template files the author added for this stage.
   *
   * @param currentState Current propagatable files from disk (user's code)
   * @param targetState Target templates (all visible non-test files from target task)
   * @param targetTask The task we're navigating to (used to determine file propagation status)
   */
  fun calculateFirstVisitChanges(
    currentState: FLTaskState,
    targetState: FLTaskState,
    currentTask: Task,
    targetTask: Task
  ): UserChanges {
    val changes = mutableListOf<Change>()

    // 1. Propagate user-created files from current state that are NOT in target template
    for ((path, text) in currentState) {
      if (path !in targetState) {
        LOG.info("First visit: propagating user-created file '$path'")
        changes += Change.PropagateLearnerCreatedTaskFile(path, text)
      }
    }

    // 2. Handle files from target template
    for ((path, text) in targetState) {
      val taskFile = targetTask.taskFiles[path]
      val isPropagatable = taskFile?.shouldBePropagated() ?: true

      if (isPropagatable) {
        if (path !in currentState) {
          val currentTaskFile = currentTask.taskFiles[path]
          val originalCurrentTemplate = templates.get(currentTask)
          val wasInCurrentTemplate = originalCurrentTemplate?.containsKey(path) ?: false
          // The learner diverged from the current task's template if they added or removed
          // propagatable files (compared with the captured original template). When diverged, their
          // current state defines the propagatable files (see FrameworkLesson.propagateFilesOnNavigation),
          // so an author template file absent from it is discarded rather than re-added.
          val learnerDiverged = originalCurrentTemplate != null &&
            currentState.keys != originalCurrentTemplate.keys
          when {
            currentTaskFile != null && !currentTaskFile.shouldBePropagated() -> {
              // The file was non-propagatable (e.g. invisible) in the current task and becomes
              // propagatable (visible) in the target task. Changes for such files are not propagated,
              // so we add the author's version.
              LOG.info("First visit: adding '$path' that became propagatable in target task")
              changes += Change.AddFile(path, text)
            }
            wasInCurrentTemplate -> {
              // The file existed in the current task's original propagatable template but is absent
              // from the learner's current state, i.e. the learner deleted it. Respect that deletion.
              LOG.info("First visit: discarding propagatable file '$path' the learner deleted")
              changes += Change.RemoveTaskFile(path)
            }
            learnerDiverged -> {
              // The learner replaced the propagatable files (added/removed files), so an author
              // template file absent from their state is discarded rather than re-added.
              LOG.info("First visit: discarding author propagatable file '$path' (learner replaced propagatable files)")
              changes += Change.RemoveTaskFile(path)
            }
            else -> {
              // Regular course: the file is a genuinely new template the author introduced in the
              // target stage (it was never part of the current task's template, so it could not have
              // been deleted by the learner). Add the author's version.
              LOG.info("First visit: adding new author template file '$path' introduced in target task")
              changes += Change.AddFile(path, text)
            }
          }
        }
        // If it's in both, we keep the user's version from currentState (it's already on disk)
      }
      else {
        // Non-propagatable files (e.g., read-only reference files):
        // Always use target version since user couldn't modify them
        LOG.info("First visit: adding non-propagatable file '$path'")
        changes += Change.AddFile(path, text)
      }
    }

    LOG.info("First visit changes: ${changes.size} changes")
    return UserChanges(changes)
  }

  /** The snapshot has [propagatableFilesState] and the tests and the hidden files of [targetTask] */
  private fun saveMergeSnapshot(
    targetTask: Task,
    targetRef: String,
    currentRef: String,
    propagatableFilesState: FLTaskState,
    message: String
  ) {
    try {
      val fullSnapshot = snapshots.build(targetTask, propagatableFilesState)
      storage().saveMergeSnapshot(targetRef, fullSnapshot, listOf(targetRef, currentRef), message)
      LOG.info("Created merge commit for '$targetRef' with parents [$targetRef, $currentRef]: ${fullSnapshot.size} files")
    }
    catch (e: IOException) {
      LOG.error("Failed to create merge commit for '$targetRef'", e)
    }
  }

  private fun hasPropagatableChangesFromOriginalTemplate(task: Task, propagatableFilesState: FLTaskState): Boolean {
    val storage = storage()
    val ref = task.getStorageRef()
    try {
      if (storage.hasRef(ref)) {
        val learnerModifiedFiles = storage.getSnapshot(ref)
          .filter { (path, entry) -> path in propagatableFilesState && entry.hasLearnerModification }
        if (learnerModifiedFiles.isNotEmpty()) {
          LOG.info(
            "hasPropagatableChangesFromOriginalTemplate: task='${task.name}' has learner-modified files: " +
            learnerModifiedFiles.keys.joinToString()
          )
          return true
        }
      }
    }
    catch (e: IOException) {
      LOG.warn("Failed to inspect learner modification metadata for '${task.name}'", e)
    }

    val originalTemplateFiles = templates.get(task)
    if (originalTemplateFiles == null) {
      LOG.info("hasPropagatableChangesFromOriginalTemplate: no template cache for '${task.name}', falling back to parent comparison")
      return hasPropagatableChangesFromParent(ref, task)
    }

    val (originalPropagatableFiles, _) = originalTemplateFiles.split(task)
    val hasChanges = propagatableFilesState != originalPropagatableFiles
    LOG.info(
      "hasPropagatableChangesFromOriginalTemplate: task='${task.name}', hasChanges=$hasChanges " +
      "(current=${propagatableFilesState.size} files, original=${originalPropagatableFiles.size} files)"
    )
    return hasChanges
  }

  /**
   * Checks if the current ref has propagatable file changes compared to its parent commit.
   * Returns true if:
   * - There's no parent (first commit) - considered as having changes
   * - Propagatable files differ from parent - user made code changes
   * Returns false if:
   * - Only non-propagatable files (tests, hidden) changed - no user code changes
   *
   * This is used to skip Keep/Replace dialog when only test files were updated
   * (e.g., author updated tests via Update Course).
   */
  private fun hasPropagatableChangesFromParent(ref: String, task: Task): Boolean {
    val storage = storage()
    val commitHash = storage.resolveRef(ref)
    if (commitHash == null) {
      LOG.info("hasPropagatableChangesFromParent: ref=$ref has no commit, assuming has changes")
      return true
    }

    val commit = storage.getCommit(commitHash)
    if (commit == null) {
      LOG.info("hasPropagatableChangesFromParent: commit=$commitHash not found, assuming has changes")
      return true
    }

    val parentHash = commit.parentHashes.firstOrNull()
    if (parentHash == null) {
      // First commit in the chain - considered as having changes
      LOG.info("hasPropagatableChangesFromParent: ref=$ref is first commit, assuming has changes")
      return true
    }

    val parentCommit = storage.getCommit(parentHash)
    if (parentCommit == null) {
      LOG.info("hasPropagatableChangesFromParent: parent commit=$parentHash not found, assuming has changes")
      return true
    }

    try {
      val currentSnapshot = storage.getSnapshot(ref).toContentMap()
      val parentSnapshot = storage.getSnapshotByHash(parentCommit.snapshotHash)?.toContentMap()
      if (parentSnapshot == null) {
        LOG.info("hasPropagatableChangesFromParent: parent snapshot not found, assuming has changes")
        return true
      }

      // Compare only propagatable files
      val (currentPropagatable, _) = currentSnapshot.split(task)
      val (parentPropagatable, _) = parentSnapshot.split(task)

      val hasChanges = currentPropagatable != parentPropagatable
      LOG.info("hasPropagatableChangesFromParent: ref=$ref, hasChanges=$hasChanges (current=${currentPropagatable.size} files, parent=${parentPropagatable.size} files)")
      return hasChanges
    } catch (e: Exception) {
      LOG.warn("hasPropagatableChangesFromParent: error comparing snapshots, assuming has changes", e)
      return true
    }
  }

  companion object {
    private val LOG = logger<FrameworkLessonManagerImpl>()
  }
}
