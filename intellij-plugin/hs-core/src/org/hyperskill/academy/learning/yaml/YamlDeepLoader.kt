package org.hyperskill.academy.learning.yaml

import com.fasterxml.jackson.databind.ObjectMapper
import com.intellij.lang.Language
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.runWriteAction
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import org.hyperskill.academy.learning.AdditionalFilesUtils.collectAdditionalFiles
import org.hyperskill.academy.learning.Err
import org.hyperskill.academy.learning.Ok
import org.hyperskill.academy.learning.configuration.EduConfiguratorManager.findConfigurator
import org.hyperskill.academy.learning.courseDir
import org.hyperskill.academy.learning.courseFormat.*
import org.hyperskill.academy.learning.courseFormat.EduFormatNames.HYPERSKILL_PROJECTS_URL
import org.hyperskill.academy.learning.courseFormat.ext.getDir
import org.hyperskill.academy.learning.courseFormat.ext.getVirtualFile
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.courseGeneration.GeneratorUtils
import org.hyperskill.academy.learning.framework.FrameworkLessonManager
import org.hyperskill.academy.learning.invokeLater
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.hyperskill.academy.learning.notification.EduNotificationManager
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillConnector
import org.hyperskill.academy.learning.yaml.YamlConfigSettings.configFileName
import org.hyperskill.academy.learning.yaml.YamlFormatSynchronizer.mapper
import org.hyperskill.academy.learning.yaml.YamlLoader.deserializeContent
import org.hyperskill.academy.learning.yaml.errorHandling.RemoteYamlLoadingException
import org.hyperskill.academy.learning.yaml.errorHandling.loadingError
import org.hyperskill.academy.learning.yaml.format.getRemoteChangeApplierForItem
import org.hyperskill.academy.learning.yaml.migrate.ADDITIONAL_FILES_COLLECTOR_MAPPER_KEY
import org.hyperskill.academy.learning.yaml.migrate.NEWER_COURSE_YAML_VERSION_MAPPER_KEY
import org.hyperskill.academy.learning.yaml.migrate.YAML_VERSION_MAPPER_KEY
import org.hyperskill.academy.learning.yaml.migrate.YamlMigrator
import org.jetbrains.annotations.NonNls

object YamlDeepLoader {
  private val HYPERSKILL_PROJECT_REGEX = "$HYPERSKILL_PROJECTS_URL/(\\d+)/.*".toRegex()
  private val LOG = Logger.getInstance(YamlDeepLoader::class.java)

  @Throws(RemoteYamlLoadingException::class)
  fun loadCourse(project: Project): Course? {
    val projectDir = project.courseDir

    @NonNls
    val errorMessageToLog = "Course yaml config cannot be null"
    val courseConfig = projectDir.findChild(YamlConfigSettings.COURSE_CONFIG) ?: error(errorMessageToLog)

    // the initial mapper has no idea whether the course is in the CC or in the Student mode
    val initialMapper = YamlMapper.basicMapper()
    initialMapper.setupForMigration(project)
    val deserializedItem = deserializeItemProcessingErrors(courseConfig, project, mapper = initialMapper)
    if (deserializedItem == null) {
      LOG.warn("Failed to deserialize course from ${courseConfig.path}: deserializeItemProcessingErrors returned null")
      return null
    }
    val deserializedCourse = deserializedItem as? Course
    if (deserializedCourse == null) {
      LOG.warn("Failed to cast deserialized item to Course from ${courseConfig.path}: actual type is ${deserializedItem::class.simpleName}")
      return null
    }

    val migrator = YamlMigrator(initialMapper)
    val needMigration = migrator.needMigration()

    // A course written by a newer plugin has already been downgraded to the supported version by `YamlMigrator.migrateCourse`,
    // so its original version is read from a separate key, not from `YAML_VERSION_MAPPER_KEY`
    val newerCourseYamlVersion = initialMapper.getEduValue(NEWER_COURSE_YAML_VERSION_MAPPER_KEY)
    if (newerCourseYamlVersion != null) {
      showYamlVersionCompatibilityNotification(project, newerCourseYamlVersion, YamlMapper.CURRENT_YAML_VERSION)
    }

    // this mapper already respects course mode, it will be used to deserialize all other course items
    val mapper = mapper()
    mapper.setupForMigration(project)
    mapper.setEduValue(YAML_VERSION_MAPPER_KEY, initialMapper.getEduValue(YAML_VERSION_MAPPER_KEY))

    deserializedCourse.items = deserializedCourse.deserializeContent(project, deserializedCourse.items, mapper)
    deserializedCourse.items.forEach { deserializedItem ->
      when (deserializedItem) {
        is Section -> {
          // set parent to correctly obtain dirs in deserializeContent method
          deserializedItem.parent = deserializedCourse
          deserializedItem.items = deserializedItem.deserializeContent(project, deserializedItem.items, mapper)
          deserializedItem.lessons.forEach {
            it.parent = deserializedItem
            it.items = it.deserializeContent(project, it.taskList, mapper)
          }
        }

        is Lesson -> {
          // set parent to correctly obtain dirs in deserializeContent method
          deserializedItem.parent = deserializedCourse
          deserializedItem.items = deserializedItem.deserializeContent(project, deserializedItem.taskList, mapper)
        }
      }
    }

    if (needMigration) {
      project.invokeLater {
        // After migration, we save all YAMLs back to disk.
        // In theory, org.hyperskill.academy.learning.yaml.YamlLoader.loadItem() could be fired before the migrated YAMLs are saved,
        // and that could lead to incorrectly read YAML.
        // One of the dangerous places: the FileEditorManagerListener calls loadItem() to refresh editor notifications for
        // YAML files, and this happens right after the project is loaded.
        YamlFormatSynchronizer.saveAll(project)
      }
    }

    // we initialize course before setting description and remote info, as we have to set parent item
    // to obtain description/remote config file to set info from
    deserializedCourse.init(true)
    deserializedCourse.loadRemoteInfoRecursively(project)
    deserializedCourse.visitLessons { it.restoreCurrentTask(project) }
    // Both calls need the task of a framework lesson that is on disk, so they come after the remote info:
    // the framework storage refers to tasks by their ids and Hyperskill stages.
    // Lessons in sections are not checked for missing files.
    deserializedCourse.lessons.forEach { it.removeNonExistingTaskFiles(project) }
    deserializedCourse.addNonEditableFilesToCourse(project)

    if (deserializedCourse is HyperskillCourse && deserializedCourse.hyperskillProject == null) {
      deserializedCourse.reconnectHyperskillProject()
    }

    return deserializedCourse
  }

