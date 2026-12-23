package org.hyperskill.academy.uitest

import com.intellij.ide.starter.di.di
import com.intellij.ide.starter.driver.engine.BackgroundRun
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import com.intellij.ide.starter.ide.IDEStartConfig
import com.intellij.ide.starter.ide.IdeDownloader
import com.intellij.ide.starter.ide.IdeInstaller
import com.intellij.ide.starter.ide.InstalledIde
import com.intellij.ide.starter.ide.installer.IdeInstallerFactory
import com.intellij.ide.starter.models.IdeInfo
import com.intellij.ide.starter.models.TestCase
import com.intellij.ide.starter.models.VMOptions
import com.intellij.ide.starter.path.GlobalPaths
import com.intellij.ide.starter.project.NoProject
import com.intellij.ide.starter.runner.Starter
import com.intellij.ide.starter.utils.JvmUtils
import com.intellij.tools.ide.starter.product.datagrip.DataGrip
import com.intellij.tools.ide.starter.product.idea.ultimate.IdeaUltimate
import com.intellij.util.system.LowLevelLocalMachineAccess
import com.intellij.util.system.OS
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.kodein.di.DI
import org.kodein.di.bindSingleton
import java.io.File
import java.nio.file.Path
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.TreeMap
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteRecursively
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

/**
 * Starts the IDE under test: the IDE this build compiles against, with the plugin built by `buildPlugin`, a fresh
 * config logged in to the [HyperskillMockServer] and, when the build passes it, the JaCoCo agent.
 *
 * The values come from the `testUi` task, see `intellij-plugin/build.gradle.kts`.
 */
object UiTestIde {
  private val ideHome: Path = Path(property("ui.test.ide.home"))
  private val jbr: Path = Path(property("ui.test.jbr"))
  private val pluginArchive: Path = Path(property("path.to.build.plugin"))
  val workDir: Path = Path(property("ui.test.work.dir"))

  /** Set by `scripts/coverage.init.gradle.kts`: the agent jar and where its data goes */
  private val coverageAgent: String? = System.getProperty("ui.test.coverage.agent")
  private val coverageDir: String? = System.getProperty("ui.test.coverage.dir")

  /** The IDE sees the agents of this machine: without it, the plugin asks which of them may answer, and a test would use one of them */
  private val preparedReplies = mapOf("hyperskill.assistant.backend" to "[auto|antigravity|claude|codex|copilot|prepared*]")

  init {
    di = DI {
      extend(di)
      // Starter keeps its test directories and caches in the checkout's `out/` by default
      bindSingleton<GlobalPaths>(overrides = true) { object : GlobalPaths(workDir.resolve("starter")) {} }
      // and downloads or copies an installed IDE. The IDE the build extracted is started where it is instead
      bindSingleton<IdeInstallerFactory>(overrides = true) {
        object : IdeInstallerFactory() {
          override fun createInstaller(ideInfo: IdeInfo, downloader: IdeDownloader): IdeInstaller =
            LocalIdeInstaller(ideHome, jbr, workDir.resolve("ide"))
        }
      }
    }
  }

  /**
   * The IDE as Starter knows it. Starter checks that it is the product the IDE's `product-info.json` names, and an
   * installed IDE given with `-PuiTestIdeHome` may be another product than IntelliJ IDEA
   */
  private val ideInfo: IdeInfo by lazy {
    val productCode = Json.parseToJsonElement(ideHome.resolve("product-info.json").readText()).jsonObject
      .getValue("productCode").jsonPrimitive.content
    when (productCode) {
      IdeInfo.DataGrip.productCode -> IdeInfo.DataGrip
      else -> IdeInfo.IdeaUltimate
    }
  }

  val isDataGrip: Boolean get() = ideInfo.productCode == IdeInfo.DataGrip.productCode

