// Runs the sandbox IntelliJ IDEA of `runIdea` as a headless inspector for the dead-code analysis.
// Used by dead_code.py; see documentation/DeadCodeAnalysis.md.
//
//   ./gradlew -PenvironmentName=261 -I scripts/dead-code/inspect.init.gradle.kts \
//     -PdeadCode.devkit=<DevKit plugin dir> :intellij-plugin:runIdea --args="inspect <project> <profile> <out> -v1"
//
// Properties:
//   deadCode.devkit  Plugin DevKit directory (the one holding lib/devkit.jar), built for the runner's platform.
//                    DevKit resolves plugin.xml references, so registered classes count as used.
//   deadCode.heap    -Xmx of the IDE, 16g by default.

import java.io.File

val deadCodeDevkit: String? = gradle.startParameter.projectProperties["deadCode.devkit"]
val deadCodeHeap: String = gradle.startParameter.projectProperties["deadCode.heap"] ?: "16g"

/**
 * Added after the IntelliJ Platform Gradle Plugin's argument providers, so its `-Dplugin.path` wins over theirs
 * (Gradle keeps the last value of a system property). DevKit is appended to the path they set, which loads, for example,
 * the Go plugin.
 */
class DeadCodeJvmArguments(
  private val task: JavaExec,
  private val devkit: String?,
  private val heap: String,
) : CommandLineArgumentProvider {
  override fun asArguments(): Iterable<String> {
    val prefix = "-Dplugin.path="
    val others = task.jvmArgumentProviders.filter { it !== this }.flatMap { it.asArguments() } + task.jvmArgs.orEmpty()
    // Keep the plugins the build already loads this way (for example the Go plugin) and add DevKit
    val pluginPath = others.lastOrNull { it.startsWith(prefix) }?.removePrefix(prefix)
    val paths = listOfNotNull(pluginPath, devkit)
      .flatMap { it.split(File.pathSeparatorChar, ',') }
      .filter { it.isNotBlank() }
    // external.system.link.unlinked.projects: link and import the Gradle project of the opened directory, no prompt.
    // ide.inspect.activity.based.inspections.enabled: `inspect` waits for imports and indexing, as `warmup` does,
    // before it checks the project. Without it, `inspect` starts while the reopened project applies its cached Gradle
    // model and indexes the changes: the first index access throws IndexNotReadyException, the IDE drops it without a
    // word, and only .descriptions.xml is written.
    val result = mutableListOf(
      "-Xmx$heap",
      "-Dexternal.system.link.unlinked.projects=all",
      "-Dide.inspect.activity.based.inspections.enabled=true",
    )
    if (paths.isNotEmpty()) result += prefix + paths.joinToString(File.pathSeparator)
    return result
  }
}

gradle.projectsEvaluated {
  val project = rootProject.findProject(":intellij-plugin") ?: return@projectsEvaluated
  project.tasks.named("runIdea", JavaExec::class.java) {
    // intellij-plugin/build.gradle.kts adds -Xmx2g to jvmArgs, which come after every provider and would win
    jvmArgs = jvmArgs.orEmpty().filterNot { it.startsWith("-Xmx") }
    jvmArgumentProviders.add(DeadCodeJvmArguments(this, deadCodeDevkit, deadCodeHeap))
  }
}