  /**
   * Makes the task whose files are on disk the current one of a framework lesson. The YAML doesn't say which task it is, so the
   * first one would be current. The learner's solutions are loaded later and select a stage too, but only when there is a
   * connection and an account. Without them, the plugin would show the first stage above the files of another one and save
   * these files as the first stage's solution.
   */
  private fun Lesson.restoreCurrentTask(project: Project) {
    if (this !is FrameworkLesson) return
    val frameworkLessonManager = FrameworkLessonManager.getInstance(project)
    if (frameworkLessonManager.findTaskAtStorageHead(this) != null) {
      frameworkLessonManager.syncCurrentTaskIndexFromStorage(this)
    }
  }

  /**
   * The tasks of the lesson whose files are in their task directories.
   *
   * All tasks of a framework lesson share one directory, which holds the files of one of them: the task the framework
   * storage HEAD points to. Without a HEAD, or with a HEAD that matches no task of the lesson, the task on disk is not
   * known and the result is empty: `currentTaskIndex` is no longer stored in the YAML and does not say it then.
   *
   * Call it after the course is initialized and its remote info is loaded: the storage refers to tasks by their ids and
   * Hyperskill stages.
   */
  private fun Lesson.tasksOnDisk(project: Project): List<Task> {
    if (this !is FrameworkLesson) return taskList
    return listOfNotNull(FrameworkLessonManager.getInstance(project).findTaskAtStorageHead(this))
  }

  /**
   * Makes the files listed with `editable: false` non-editable, in every lesson, sections included.
   *
   * In a framework lesson only the files of the task that is on disk are marked (see [tasksOnDisk]). When that task is
   * not known, nothing is marked here, and the navigation to the selected stage on project opening marks the files
   * (see `NavigationUtils.prepareFilesForTargetTask`).
   */
  private fun Course.addNonEditableFilesToCourse(project: Project) {
    val nonEditableFiles = mutableListOf<VirtualFile>()
    visitLessons { lesson ->
      for (task in lesson.tasksOnDisk(project)) {
        task.taskFiles.values.filter { !it.isEditable }.mapNotNullTo(nonEditableFiles) { it.getVirtualFile(project) }
      }
    }
    if (nonEditableFiles.isEmpty()) return

    project.invokeLater {
      runWriteAction {
        for (virtualFile in nonEditableFiles) {
          GeneratorUtils.addNonEditableFileToCourse(this, virtualFile)
        }
      }
    }
  }

  /**
   * If project was opened with a config file containing task file that doesn't have the corresponding dir,
   * we remove it from task object but keep in the config file.
   *
   * In a framework lesson only the task that is on disk is checked (see [tasksOnDisk]): the other tasks keep their files
   * in the framework storage, not in the directory.
   * When the task on disk is not known, no task of the lesson is checked. If a wrong task were checked, it would lose the
   * files that it has and the task on disk does not, here and, with the next save, in its config. An unchecked task
   * only keeps listing a file that may not be on disk.
   */
  private fun Lesson.removeNonExistingTaskFiles(project: Project) {
    for (task in tasksOnDisk(project)) {
      val taskDir = task.getDir(project.courseDir)
      if (taskDir == null) {
        // The task directory is not resolvable right now (VFS not refreshed yet, Gradle sync in flight, ...).
        // Dropping every task file here would make `YamlFormatSynchronizer.saveAll` persist an empty `files:` list,
        // turning a transient loading problem into permanent content loss, so keep the model as it is.
        LOG.warn("Task dir for `${task.name}` was not found, keeping its task files as is")
        continue
      }
      val invalidTaskFilesNames = task.taskFiles
        .filter { (name, _) -> taskDir.findFileByRelativePath(name) == null }.map { it.key }
      if (invalidTaskFilesNames.isNotEmpty()) {
        // Contrary to the doc above, these files no longer survive in the config file: any later `saveItem(task)`
        // rewrites `files:` from this truncated model. Log what disappeared so a report like GH-59 -- where a Gradle
        // sync removed the task modules and source files went missing -- can be diagnosed from the log alone.
        LOG.warn("Task files not found under `${taskDir.path}`, removing from task `${task.name}`: $invalidTaskFilesNames")
      }
      invalidTaskFilesNames.forEach { task.removeTaskFile(it) }
    }
  }

