package org.hyperskill.academy.learning.navigation

import com.intellij.ide.projectView.ProjectView
import com.intellij.openapi.application.WriteIntentReadAction
import com.intellij.openapi.application.runInEdt
import com.intellij.openapi.application.runWriteAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.ToolWindowId
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.util.SlowOperations
import com.intellij.util.concurrency.annotations.RequiresBlockingContext
import com.intellij.util.concurrency.annotations.RequiresEdt
import com.intellij.util.ui.tree.TreeUtil
import org.hyperskill.academy.learning.*
import org.hyperskill.academy.learning.courseFormat.*
import org.hyperskill.academy.learning.courseFormat.ext.*
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.courseGeneration.GeneratorUtils
import org.hyperskill.academy.learning.framework.FrameworkLessonManager
import org.hyperskill.academy.learning.taskToolWindow.EditorHider
import org.hyperskill.academy.learning.taskToolWindow.EduFileEditorManagerListener
import org.hyperskill.academy.learning.taskToolWindow.ui.TaskToolWindowFactory
import org.hyperskill.academy.learning.taskToolWindow.ui.TaskToolWindowView
import org.jetbrains.annotations.VisibleForTesting
import javax.swing.tree.TreePath

object NavigationUtils {

  fun nextTask(task: Task): Task? {
    if (isUnsolvedHyperskillStage(task) || isLastHyperskillStage(task) || isLastHyperskillProblem(task)) return null

    val currentLesson = task.lesson
    val taskList = currentLesson.taskList
    if (task.index < taskList.size) return taskList[task.index]

    var nextLesson = nextLesson(currentLesson) ?: return null
    var nextLessonTaskList = nextLesson.taskList
    while (nextLessonTaskList.isEmpty()) {
      nextLesson = nextLesson(nextLesson) ?: return null
      nextLessonTaskList = nextLesson.taskList
    }
    return nextLessonTaskList.firstOrNull()
  }

  fun previousTask(task: Task): Task? {
    if (isFirstHyperskillProblem(task)) return null

    val currentLesson = task.lesson
    val prevTaskIndex = task.index - 2
    if (prevTaskIndex >= 0) return currentLesson.taskList[prevTaskIndex]

    var prevLesson = previousLesson(currentLesson) ?: return null
    //getting last task in previous lesson
    var prevLessonTaskList = prevLesson.taskList
    while (prevLessonTaskList.isEmpty()) {
      prevLesson = previousLesson(prevLesson) ?: return null
      prevLessonTaskList = prevLesson.taskList
    }
    return prevLessonTaskList[prevLessonTaskList.size - 1]
  }

  fun isUnsolvedHyperskillStage(task: Task): Boolean {
    val course = task.course as? HyperskillCourse ?: return false
    if (task.lesson != course.getProjectLesson() || task.status == CheckStatus.Solved) return false
    val stage = course.stages.getOrNull(task.index - 1) ?: return false
    return !stage.isCompleted
  }

  private fun isLastHyperskillStage(task: Task): Boolean {
    val course = task.course as? HyperskillCourse ?: return false
    return task.lesson == course.getProjectLesson() && task.index == course.stages.size
  }

  private fun isFirstHyperskillProblem(task: Task): Boolean {
    val course = task.course as? HyperskillCourse ?: return false
    return task.lesson != course.getProjectLesson() && task.index == 1
  }

  fun isLastHyperskillProblem(task: Task): Boolean {
    val course = task.course as? HyperskillCourse ?: return false
    val lesson = task.lesson
    return lesson != course.getProjectLesson() && task.index == lesson.items.size
  }

  fun nextLesson(lesson: Lesson): Lesson? {
    val container = lesson.container
    val siblings = container.items
    val nextLessonIndex = lesson.index
    if (nextLessonIndex < siblings.size) {
      return nextLesson(siblings, nextLessonIndex)
    }
    if (container is Section) {
      val items = lesson.course.items
      val nextIndex = container.index
      return nextLesson(items, nextIndex)
    }
    return null
  }

  private fun nextLesson(siblings: List<StudyItem>, nextIndex: Int): Lesson? {
    if (nextIndex >= siblings.size) {
      return null
    }
    val item = siblings[nextIndex]
    if (item is Lesson) {
      return item
    }
    else if (item is Section) {
      val sectionLessons = item.lessons
      if (sectionLessons.isNotEmpty()) {
        return sectionLessons[0]
      }
    }
    return null
  }

  private fun previousLesson(lesson: Lesson): Lesson? {
    val container = lesson.container
    val siblings = container.items
    val prevLessonIndex = lesson.index - 2
    if (prevLessonIndex >= 0) {
      return previousLesson(siblings, prevLessonIndex)
    }
    if (container is Section) {
      val items = lesson.course.items
      val previousItemIndex = container.index - 2
      return previousLesson(items, previousItemIndex)
    }
    return null
  }

  private fun previousLesson(siblings: List<StudyItem>, prevIndex: Int): Lesson? {
    if (prevIndex < 0) {
      return null
    }
    val item = siblings[prevIndex]
    if (item is Lesson) {
      return item
    }
    else if (item is Section) {
      val sectionLessons = item.lessons
      if (sectionLessons.isNotEmpty()) {
        return sectionLessons[sectionLessons.size - 1]
      }
    }
    return null
  }


