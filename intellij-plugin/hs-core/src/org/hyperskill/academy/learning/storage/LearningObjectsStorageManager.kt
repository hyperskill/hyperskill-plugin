package org.hyperskill.academy.learning.storage

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.util.concurrency.AppExecutorUtil
import org.hyperskill.academy.learning.EduTestAware
import org.hyperskill.academy.learning.course
import org.hyperskill.academy.learning.courseFormat.*
import org.hyperskill.academy.learning.courseFormat.ext.visitEduFiles
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.learning.isLight
import org.hyperskill.academy.learning.isUnitTestMode
import org.hyperskill.academy.learning.yaml.format.student.TakeFromStorageBinaryContents
import org.hyperskill.academy.learning.yaml.format.student.TakeFromStorageTextualContents
import org.jetbrains.annotations.TestOnly
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

@Service(Service.Level.PROJECT)
class LearningObjectsStorageManager(private val project: Project) : DumbAware, Disposable, EduTestAware {

  /**
   * This is the project level storage used to store all the edu files contents and other data that should be persistent.
   */
  private val learningObjectsStorage: LearningObjectsStorage = createLearningObjectStorage()

  /**
   * Contents are written to the storage on this executor, off the calling thread. Tests write them in place,
   * so that a save is complete when it returns.
   */
  @Volatile
  private var persistenceExecutor: Executor = defaultPersistenceExecutor()

  /**
   * The last persistence started for each path in the storage, until it ends.
   * A new persistence of a path starts only after the previous one ends,
   * so the storage always ends up with the latest contents, whichever write would have been faster.
   */
  private val persistence = ConcurrentHashMap<String, CompletableFuture<Unit>>()

  val writeTextInYaml: Boolean get() = learningObjectsStorage.writeTextInYaml

  /**
   * Starts writing the contents of the file to the storage, unless they are there already.
   * Returns the persistence of the file that has not ended yet, or `null` if there is none.
   */
  private fun EduFile.persist(storage: LearningObjectsStorage): CompletableFuture<Unit>? {
    when (val currentContents = contents) {
      is ContentsFromLearningObjectsStorage -> {
        return null
      }

      TakeFromStorageBinaryContents -> {
        contents = BinaryContentsFromLearningObjectsStorage(storage, pathInStorage)
        return null
      }

      TakeFromStorageTextualContents -> {
        contents = TextualContentsFromLearningObjectsStorage(storage, pathInStorage)
        return null
      }

      else -> {
        // These very contents are being persisted already: wait for that instead of writing them once more
        if (currentContents.unwrapDiagnostics != null) return persistence[pathInStorage]

        val path = pathInStorage
        val contentsWithDiagnostics = wrapWithDiagnostics(currentContents, path)
        // this will allow logging all accesses to the contents while it is being persisted
        contents = contentsWithDiagnostics

        val future = CompletableFuture<Unit>()
        val previous = persistence.put(path, future)
        (previous ?: CompletableFuture.completedFuture(Unit)).whenComplete { _, _ ->
          val write = Runnable {
            try {
              writeToStorage(storage, path, currentContents, contentsWithDiagnostics)
            }
            finally {
              persistence.remove(path, future)
              future.complete(Unit)
            }
          }
          try {
            persistenceExecutor.execute(write)
          }
          catch (_: RejectedExecutionException) {
            // The application is shutting down: write in place rather than lose the contents
            write.run()
          }
        }
        return future
      }
    }
  }

  private fun EduFile.writeToStorage(
    storage: LearningObjectsStorage,
    path: String,
    initialContents: FileContents,
    contentsWithDiagnostics: FileContents
  ) {
    val persistedContents = try {
      initialContents.persist(storage, path)
    }
    catch (e: Exception) {
      LOG.error("Exception during persisting contents for EduFile $path", e)
      initialContents
    }

    if (setContentsIfEquals(contentsWithDiagnostics, persistedContents)) return

    // The contents changed while they were being written
    val currentContents = contents
    val logMessage =
      "Contents of a file changed while the file was being persisted: $path from ${initialContents.debugString()} to ${currentContents.debugString()}"
    when {
      // The save that followed the change is writing the new contents after these: nothing is lost
      currentContents.unwrapDiagnostics != null -> LOG.info(logMessage)
      // The same contents do not lead to unexpected behavior
      isSameContents(initialContents, currentContents) -> LOG.warn(logMessage)
      else -> LOG.error(logMessage)
    }
  }

  private fun FileContents.persist(storage: LearningObjectsStorage, path: String): FileContents {
    return when (this) {
      is BinaryContents -> {
        storage.store(path, bytes)
        BinaryContentsFromLearningObjectsStorage(storage, path)
      }

      is TextualContents -> {
        storage.store(path, text)
        TextualContentsFromLearningObjectsStorage(storage, path)
      }

      is UndeterminedContents -> {
        storage.store(path, textualRepresentation)
        UndeterminedContentsFromLearningObjectsStorage(storage, path)
      }
    }
  }

  fun persistAllEduFiles(course: Course) {
    if (project.course == null) return

    course.visitEduFiles { eduFile ->
      eduFile.persist(learningObjectsStorage)
    }
  }

  fun persistTaskEduFiles(task: Task) {
    if (project.course == null) return

    for (taskFile in task.taskFiles.values) {
      taskFile.persist(learningObjectsStorage)
    }
  }

  fun persistCourseAdditionalFiles(course: Course) {
    if (project.course == null) return

    for (additionalFile in course.additionalFiles) {
      additionalFile.persist(learningObjectsStorage)
    }
  }

