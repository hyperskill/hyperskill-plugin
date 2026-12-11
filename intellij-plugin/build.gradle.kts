import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType.*
import org.jetbrains.intellij.platform.gradle.extensions.IntelliJPlatformTestingExtension
import org.jetbrains.intellij.platform.gradle.tasks.PrepareSandboxTask
import org.jetbrains.intellij.platform.gradle.tasks.RunIdeTask
import org.jetbrains.intellij.platform.gradle.tasks.VerifyPluginTask
import org.jetbrains.intellij.platform.gradle.utils.extensionProvider

plugins {
  id("intellij-plugin-common-conventions")
  id("org.jetbrains.intellij.platform")
}

repositories {
  intellijPlatform {
    defaultRepositories()
    jetbrainsRuntime()
  }
}

version = "$pluginVersion-$platformVersion"

intellijPlatform {
  projectName = "HyperskillAcademy"
  pluginConfiguration {
    id = "org.hyperskill.academy"
    name = "Hyperskill Academy"
    version = "$pluginVersion-$platformVersion"
    changeNotes = provider { file("changes.html").readText() }
    description = provider { file("description.html").readText() }

    ideaVersion {
      sinceBuild = prop("customSinceBuild")
      // If customUntilBuild is "*", don't set untilBuild (allows all future versions)
      prop("customUntilBuild").takeIf { it != "*" }?.let { untilBuild = it }
    }

    vendor {
      name = "JetBrains"
    }
  }
  instrumentCode = false
  buildSearchableOptions = prop("enableBuildSearchableOptions").toBoolean()

  pluginVerification {
    // Fail only on genuinely broken structure / hard compatibility breaks.
    //
    // Excluded on purpose (reported in the report but non-failing):
    //  - INTERNAL_API_USAGES / EXPERIMENTAL / DEPRECATED / SCHEDULED_FOR_REMOVAL:
    //    informational; JetBrains Marketplace treats them the same way.
    //  - MISSING_DEPENDENCIES: this is a multi-IDE plugin. IDE-specific content
    //    modules (hs-Cpp:CLion-Classic -> com.intellij.cidr.lang,
    //    hs-CSharp -> com.intellij.modules.rider / intellij.rider /
    //    com.intellij.resharper.unity) intentionally declare deps that don't exist
    //    in IDEA Ultimate. Such modules are simply not loaded there; the plugin
    //    still loads and is reported Compatible.
    failureLevel = listOf(
      VerifyPluginTask.FailureLevel.COMPATIBILITY_PROBLEMS,
      VerifyPluginTask.FailureLevel.NON_EXTENDABLE_API_USAGES,
      VerifyPluginTask.FailureLevel.OVERRIDE_ONLY_API_USAGES,
      VerifyPluginTask.FailureLevel.INVALID_PLUGIN,
    )
    ides {
      intellijIde(ideaVersion)
    }
  }

  publishing {
    token = providers.environmentVariable("JB_MARKETPLACE_TOKEN")
    channels = listOf(providers.environmentVariable("JB_MARKETPLACE_CHANNEL").getOrElse("dev"))
    hidden = false
  }

  // Enable IDE caching for plugin verification
  // Cache path is configured via org.jetbrains.intellij.platform.intellijPlatformCache in gradle.properties
  caching {
    ides {
      enabled = true
    }
  }
}