  @VisibleForTesting
  fun getFirstTask(course: Course): Task? {
    WriteIntentReadAction.run {
      // VFS refresh is needed to ensure file system is up-to-date before navigation
      // but it's a slow operation, so we use knownIssue to suppress EDT warning 
      SlowOperations.knownIssue("EDU-XXXX").use {
        LocalFileSystem.getInstance().refresh(false)
      }
    }
    val firstItem = course.items.firstOrNull() ?: return null
    val firstLesson = if (firstItem is Section) firstItem.lessons.firstOrNull() else firstItem as Lesson
    if (firstLesson != null) return firstLesson.taskList.firstOrNull()
    return null
  }

  fun openFirstTask(course: Course, project: Project) {
    val firstTask = getFirstTask(course) ?: return
    navigateToTask(project, firstTask)
  }

  private fun getFirstTaskFile(taskDir: VirtualFile, task: Task): VirtualFile? {
    val taskFiles = task.taskFiles.values
    val configurator = task.course.configurator
    val firstVisibleTaskFile = taskFiles
                                 .sortedBy { it.name }
                                 .firstOrNull { it.isVisible && configurator?.isTestFile(task, it.name) != true }
                               ?: return null
    return firstVisibleTaskFile.findTaskFileInDir(taskDir)
  }

  fun navigateToTask(project: Project, sectionName: String?, lessonName: String, taskName: String) {
    val course = StudyTaskManager.getInstance(project).course ?: return
    val lesson = course.getLesson(sectionName, lessonName) ?: return
    val task = lesson.getTask(taskName) ?: return
    project.invokeLater { navigateToTask(project, task) }
  }

  fun navigateToTask(
    project: Project,
    task: Task,
    fromTask: Task? = null,
    showDialogIfConflict: Boolean = true,
    closeOpenedFiles: Boolean = true,
    fileToActivate: VirtualFile? = null
  ) {
    runInEdt {
      WriteIntentReadAction.run {
        navigateToTaskInternal(project, task, fromTask, showDialogIfConflict, closeOpenedFiles, fileToActivate)
      }
      TaskNavigationExtension.EP.forEachExtensionSafe {
        it.onTaskNavigation(project, task, fromTask)
      }
    }
  }

  @RequiresEdt
  private fun navigateToTaskInternal(
    project: Project,
    task: Task,
    fromTask: Task?,
    showDialogIfConflict: Boolean,
    closeOpenedFiles: Boolean,
    fileToActivate: VirtualFile?
  ) {
    if (closeOpenedFiles) {
      for (file in FileEditorManager.getInstance(project).openFiles) {
        FileEditorManager.getInstance(project).closeFile(file)
      }
    }
    val taskFiles = task.taskFiles

    // Use parentOrNull for safe access - task may not have parent set yet during initial navigation
    val lesson = task.parentOrNull as? Lesson

    // We should save student answers and apply diffs only in student mode
    if (lesson is FrameworkLesson && fromTask != null && fromTask.parentOrNull == lesson) {
      fromTask.saveStudentAnswersIfNeeded(project)
      prepareFilesForTargetTask(project, lesson, fromTask, task, showDialogIfConflict)
      project.course?.configurator?.courseBuilder?.refreshProject(project, RefreshCause.STRUCTURE_MODIFIED)

      // Synchronously refresh VFS and reload cached documents to prevent "File Cache Conflict" dialogs.
      // This is needed because prepareFilesForTargetTask modifies files on disk, and documents
      // (even for closed files) may have cached content that doesn't match the new disk content.
      val taskDir = task.getDir(project.courseDir)
      if (taskDir != null) {
        taskDir.refresh(false, true)
        val allFiles = mutableListOf<VirtualFile>()
        VfsUtil.iterateChildrenRecursively(taskDir, null) { file ->
          if (!file.isDirectory) allFiles.add(file)
          true
        }
        if (allFiles.isNotEmpty()) {
          FileDocumentManager.getInstance().reloadFiles(*allFiles.toTypedArray())
        }
      }
    }

    val taskDir = task.getDir(project.courseDir) ?: return

    if (taskFiles.isEmpty()) {
      openWithoutFile(project, task, taskDir)
      return
    }

    @Suppress("NAME_SHADOWING")
    var fileToActivate: VirtualFile? = fileToActivate

    val isEditorNeeded = !EditorHider.isNotNeededFor(task) || FileEditorManager.getInstance(project).hasOpenFiles()
    if (fileToActivate == null && isEditorNeeded) {
      fileToActivate = getFirstTaskFile(taskDir, task)
    }

    ProjectView.getInstance(project).refresh()
    if (fileToActivate != null) {
      updateProjectView(project, fileToActivate)
    }
    else {
      openWithoutFile(project, task, taskDir)
    }

    ToolWindowManager.getInstance(project).getToolWindow(ToolWindowId.RUN)?.hide(null)

    if (lesson is FrameworkLesson) {
      runInEdt {
        runWriteAction {
          setHighlightLevelForFilesInTask(task, project)
        }
      }
    }
  }

