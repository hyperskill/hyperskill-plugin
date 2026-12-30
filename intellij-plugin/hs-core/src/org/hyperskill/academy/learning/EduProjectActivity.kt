package org.hyperskill.academy.learning

import com.intellij.ide.projectView.ProjectView
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.edtWriteAction
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.waitForSmartMode
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.wm.ToolWindowAnchor
import com.intellij.openapi.wm.ToolWindowId
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.platform.backend.observation.trackActivity
import com.intellij.util.concurrency.annotations.RequiresBlockingContext
import com.intellij.util.concurrency.annotations.RequiresEdt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.hyperskill.academy.learning.EduUtilsKt.isEduProject
import org.hyperskill.academy.learning.EduUtilsKt.isNewlyCreated
import org.hyperskill.academy.learning.actions.EduActionUtils.getCurrentTask
import org.hyperskill.academy.learning.courseFormat.Course
import org.hyperskill.academy.learning.courseFormat.FrameworkLesson
import org.hyperskill.academy.learning.courseFormat.ext.configurator
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.framework.FrameworkLessonManager
import org.hyperskill.academy.learning.handlers.UserCreatedFileListener
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.hyperskill.academy.learning.navigation.NavigationUtils
import org.hyperskill.academy.learning.navigation.NavigationUtils.setHighlightLevelForFilesInTask
import org.hyperskill.academy.learning.newproject.coursesStorage.CoursesStorage
import org.hyperskill.academy.learning.projectView.CourseViewPane
import org.hyperskill.academy.learning.projectView.DataGripCourseViewPane
import org.hyperskill.academy.learning.stepik.hyperskill.metrics.ProjectSetupReport
import org.hyperskill.academy.learning.submissions.SubmissionSettings
import org.hyperskill.academy.learning.taskToolWindow.EditorHider
import org.hyperskill.academy.learning.yaml.YamlFormatSynchronizer
import org.jetbrains.annotations.VisibleForTesting

class EduProjectActivity : ProjectActivity {
  override suspend fun execute(project: Project) {
    val startedAt = System.currentTimeMillis()
    configureProject(project)

    // Outside of the tracked activity: it waits until all of them end
    val course = StudyTaskManager.getInstance(project).course
    if (!isUnitTestMode && course is HyperskillCourse && project.isNewlyCreated()) {
      ProjectSetupReport.awaitAndReport(project, course, startedAt)
    }
  }

  private suspend fun configureProject(project: Project) = project.trackActivity(EduCourseConfigurationActivityKey) {
    if (!project.isEduProject()) return@trackActivity

    val manager = StudyTaskManager.getInstance(project)
    val connection = ApplicationManager.getApplication().messageBus.connect(manager)
    if (!isUnitTestMode) {
      val vfsListener = UserCreatedFileListener(project)
      connection.subscribe(VirtualFileManager.VFS_CHANGES, vfsListener)

      EduDocumentListener.setGlobalListener(project, manager)
    }

    // Not sure we want to wait
    project.waitForSmartMode()

    val course = manager.course
    if (course == null) {
      LOG.warn("Opened project is with null course")
      return@trackActivity
    }

    cacheFrameworkLessonTemplates(project, course)

    withContext(Dispatchers.EDT) {
      val fileEditorManager = FileEditorManager.getInstance(project)
      // Without open files the learner can still be on a step, for example one that has no files
      val isStepOpened = fileEditorManager.hasOpenFiles() || project.getCurrentTask() != null
      if (!isStepOpened && !SubmissionSettings.getInstance(project).stateOnClose) {
        val lastStep = EditorHider.getInstance(project).lastStep
        if (lastStep != null) NavigationUtils.navigateToTask(project, lastStep) else NavigationUtils.openFirstTask(course, project)
      }
    }
    selectProjectView(project, true)

    withContext(Dispatchers.EDT) {
      migrateYaml(project, course)
      setupProject(project, course)
      val coursesStorage = CoursesStorage.getInstance()
      val location = project.basePath
      if (!coursesStorage.hasCourse(course) && location != null) {
        coursesStorage.addCourse(course, location)
      }
    }

    // `edtWriteAction` and not `writeAction`: since 2026.2 the latter takes the write lock on a background thread,
    // and `setHighlightLevelForFilesInTask` needs the EDT (see `VirtualFile.setHighlightLevelInsideWriteAction`).
    edtWriteAction {
      course.visitTasks {
        setHighlightLevelForFilesInTask(it, project)
      }
    }
  }