dependencies {
  // hs-core is the plugin core - its code and resources are included in the main plugin JAR
  // (not as a separate module). This is intentional: hs-core.xml is included via XInclude in plugin.xml
  implementation(project("hs-core"))

  // Include hs-core tests in the main plugin tests
  // hs-core uses base plugin which doesn't provide test infrastructure,
  // so we run hs-core tests via the main plugin which has proper test setup
  testImplementation(project("hs-core", "testOutput"))

  intellijPlatform {
    intellijIde(baseVersion)
    // hs-core tests are compiled in this module. Since 2026.2 these APIs are
    // no longer part of the IDE's core classpath, so their modules must be
    // repeated here instead of relying on hs-core's non-transitive platform dependencies.
    bundledModulesSince(
      baseVersion, 262,
      "intellij.platform.smRunner",
      "intellij.platform.testRunner",
      "intellij.platform.ui.jcef",
      "intellij.libraries.jcef",
      "intellij.platform.sqlite",
    )
    intellijPlugins(platformPluginsExtractedFromCore)
    testBundledModulesSince(baseVersion, 263, "intellij.libraries.teamcity.service.messages")

    pluginModule(implementation(project("hs-jvm-core")))
    pluginModule(implementation(project("hs-Java")))
    pluginModule(implementation(project("hs-Kotlin")))
    pluginModule(implementation(project("hs-Python")))
    pluginModule(implementation(project("hs-Scala")))
    pluginModule(implementation(project("hs-JavaScript")))
    pluginModule(implementation(project("hs-Rust")))
    pluginModule(implementation(project("hs-Cpp")))
    pluginModule(implementation(project("hs-Cpp:CLion-Classic")))
    pluginModule(implementation(project("hs-Cpp:CLion-Nova")))
    pluginModule(implementation(project("hs-Go")))
    pluginModule(implementation(project("hs-Php")))
    pluginModule(implementation(project("hs-Shell")))
    pluginModule(implementation(project("hs-CSharp")))
    pluginModule(implementation(project("hs-sql")))
    pluginModule(implementation(project("hs-sql:hs-sql-jvm")))
    pluginModule(implementation(project("hs-features:ai-debugger-core")))
    pluginModule(implementation(project("hs-features:ai-debugger-java")))
    pluginModule(implementation(project("hs-features:ai-debugger-jvm")))
    pluginModule(implementation(project("hs-features:ai-debugger-kotlin")))
    pluginModule(implementation(project("hs-features:hs-github")))
    // hs-remote-env is excluded - doesn't compile with 2025.2+
    pluginModule(implementation(project("hs-localization")))

    testIntellijPlatformFramework(project)
    testIntellijPlugins(commonTestPlugins)
  }

  // Test dependencies from hs-core (needed for running hs-core tests via main plugin)
  testImplementationWithoutKotlin(libs.mockwebserver)
  testImplementationWithoutKotlin(libs.mockk)
  // hs-core tests use Jackson directly. hs-core ships it as an `implementation` dependency, which isn't visible here,
  // and since 2026.3 the IDE's own Jackson is no longer part of the core classpath either
  testImplementationWithoutKotlin(libs.jackson.dataformat.yaml)
}

// Include hs-core test sources in the main plugin test source set
// This allows running hs-core tests via :intellij-plugin:test
java {
  sourceSets {
    test {
      java.srcDirs(
        project("hs-core").file("testSrc"),
        project("hs-core").file("branches/$environmentName/testSrc")
      )
      resources.srcDirs(
        project("hs-core").file("testResources"),
        project("hs-core").file("branches/$environmentName/testResources")
      )
    }
  }
}

// End-to-end UI tests: the built plugin in a real IDE, driven by IDE Starter and Driver (documentation/UiTests.md).
// The platform plugin creates the `testUi` source set with `src/testUi/kotlin`, which the main `src` root would compile
// into the plugin, so the tests live in their own top-level directories
sourceSets.named("testUi") {
  java.setSrcDirs(listOf("testUi"))
  resources.setSrcDirs(listOf("testUiResources"))
}
kotlin.sourceSets.named("testUi") {
  kotlin.setSrcDirs(listOf("testUi"))
}

dependencies {
  // The tests run in their own JVM, not in the IDE, so they get the Kotlin libraries they use themselves
  "testUiImplementation"(libs.kotlinx.serialization)
  // Starter brings the JUnit Platform and the Vintage engine, but neither the Jupiter engine nor JUnit 4 Vintage needs
  "testUiRuntimeOnly"("org.junit.jupiter:junit-jupiter-engine")
  "testUiRuntimeOnly"(libs.junit)
}

val ideToPlugins = mapOf(
  // Since 2024.2 Python Community plugin is available in paid products (like IU) together with Python Pro as its base dependency.
  // Actually, Python Community contains all necessary code that we need.
  // Python Pro plugin is added here on 2024.2 just to have the most common setup from user POV (i.e. Python Community + Python Pro)
  IntellijIdeaUltimate to listOfNotNull(
    scalaPlugin,
    rustPlugin,
    pythonProPlugin,
    pythonCommunityPlugin,
    goPlugin,
    phpPlugin
  ),
  CLion to listOf(rustPlugin),
  AndroidStudio to listOf(pythonCommunityPlugin),
  GoLand to listOf(pythonCommunityPlugin),
  RustRover to listOf(pythonCommunityPlugin)
)