  /**
   * The archives of 2026.2 and 2026.3 that the build extracts come without the files of the embedded browser. An installed IDE has
   * them, and in the older versions they are a part of the runtime
   */
  val hasEmbeddedBrowser: Boolean
    get() {
      val browserPlugin = ideHome.resolve("plugins/jcef-plugin")
      return !browserPlugin.exists() || browserPlugin.resolve("jcef").exists()
    }

  fun projectsDir(testName: String): Path = workDir.resolve("projects").resolve(testName).createDirectories()

  /**
   * @param registry values of registry keys, as they are written in the descriptor of the plugin
   * @param isLoggedIn whether the IDE has an account. Without one, the plugin opens the course dialog when the IDE has started
   */
  @OptIn(ExperimentalPathApi::class)
  fun start(
    testName: String,
    hyperskillUrl: String,
    registry: Map<String, String> = emptyMap(),
    isLoggedIn: Boolean = true
  ): BackgroundRun {
    val context = Starter.newContext(testName, TestCase(ideInfo, NoProject))
    // Starter cleans only the system directory between runs: settings and plugins of the last run would stay
    for (dir in listOf(context.paths.configDir, context.paths.pluginsDir)) {
      dir.deleteRecursively()
      dir.createDirectories()
    }
    // Without it, the first session of a new config asks whether to import settings
    context.removeMigrateConfigAndCreateStubFile()
    context.pluginConfigurator.installPluginFromPath(pluginArchive)
    writeConfig(context.paths.configDir, hyperskillUrl, isLoggedIn)

    context.applyVMOptionsPatch {
      for ((key, value) in preparedReplies + registry) addSystemProperty(key, value)
      if (coverageAgent != null && coverageDir != null) {
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
        val destFile = Path(coverageDir).createDirectories().resolve("$testName-$stamp.exec")
        // inclnolocationclasses: plugin class loaders may define classes without a code source location
        addLine("-javaagent:$coverageAgent=destfile=$destFile,append=true,includes=org.hyperskill.academy.*,inclnolocationclasses=true")
      }
    }
    // The non-modal welcome screen is a project of its own, and in a test IDE it asks to trust that project.
    // While its modal dialog is open, the plugin refuses requests from the website
    return context.runIdeWithDriver(runTimeout = 40.minutes, launchName = testName, disableNonModalWelcomeScreen = true)
  }

  /**
   * The settings the IDE reads at startup: the Hyperskill server and a logged-in account.
   * The account has no tokens: requests go to the mock without authorization, and the token never expires,
   * so the plugin doesn't try to refresh it. The tests check both through Driver once the IDE has started.
   * The application `PropertiesComponent` keeps its values in the `PropertyService` component of `other.xml`.
   * The last value there turns off the notification about Microsoft Defender, which covers the Check button.
   */
  private fun writeConfig(configDir: Path, hyperskillUrl: String, isLoggedIn: Boolean) {
    val options = configDir.resolve("options").createDirectories()
    options.resolve("other.xml").writeText(
      """
      <application>
        <component name="PropertyService"><![CDATA[{
        "keyToString": {
          "$HYPERSKILL_URL_PROPERTY": "$hyperskillUrl",
          "ignore.virus.scanning.warn.message": "true"
        }
      }]]></component>
      </application>
      """.trimIndent()
    )
    if (!isLoggedIn) return
    options.resolve("hyperskill.xml").writeText(
      """
      <application>
        <component name="HsHyperskillSettings">
          <HyperskillAccount>
            <option name="tokenExpiresIn" value="4102444800" />
            <option name="fullname" value="${HyperskillMockServer.USER_NAME}" />
            <option name="guest" value="false" />
            <option name="id" value="${HyperskillMockServer.USER_ID}" />
          </HyperskillAccount>
        </component>
      </application>
      """.trimIndent()
    )
  }

  const val HYPERSKILL_URL_PROPERTY: String = "Hyperskill URL"