  /**
   * Completes when the contents of [files] that are being written to the storage now are there.
   * Returns `null` if none of them is being written.
   * It does not block: a config listing the files is written when it completes.
   */
  fun persistenceOf(files: Collection<EduFile>): CompletableFuture<*>? {
    val pending = files.mapNotNullTo(mutableSetOf()) { file -> persistence[file.pathInStorage]?.takeIf { !it.isDone } }
    if (pending.isEmpty()) return null
    return CompletableFuture.allOf(*pending.toTypedArray())
  }

  /**
   * Waits up to [timeoutMs] for every persistence started so far to end.
   */
  private fun waitForPersistence(timeoutMs: Long) {
    val pending = persistence.values.toList()
    if (pending.isEmpty()) return
    try {
      CompletableFuture.allOf(*pending.toTypedArray()).get(timeoutMs, TimeUnit.MILLISECONDS)
    }
    catch (_: TimeoutException) {
      LOG.warn("${pending.count { !it.isDone }} file contents were not written to the storage in $timeoutMs ms")
    }
  }

  @TestOnly
  fun setPersistenceExecutor(executor: Executor) {
    persistenceExecutor = executor
  }

  /**
   * Takes the learning objects storage type from the project settings, or, if nothing is configured,
   * updates settings so that they have the default storage type taken from the Registry.
   */
  private fun createLearningObjectStorage(): LearningObjectsStorage {
    val propertiesComponent = PropertiesComponent.getInstance(project)
    val storageValue = propertiesComponent.getValue(PROPERTIES_KEY)

    val storage = createStorageByType(LearningObjectStorageType.safeValueOf(storageValue), project)

    if (storage != null) {
      return storage
    }

    @Suppress("TestOnlyProblems")
    val defaultStorageType = if (isUnitTestMode && project.isLight || project.isDefault) {
      LearningObjectStorageType.InMemory
    }
    else {
      getDefaultLearningObjectsStorageType()
    }
    propertiesComponent.setValue(PROPERTIES_KEY, defaultStorageType.toString())
    return createStorageByType(defaultStorageType, project) ?: YamlLearningObjectsStorage()
  }

  private fun createStorageByType(type: LearningObjectStorageType?, project: Project): LearningObjectsStorage? = when (type) {
    LearningObjectStorageType.YAML -> YamlLearningObjectsStorage()
    LearningObjectStorageType.InMemory -> InMemoryLearningObjectsStorage()
    LearningObjectStorageType.SQLite -> SQLiteLearningObjectsStorage.openOrCreateDB(project)
    else -> null
  }

  private fun isSameContents(c1: FileContents, c2: FileContents): Boolean {
    return when {
      c1 is TextualContents && c2 is TextualContents -> c1.text == c2.text
      c1 is BinaryContents && c2 is BinaryContents -> c1.bytes.contentEquals(c2.bytes)
      // A save turns undetermined contents into textual or binary ones with the same data, possibly while they are being written
      c1 is UndeterminedContents || c2 is UndeterminedContents -> c1.textualRepresentation == c2.textualRepresentation
      else -> false
    }
  }

  override fun dispose() {
    // The storage must outlive the writes to it: a project closed right after a save would lose those contents.
    // That is why the storage is not registered as a child disposable, which would be disposed before this one.
    waitForPersistence(DISPOSE_TIMEOUT_MS)
    Disposer.dispose(learningObjectsStorage)
  }

  @TestOnly
  override fun cleanUpState() {
    (learningObjectsStorage as? InMemoryLearningObjectsStorage)?.clear()

    persistence.clear()
    persistenceExecutor = defaultPersistenceExecutor()
  }

  companion object {
    private val LOG = logger<LearningObjectsStorageManager>()

    private const val DISPOSE_TIMEOUT_MS = 10_000L

    private fun defaultPersistenceExecutor(): Executor =
      if (isUnitTestMode) Executor { it.run() } else AppExecutorUtil.getAppExecutorService()

    fun getInstance(project: Project): LearningObjectsStorageManager = project.service()

    private const val PROPERTIES_KEY = "Hyperskill.LearningObjectsStorageType"
  }
}

fun Task.persistEduFiles(project: Project) {
  LearningObjectsStorageManager.getInstance(project).persistTaskEduFiles(this)
}

fun Course.persistAdditionalFiles(project: Project) {
  LearningObjectsStorageManager.getInstance(project).persistCourseAdditionalFiles(this)
}

val EduFile.pathInStorage: String
  get() = if (this is TaskFile) {
    task.pathInCourse + "/"
  }
          else {
    ""
  } + name

fun FileContents.debugString(): String {
  var depth = 0
  var actualContents = this
  while (true) {
    val unwrappedContents = actualContents.unwrapDiagnostics
    if (unwrappedContents == null) break
    depth += 1
    actualContents = unwrappedContents
  }

  val (size, hash) = when (actualContents) {
    is BinaryContents -> actualContents.bytes.size to actualContents.bytes.hashCode()
    is TextualContents -> actualContents.text.length to actualContents.text.hashCode()
    is UndeterminedContents -> actualContents.textualRepresentation.length to actualContents.textualRepresentation.hashCode()
  }
  val hashHex = String.format("%08x", hash)

  val classSimpleName = actualContents::class.java.simpleName
  val className = if (classSimpleName == "") actualContents::class.java.name else classSimpleName

  return "${"[".repeat(depth)}$className(size=$size hash=$hashHex)${"]".repeat(depth)}"
}