  fun Course.loadRemoteInfoRecursively(project: Project) {
    fun StudyItem.loadRemoteInfoSafe(project: Project) {
      try {
        loadRemoteInfo(project)
      }
      catch (e: RemoteYamlLoadingException) {
        LOG.warn(e)
      }
    }

    loadRemoteInfoSafe(project)
    sections.forEach { section -> section.loadRemoteInfoSafe(project) }

    // top-level and from sections
    visitLessons { lesson ->
      lesson.loadRemoteInfoSafe(project)
      lesson.taskList.forEach { task -> task.loadRemoteInfoSafe(project) }
    }
  }

  private fun HyperskillCourse.reconnectHyperskillProject() {
    LOG.info("Current project is disconnected from Hyperskill")
    val firstTask = getProjectLesson()?.taskList?.firstOrNull() ?: return
    val link = firstTask.feedbackLink ?: return
    val matchResult = HYPERSKILL_PROJECT_REGEX.matchEntire(link) ?: return
    val projectId = matchResult.groupValues[1].toInt()

    ApplicationManager.getApplication().executeOnPooledThread {
      HyperskillConnector.getInstance().getProject(projectId).let {
        when (it) {
          is Err -> return@executeOnPooledThread
          is Ok -> {
            hyperskillProject = it.value
            LOG.info("Current project successfully reconnected to Hyperskill")
          }
        }
      }

      HyperskillConnector.getInstance().getStages(projectId)?.let {
        stages = it
        LOG.info("Stages for disconnected Hyperskill project retrieved")
      }
    }
  }

  @Throws(RemoteYamlLoadingException::class)
  private fun StudyItem.loadRemoteInfo(project: Project) {
    try {
      val remoteConfigFile = remoteConfigFile(project)
      if (remoteConfigFile == null) {
        if (id > 0) {
          loadingError(
            EduCoreBundle.message("yaml.editor.invalid.format.config.file.not.found", configFileName, name)
          )
        }
        else return
      }

      loadRemoteInfo(remoteConfigFile)
    }
    catch (th: Throwable) {
      // Important: ProcessCanceledException must be propagated as-is in the IntelliJ Platform
      // and should never be wrapped. Wrapping it hides cancellation semantics and pollutes logs
      // with severe errors, like: RemoteYamlLoadingException: ProcessCanceledException.
      if (th is ProcessCanceledException) throw th
      throw RemoteYamlLoadingException(this, th)
    }
  }

  fun StudyItem.loadRemoteInfo(remoteConfigFile: VirtualFile) {
    val itemRemoteInfo = YamlDeserializer.deserializeRemoteItem(remoteConfigFile.name, VfsUtil.loadText(remoteConfigFile))
    if (itemRemoteInfo.id > 0 || itemRemoteInfo is HyperskillCourse) {
      getRemoteChangeApplierForItem(itemRemoteInfo).applyChanges(this, itemRemoteInfo)
    }
  }

  private fun showYamlVersionCompatibilityNotification(project: Project, courseYamlVersion: Int, currentYamlVersion: Int) {
    val title = EduCoreBundle.message("yaml.version.compatibility.title")
    val message = EduCoreBundle.message("yaml.version.compatibility.message", courseYamlVersion, currentYamlVersion)
    EduNotificationManager.showWarningNotification(project, title, message)
  }

  /**
   * Adds all edu values to ObjectMapper needed for YAML migration.
   * If a new migration step is implemented, add here all the edu values necessary for that migration step to work.
   */
  private fun ObjectMapper.setupForMigration(project: Project) {
    setEduValue(ADDITIONAL_FILES_COLLECTOR_MAPPER_KEY) { courseType, environment, languageId ->
      val language = Language.findLanguageByID(languageId)
      if (language == null) {
        LOG.warn("Failed to find language with ID $languageId during course YAML migration: collect additional files")
        return@setEduValue emptyList()
      }
      val configurator = findConfigurator(courseType, environment, language)

      if (configurator == null) {
        LOG.warn("Failed to find EduConfigurator during course YAML migration: courseType=$courseType environment=$environment languageId=$languageId")
        return@setEduValue emptyList()
      }

      return@setEduValue collectAdditionalFiles(configurator, project, saveDocuments = false, detectTaskFoldersByContents = true)
    }
  }
}