  /** A task usually gets into the tool window together with its file, see [EduFileEditorManagerListener]. This one opens no file */
  @RequiresEdt
  private fun openWithoutFile(project: Project, task: Task, taskDir: VirtualFile) {
    val selectingDir = task.findSourceDir(taskDir) ?: taskDir
    ProjectView.getInstance(project).select(selectingDir, selectingDir, false)
    TaskToolWindowView.getInstance(project).currentTask = task
    ToolWindowManager.getInstance(project).getToolWindow(TaskToolWindowFactory.STUDY_TOOL_WINDOW)?.show()
    EditorHider.getInstance(project).update()
  }

  /** Brings the editor back on a step that was opened without its file, see [EditorHider] */
  @RequiresEdt
  fun openFirstTaskFile(project: Project, task: Task) {
    val taskDir = task.getDir(project.courseDir) ?: return
    val file = getFirstTaskFile(taskDir, task) ?: return
    updateProjectView(project, file)
  }

  @RequiresEdt
  fun setHighlightLevelForFilesInTask(task: Task, project: Project) {
    checkIsWriteActionAllowed()
    for (taskFile in task.taskFiles.values) {
      val virtualFile = taskFile.getVirtualFile(project)
      virtualFile?.setHighlightLevelInsideWriteAction(project, taskFile.errorHighlightLevel)
    }
  }

  @RequiresEdt
  @RequiresBlockingContext
  fun prepareFilesForTargetTask(
    project: Project,
    frameworkLesson: FrameworkLesson,
    currentTask: Task, targetTask: Task,
    showDialogIfConflict: Boolean
  ) {
    val dir = currentTask.getDir(project.courseDir) ?: return
    val frameworkLessonManager = FrameworkLessonManager.getInstance(project)
    if (currentTask.index != targetTask.index) {
      // Once for all the stages on the way, before anything changes
      val stagesOnTheWay = minOf(currentTask.index, targetTask.index)..maxOf(currentTask.index, targetTask.index)
      frameworkLessonManager.waitForOriginalTestFiles(frameworkLesson, frameworkLesson.taskList.filter { it.index in stagesOnTheWay })
    }

    setReadOnlyFlagToNonEditableFiles(project, currentTask, false)

    @Suppress("NAME_SHADOWING")
    var currentTask = currentTask
    while (currentTask.index != targetTask.index) {
      if (currentTask.index < targetTask.index) {
        frameworkLessonManager.prepareNextTask(frameworkLesson, dir, showDialogIfConflict)
      }
      else {
        frameworkLessonManager.preparePrevTask(frameworkLesson, dir, showDialogIfConflict)
      }
      currentTask = frameworkLesson.currentTask() ?: break
    }

    // Reload documents from disk to sync editor content with file changes made by prepareNextTask/preparePrevTask.
    // This prevents "File Cache Conflict" dialogs when test files are recreated with different content.
    val fileDocumentManager = FileDocumentManager.getInstance()
    val editorManager = FileEditorManager.getInstance(project)
    val openFiles = editorManager.openFiles
    if (openFiles.isNotEmpty()) {
      fileDocumentManager.reloadFiles(*openFiles)
    }
    setReadOnlyFlagToNonEditableFiles(project, currentTask, true)
  }

  @RequiresEdt
  private fun updateProjectView(project: Project, fileToActivate: VirtualFile) {
    FileEditorManager.getInstance(project).openFile(fileToActivate, true)
    val viewPane = ProjectView.getInstance(project).currentProjectViewPane ?: return
    val tree = viewPane.tree
    ProjectView.getInstance(project).selectCB(fileToActivate, fileToActivate, false).doWhenDone {
      val paths = TreeUtil.collectExpandedPaths(tree)
      val toCollapse = ArrayList<TreePath>()
      val selectedPath = tree.selectionPath
      for (treePath in paths) {
        if (treePath.isDescendant(selectedPath)) continue
        if (toCollapse.isEmpty()) {
          toCollapse.add(treePath)
          continue
        }
        for (i in toCollapse.indices) {
          val path = toCollapse[i]
          if (treePath.isDescendant(path)) {
            toCollapse[i] = treePath
          }
          else {
            if (!path.isDescendant(treePath)) {
              toCollapse.add(treePath)
            }
          }
        }
      }
      for (path in toCollapse) {
        tree.collapsePath(path)
        tree.fireTreeCollapsed(path)
      }
    }
  }

  private fun setReadOnlyFlagToNonEditableFiles(project: Project, task: Task, readOnlyFlag: Boolean) {
    runWriteAction {
      for (taskFile in task.taskFiles.values.filter { !it.isEditable }) {
        val virtualTaskFile = taskFile.getVirtualFile(project) ?: continue
        if (readOnlyFlag) {
          GeneratorUtils.addNonEditableFileToCourse(task.course, virtualTaskFile)
        }
        else {
          GeneratorUtils.removeNonEditableFileFromCourse(task.course, virtualTaskFile)
        }
      }
    }
  }
}