tasks {
  val projectName = project.extensionProvider.flatMap { it.projectName }

  // Configure test task to run from hs-core directory
  // This is needed because hs-core tests use relative path "testData/" for test resources
  test {
    workingDir = project("hs-core").projectDir
    systemProperty("idea.home.path", intellijPlatform.platformPath.toString())
    // In unit test mode the Rust plugin uses `TestCargoProjectsServiceImpl` from its own test sources, which isn't shipped.
    // On 2025.2 it is requested on every document change (`RsGeneratedSourcesWritingAccessProvider`), failing most tests.
    // No test here needs Rust, and hs-Rust tests are disabled for the same reason
    systemProperty("idea.suppressed.plugins.id", "com.jetbrains.rust")
  }

  // UI tests, run only on request: `./gradlew :intellij-plugin:testUi` (documentation/UiTests.md)
  named<org.jetbrains.intellij.platform.gradle.tasks.TestIdeUiTask>("testUi") {
    // The IDE the tests start is the one this build compiles against, as the platform plugin extracted it,
    // with the JetBrains Runtime the plugin resolved for it.
    // `-PuiTestIdeHome=<installed IDE>` starts an installed IDE of the same platform instead, such as DataGrip,
    // which has no Maven artifact the platform plugin could extract. Its own `jbr` is used when it has one
    val installedIdeHome = providers.gradleProperty("uiTestIdeHome").orNull?.let { file(it) }
    systemProperty("ui.test.ide.home", (installedIdeHome ?: intellijPlatform.platformPath.toFile()).absolutePath)
    val jbr = runtimeDirectory
    val installedJbr = installedIdeHome?.resolve("jbr")?.takeIf { it.isDirectory }
    jvmArgumentProviders.add(CommandLineArgumentProvider {
      listOf("-Dui.test.jbr=${(installedJbr ?: jbr.get().asFile).absolutePath}")
    })
    systemProperty("ui.test.work.dir", layout.buildDirectory.dir("ui-tests").get().asFile.absolutePath)
    // Starter reports to Allure, whose results would go to the module's directory
    systemProperty("allure.results.directory", layout.buildDirectory.dir("ui-tests/allure-results").get().asFile.absolutePath)
    // Screenshots show the whole screen, not only the IDE: `-PuiTestScreenshots=true` where the screen has nothing else
    systemProperty("ui.test.screenshots", providers.gradleProperty("uiTestScreenshots").getOrElse("false"))
    // Starter's JUnit extensions register themselves through the service loader
    systemProperty("junit.jupiter.extensions.autodetection.enabled", "true")
    testLogging {
      events("started", "passed", "failed", "skipped")
      showStandardStreams = true
      exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
    // Every run starts the IDE anew, there is nothing to be up to date with
    outputs.upToDateWhen { false }
  }

  // Copy hs-core.xml and Hyperskill.xml to main plugin JAR for XInclude resolution.
  // These files are in hs-core module but need to be in the main JAR because
  // XInclude is resolved when loading plugin.xml, before other JARs are added to classpath.
  processResources {
    from(project("hs-core").file("resources/META-INF")) {
      include("hs-core.xml", "Hyperskill.xml")
      into("META-INF")
    }
  }

  composedJar {
    archiveBaseName.convention(projectName)
  }

  withType<PrepareSandboxTask> {
    doLast {
      val kotlinJarRe = """kotlin-(stdlib|reflect|runtime).*\.jar""".toRegex()
      val libraryDir = destinationDir.resolve("${projectName.get()}/lib")
      val kotlinStdlibJars = libraryDir.listFiles().orEmpty().filter { kotlinJarRe.matches(it.name) }
      check(kotlinStdlibJars.isEmpty()) {
        "Plugin shouldn't contain kotlin stdlib jars. Found:\n" + kotlinStdlibJars.joinToString(separator = ",\n") { it.absolutePath }
      }
    }
  }

  withType<RunIdeTask> {
    // Disable auto plugin reloading. See `com.intellij.ide.plugins.DynamicPluginVfsListener`
    // To enable dynamic reloading, change value to `true` and disable `EduDynamicPluginListener`
    autoReload = false
    jvmArgs("-Xmx2g")
    jvmArgs("-Dide.experimental.ui=true")
    jvmArgs("-Didea.kotlin.plugin.use.k2=true")

    // Uncomment to show localized messages
    // jvmArgs("-Didea.l10n=true")

    // Uncomment to enable memory dump creation if plugin cannot be unloaded by the platform
    // jvmArgs("-Dide.plugins.snapshot.on.unload.fail=true")

    // Uncomment to enable FUS testing mode
    // jvmArgs("-Dfus.internal.test.mode=true")
  }

  buildPlugin {
    dependsOn(":hs-edu-format:jar")
    dependsOn(":hs-edu-format:sourcesJar")
    dependsOn(":hs-framework-storage:jar")
    dependsOn(":hs-framework-storage:sourcesJar")
    dependsOn(*subprojects.mapNotNull { it.tasks.findByName(VERIFY_CLASSES_TASK_NAME) }.toTypedArray())
    doLast {
      copyFormatJars()
    }
  }

  intellijPlatformTesting {
    // Generates event scheme for Hyperskill Academy plugin FUS events to `build/eventScheme.json`
    runIde.register("buildEventsScheme") {
      task {
        args("buildEventsScheme", "--outputFile=${buildDir()}/eventScheme.json", "--pluginId=org.hyperskill.academy")
        // Force headless mode to be able to run command on CI
        systemProperty("java.awt.headless", "true")
        // `IDEA_BUILD_NUMBER` variable is used by `buildEventsScheme` task to write `buildNumber` to output json.
        // It will be used by TeamCity automation to set minimal IDE version for new events
        environment("IDEA_BUILD_NUMBER", "252")
      }
    }

    runIde.register("runInSplitMode") {
      splitMode = true

      // Specify custom sandbox directory to have a stable path to log file
      sandboxDirectory = intellijPlatform.sandboxContainer.dir("split-mode-sandbox-$environmentName")

      plugins {
        val type = baseVersion.toTypeWithVersion().type
        val pluginsList = idePlugins(type)
        val latestPlugins = pluginsList.filter { it.endsWith(":latest") }.map { it.removeSuffix(":latest") }
        val explicitPlugins = pluginsList.filter { !it.endsWith(":latest") }

        if (latestPlugins.isNotEmpty()) {
          compatiblePlugins(latestPlugins)
        }
        plugins(explicitPlugins)
      }
    }

    customRunIdeTask(IntellijIdeaUltimate, ideaVersion, baseTaskName = "Idea")
    customRunIdeTask(CLion, clionVersion) {
      setClionSystemProperties(withRadler = false)
    }
    customRunIdeTask(CLion, clionVersion, baseTaskName = "CLion-Nova") {
      setClionSystemProperties(withRadler = true)
    }
    customRunIdeTask(PyCharmCommunity, pycharmVersion, baseTaskName = "PyCharm")
    customRunIdeTask(WebStorm)
    customRunIdeTask(GoLand)
    customRunIdeTask(PhpStorm)
    customRunIdeTask(RustRover)
    customRunIdeTask(DataSpell)
    // DataGrip has no Maven artifact, only an installer, so it runs from a local installation (`dataGripPath`)
    customRunIdeTask(DataGrip)
    customRunIdeTask(Rider, riderVersion)
  }
}

fun idePlugins(type: IntelliJPlatformType): List<String> {
  return ideToPlugins[type].orEmpty() + psiViewerPlugin
}

/**
 * Creates `run$[baseTaskName]` Gradle task to run IDE of given [type]
 * via `runIde` task with plugins according to [ideToPlugins] map
 */
fun IntelliJPlatformTestingExtension.customRunIdeTask(
  type: IntelliJPlatformType,
  versionWithCode: String? = null,
  baseTaskName: String = type.name,
  configureRunIdeTask: RunIdeTask.() -> Unit = {},
) {
  runIde.register("run$baseTaskName") {
    useInstaller = false

    if (versionWithCode != null) {
      val version = versionWithCode.toTypeWithVersion().version

      this.type = type
      this.version = version
    }
    else {
      val pathProperty = baseTaskName.replaceFirstChar { it.lowercaseChar() } + "Path"
      // Avoid throwing exception during property calculation.
      // Some IDE tooling (for example, Package Search plugin) may try to calculate properties during `Sync` phase for all tasks.
      // In our case, some `run*` task may not have `pathProperty` in your `gradle.properties`,
      // and as a result, the `Sync` tool window will show you the error thrown by `prop` function.
      //
      // The following solution just moves throwing the corresponding error to task execution,
      // i.e., only when a task is actually invoked
      if (hasProp(pathProperty)) {
        localPath.convention(layout.dir(provider { file(prop(pathProperty)) }))
      }
      else {
        task {
          doFirst {
            throw GradleException("Property `$pathProperty` is not defined in gradle.properties")
          }
        }
      }
    }

    // Specify custom sandbox directory to have a stable path to log file
    sandboxDirectory = intellijPlatform.sandboxContainer.dir("${baseTaskName.lowercase()}-sandbox-$environmentName")

    task(configureRunIdeTask)

    plugins {
      // Use compatiblePlugins for :latest, regular plugins for explicit versions
      val pluginsList = idePlugins(type)
      val latestPlugins = pluginsList.filter { it.endsWith(":latest") }.map { it.removeSuffix(":latest") }
      val explicitPlugins = pluginsList.filter { !it.endsWith(":latest") }

      if (latestPlugins.isNotEmpty()) {
        compatiblePlugins(latestPlugins)
      }
      plugins(explicitPlugins)

      // Load pre-built plugin ZIP instead of building from source if localPluginPath is set
      if (hasProp("localPluginPath")) {
        localPlugin(file(prop("localPluginPath")))
      }
    }
  }
}

fun buildDir(): String {
  return project.layout.buildDirectory.get().asFile.absolutePath
}

fun copyFormatJars() {
  copy {
    from("../hs-edu-format/build/libs/")
    from("../hs-framework-storage/build/libs/")
    into("build/distributions")
    include("*.jar")
  }
}