  @VisibleForTesting
  @RequiresBlockingContext
  fun migrateYaml(project: Project, course: Course) {
    // `saveAll` rewrites every config file from the in-memory model. If that model resolved only partially
    // (see `YamlDeepLoader.removeNonExistingTaskFiles`, which silently drops unresolvable task files), running it on
    // every project open turns a transient loading problem into permanent data loss on disk. Save only when a
    // migration actually ran: the YAML-format migration in
    // `YamlDeepLoader.loadCourse` already has its own `needMigration`-gated `saveAll`.
    if (!migrateCanCheckLocallyYaml(project, course)) return
    YamlFormatSynchronizer.saveAll(project)
  }

  /**
   * Returns `true` if a migration was performed and the configs have to be written back to disk.
   */
  private fun migrateCanCheckLocallyYaml(project: Project, course: Course): Boolean {
    val propertyComponent = PropertiesComponent.getInstance(project)
    if (propertyComponent.getBoolean(YAML_MIGRATED)) return false
    propertyComponent.setValue(YAML_MIGRATED, true)
    if (course !is HyperskillCourse) return false
    return true
  }

  // In general, it's hack to select proper Project View pane for course projects
  // Should be replaced with proper API
  private fun selectProjectView(project: Project, retry: Boolean) {
    ToolWindowManager.getInstance(project).invokeLater {
      val toolWindow = ToolWindowManager.getInstance(project).getToolWindow(ToolWindowId.PROJECT_VIEW)
      // Since 2020.1 project view tool window can be uninitialized here yet
      if (toolWindow == null) {
        if (retry) {
          selectProjectView(project, false)
        }
        else {
          LOG.warn("Failed to show Course View because Project View is not initialized yet")
        }
        return@invokeLater
      }
      val projectView = ProjectView.getInstance(project)
      if (projectView != null) {
        // DataGrip's Project View takes only panes of its own kinds and leaves out CourseViewPane: the course is in
        // DataGripCourseViewPane there
        val courseViewId = listOf(CourseViewPane.ID, DataGripCourseViewPane.ID).find { projectView.getProjectViewPaneById(it) != null }
        if (courseViewId == null) {
          LOG.warn("Project View has no course pane")
          return@invokeLater
        }
        val selectedViewId = ProjectView.getInstance(project).currentViewId
        if (courseViewId != selectedViewId) {
          projectView.changeView(courseViewId)
        }
        // DataGrip keeps its Project View, the Files tool window, on the right, where the Task tool window is, and only
        // one of them shows. A new course project gets the course on the left, as in other IDEs
        if (courseViewId == DataGripCourseViewPane.ID && project.isNewlyCreated() && toolWindow.anchor == ToolWindowAnchor.RIGHT) {
          toolWindow.setAnchor(ToolWindowAnchor.LEFT, null)
        }
      }
      else {
        LOG.warn("Failed to select Project View")
      }
      toolWindow.show()
    }
  }

  @RequiresEdt
  @RequiresBlockingContext
  private fun setupProject(project: Project, course: Course) {
    val configurator = course.configurator
    if (configurator == null) {
      LOG.warn("Failed to refresh gradle project: configurator for `${course.languageId}` is null")
      return
    }

    if (!isUnitTestMode && project.isNewlyCreated()) {
      configurator.courseBuilder.refreshProject(project, RefreshCause.PROJECT_CREATED)
    }

    // Android Studio creates `gradlew` not via VFS, so we have to refresh project dir
    runInBackground(project, EduCoreBundle.message("refresh.course.project.directory"), false) {
      VfsUtil.markDirtyAndRefresh(false, true, true, project.courseDir)
    }
  }

  /**
   * Captures the original propagatable template (visible non-test files) of every framework task
   * before the learner can edit. During first-visit navigation this lets us tell a template file
   * the learner deleted apart from a genuinely new author template introduced in the target stage.
   *
   * Hyperskill courses populate this cache from API when opening a stage in the IDE, so we only need
   * to cover regular (non-Hyperskill) framework courses here.
   */
  private fun cacheFrameworkLessonTemplates(project: Project, course: Course) {
    if (course is HyperskillCourse) return
    val frameworkLessonManager = FrameworkLessonManager.getInstance(project)
    course.visitLessons { lesson ->
      if (lesson is FrameworkLesson) {
        for (task in lesson.taskList) {
          frameworkLessonManager.updateOriginalTemplateFiles(task)
        }
      }
    }
  }

  companion object {
    private val LOG: Logger = logger<EduProjectActivity>()

    private const val YAML_MIGRATED = "Hyperskill.Yaml.Migrate"
  }
}