  private fun property(name: String): String =
    System.getProperty(name) ?: error("System property `$name` is not set: run the tests with `./gradlew :intellij-plugin:testUi`")
}

/** Hands Starter the extracted IDE as it is */
private class LocalIdeInstaller(private val home: Path, private val jbr: Path, private val argsDir: Path) : IdeInstaller {
  override fun install(ideInfo: IdeInfo): Pair<String, InstalledIde> {
    val ide = ExtractedIde(home, jbr, argsDir)
    return ide.build to ide
  }
}

/**
 * The IDE the platform Gradle plugin extracted, started the way its `runIde` starts it: with a JetBrains Runtime,
 * the classpath and JVM arguments of `product-info.json`, and the VM options Starter prepared, in a java argument file.
 *
 * Starter's own distributions need an installed IDE: on Windows a `bin/idea64.exe` launcher and a bundled `jbr/`.
 * The multi-OS archive the Gradle plugin uses has neither.
 */
@OptIn(LowLevelLocalMachineAccess::class) // the IDE runs on this machine: the local OS is the one to start it for
private class ExtractedIde(home: Path, private val jbr: Path, private val argsDir: Path) : InstalledIde {
  private val productInfo = Json.parseToJsonElement(home.resolve("product-info.json").readText()).jsonObject
  private val launch = productInfo.getValue("launch").jsonArray.map { it.jsonObject }.first {
    it.string("os").equals(OS.CURRENT.name, ignoreCase = true) && it.string("arch") == currentArch()
  }

  override val installationPath: Path = home
  override val build: String = productInfo.string("buildNumber")
  override val productCode: String = productInfo.string("productCode")
  override val os: OS = OS.CURRENT
  override val isFromSources: Boolean = false
  override val patchedVMOptionsFile: Path get() = argsDir.resolve("ide.vmoptions")
  override val vmOptions: VMOptions by lazy { VMOptions.readIdeVMOptions(this, home.resolve(launch.string("vmOptionsFilePath"))) }

  override fun startConfig(vmOptions: VMOptions, logsDir: Path): IDEStartConfig {
    val args = buildList {
      addAll(launch.strings("additionalJvmArguments"))
      addAll(vmOptions.data())
      add("-classpath")
      add(launch.strings("bootClassPathJarNames").joinToString(File.pathSeparator) { installationPath.resolve("lib").resolve(it).toString() })
      add(launch.string("mainClass"))
    }.map { it.replace("%IDE_HOME%", installationPath.toString()).replace("\$IDE_HOME", installationPath.toString()) }
    val argsFile = argsDir.createDirectories().resolve("java-args-${System.currentTimeMillis()}.txt")
    JvmUtils.writeJvmArgsFile(argsFile, args)

    val java = jbr.resolve("bin").resolve(if (os == OS.Windows) "java.exe" else "java")
    return object : IDEStartConfig {
      override val workDir: Path = installationPath.resolve("bin")
      override val commandLine: List<String> = listOf(java.toString(), "@$argsFile")
      // Starter removes from the IDE's environment every variable this map lacks, so it has to hold the whole
      // environment: without PATH, the IDE finds no Node.js, Git or other tools a learner has installed.
      // Windows names are case-insensitive: `Path` has to match the `PATH` of the process
      override val environmentVariables: Map<String, String> =
        (if (os == OS.Windows) TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER) else LinkedHashMap()).apply {
          putAll(System.getenv())
          putAll(vmOptions.environmentVariables)
        }
    }
  }

  override suspend fun resolveAndDownloadTheSameJDK(): Path = jbr

  override fun toString(): String = "$productCode-$build at $installationPath"

  private fun currentArch(): String = if (System.getProperty("os.arch") in setOf("aarch64", "arm64")) "aarch64" else "amd64"

  private fun JsonObject.string(key: String): String = getValue(key).jsonPrimitive.content
  private fun JsonObject.strings(key: String): List<String> = get(key)?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
}
