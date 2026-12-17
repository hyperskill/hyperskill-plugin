package org.hyperskill.academy.uitest

import com.intellij.driver.client.Driver
import com.intellij.driver.model.OnDispatcher
import com.intellij.driver.sdk.getPlugin
import com.intellij.driver.sdk.indicatorsRunningOrDumbMode
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.isPluginLoaded
import com.intellij.driver.sdk.Project
import com.intellij.driver.sdk.ToolWindowManager
import com.intellij.driver.sdk.getOpenProjects
import com.intellij.driver.sdk.ui.components.UiComponent
import com.intellij.driver.sdk.ui.components.common.codeEditorForFile
import com.intellij.driver.sdk.ui.ui
import com.intellij.driver.sdk.waitFor
import kotlinx.serialization.json.jsonPrimitive
import org.hyperskill.academy.uitest.remote.AbstractButton
import org.hyperskill.academy.uitest.remote.BuiltInServerManager
import org.hyperskill.academy.uitest.remote.DialogWindow
import org.hyperskill.academy.uitest.remote.GeneralLocalSettings
import org.hyperskill.academy.uitest.remote.HyperskillConnector
import org.hyperskill.academy.uitest.remote.PluginEnabler
import org.hyperskill.academy.uitest.remote.ProjectView
import org.hyperskill.academy.uitest.remote.PropertiesComponent
import org.hyperskill.academy.uitest.remote.WindowPictures
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.Test
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.io.path.Path
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeLines
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * What a learner does with the first stage of a Hyperskill project: opens it from the website, checks the template,
 * which fails, writes a solution, checks it again, which passes, and goes to the next stage. And what a newcomer sees first:
 * the courses.
 *
 * The IDE talks to [HyperskillMockServer] instead of hyperskill.org. Each stage is checked the way the server says:
 * the Java project's stages run their tests locally (Gradle and hs-test, which need the network), the JavaScript
 * project's stages are sent to the server, which the mock answers by looking at the submitted code.
 */
class HyperskillStageTest {

  @Test
  fun `java stage checked locally`() = runStage(JAVA_STAGE)

  @Test
  fun `javascript stage checked remotely`() = runStage(JAVASCRIPT_STAGE)

  /** A SQL project whose stages the server tests with Python: the learner edits only `main.sql` */
  @Test
  fun `sql stage checked remotely`() = runStage(SQL_REMOTE_STAGE)

  /** A SQL project whose stages are `sql` steps: the query file is sent to the server, which runs it */
  @Test
  fun `sql step stage`() = runStage(SQL_STEP_STAGE)

  /**
   * A new config of the unified IntelliJ IDEA is in free mode: no Ultimate module, and so no Node.js. The plugin can't
   * open a JavaScript project there: it says why in the IDE and answers the website with an error
   */
  @Test
  fun `javascript stage in free mode`() {
    val testName = "javascript-free-mode"
    announce(testName)
    HyperskillMockServer(listOf(JAVASCRIPT_STAGE.projectId)).use { mock ->
      val result = UiTestIde.start(testName, mock.url).useDriverAndCloseIde {
        step("The IDE has started")
        checkSetup(mock.url, UiTestIde.projectsDir(testName))
        check(!isPluginLoaded("NodeJS")) { "Node.js is loaded: the IDE isn't in free mode" }
        step("Opening the stage from the website, which the IDE must refuse")
        val status = sendOpenStageRequest(mock, JAVASCRIPT_STAGE).get(3, TimeUnit.MINUTES).statusCode()
        step("The IDE answered $status")
        picture("refused")
        assertEquals(404, status) { "The answer to the request to open the stage" }
      }
      val log = result.runContext.logsDir.resolve("idea.log").readText()
      assertTrue(FREE_MODE_MESSAGE in log) { "The IDE didn't say why it can't open the project" }
      assertFalse(EDT_ASSERTION in log) { "The plugin touched the UI off the EDT" }
    }
  }

  /**
   * What a newcomer sees first: the course dialog opens by itself after the installation, and **Next** leads to the courses.
   * A subscription brings the plugins of more languages, and the courses in them move to the tab of this IDE
   */
  @Test
  fun `courses before the login`() {
    assumeFalse(UiTestIde.isDataGrip, "The test knows which courses are for IntelliJ IDEA")
    val mock = HyperskillMockServer(emptyList(), HyperskillMockServer.CatalogFixture.load())
    withIde("courses", mock, isLoggedIn = false) {
      assertEquals(listOf("Java from Scratch"), goToCourses())
      closeCourseDialog()

      step("Loading the plugins a subscription brings: Database Tools, JavaScript, Node.js")
      loadPlugins(listOf(DATABASE_PLUGIN_ID, "JavaScript", "NodeJS"))
      step("Opening the course dialog again")
      invokeAction("HyperskillEducational.BrowseCourses", now = false)
      assertEquals(listOf("Java from Scratch", "SQL from Scratch", "JavaScript from Scratch"), goToCourses())
      closeCourseDialog()
    }
  }

  private fun runStage(stage: StageScenario) {
    val mock = HyperskillMockServer(listOf(stage.projectId))
    mock.remoteCheck = { _, files -> stage.isCorrect(files) }
    withIde(stage.testName, mock) {
      loadPlugins(stage.requiredPlugins)
      openStage(mock, stage)
      picture("opened")
      screenshot("${stage.testName}-opened")

      if (stage.templateIsChecked) {
        step("Checking the template, which must fail")
        checkStage(mock, stage.stepId, expectedStatus = "wrong")
        picture("template-checked")
      }
      step("Typing the solution into ${stage.solutionFile}")
      ui.codeEditorForFile(stage.solutionFile).text = stage.solution
      step("Checking the solution, which must pass")
      checkStage(mock, stage.stepId, expectedStatus = "correct")
      picture("solved")
      screenshot("${stage.testName}-solved")

      step("Going to the next stage")
      goToNextStage()
      picture("next")
      screenshot("${stage.testName}-next")
    }
  }

  private fun withIde(testName: String, server: HyperskillMockServer, isLoggedIn: Boolean = true, scenario: Driver.() -> Unit) {
    announce(testName)
    server.use { mock ->
      val projectsDir = UiTestIde.projectsDir(testName)
      val result = try {
        UiTestIde.start(testName, mock.url, isLoggedIn).useDriverAndCloseIde {
          step("The IDE has started")
          checkSetup(mock.url, projectsDir, isLoggedIn)
          scenario()
        }
      }
      finally {
        UiTestIde.workDir.resolve("$testName-requests.txt").writeLines(mock.requests)
        println("Requests to the mock server: ${mock.requests.size}, unknown to it: ${mock.unhandledRequests}")
      }
      assertTrue(mock.unhandledRequests.isEmpty()) { "Requests the mock server doesn't know: ${mock.unhandledRequests}" }
      val errors = pluginErrors(result.runContext.logsDir.resolve("idea.log").readText())
      assertTrue(errors.isEmpty()) { "The IDE reported errors of the plugin: $errors" }
    }
  }

  /** The first line of each error the IDE reported and blamed on the plugin, as a learner would see it in the IDE */
  private fun pluginErrors(log: String): List<String> {
    val lines = log.lines()
    return lines.indices.filter { PLUGIN_TO_BLAME in lines[it] }.map { blame ->
      // Above the line that blames the plugin: the IDE's report lines (product, JDK, OS), the stack trace, the error
      var i = blame
      while (i > 0 && SEVERE in lines[i - 1]) i--
      while (i > 0 && SEVERE !in lines[i - 1]) i--
      lines.getOrElse(i - 1) { "" }.substringAfter("$SEVERE - ").take(300)
    }
  }

  /** The IDE has read the settings [UiTestIde] wrote, and new projects go to the test's directory */
  private fun Driver.checkSetup(hyperskillUrl: String, projectsDir: Path, isLoggedIn: Boolean = true) {
    val url = service(PropertiesComponent::class).getValue(UiTestIde.HYPERSKILL_URL_PROPERTY)
    check(url == hyperskillUrl) { "The IDE uses `$url` as the Hyperskill server, not the mock at $hyperskillUrl" }
    check(service(HyperskillConnector::class).isLoggedIn() == isLoggedIn) { "The IDE has to be logged in: $isLoggedIn, see hyperskill.xml" }
    service(GeneralLocalSettings::class).setDefaultProjectDirectory(projectsDir.toString())
  }

  /**
   * A new config of the unified IntelliJ IDEA starts in free mode, without the Ultimate module and the plugins that
   * need it, such as Node.js. The test loads them, as the IDE of a learner with a subscription has them
   */
  private fun Driver.loadPlugins(pluginIds: List<String>) {
    // An IDE that has them already, such as DataGrip with Database Tools, may have no Ultimate module to load
    if (pluginIds.all { isPluginLoaded(it) }) return
    val toLoad = (listOf(ULTIMATE_PLUGIN_ID) + pluginIds).filterNot { isPluginLoaded(it) }
    val descriptors = toLoad.map { id -> checkNotNull(getPlugin(id)) { "The IDE has no plugin $id" } }
    val enabled = withContext(OnDispatcher.EDT) { utility(PluginEnabler::class).getInstance().enable(descriptors) }
    check(enabled) { "The IDE can't load $toLoad without a restart" }
    waitFor("plugins $pluginIds", timeout = 2.minutes) { pluginIds.all { isPluginLoaded(it) } }
  }

  /**
   * Goes from the first step of the course dialog, which tells a learner without an account what Hyperskill Academy is, to the courses
   *
   * @return the names of the courses in the first tab, the one of this IDE
   */
  private fun Driver.goToCourses(): List<String> {
    val nextButton = ui.x("//div[@class='JButton' and @text='Next']")
    waitFor("the first step of the course dialog", timeout = 1.minutes) { nextButton.present() }
    step("Pressing Next in the course dialog")
    press(nextButton)
    val cards = ui.xx("//div[@class='HyperskillCourseCard']")
    waitFor("the courses", timeout = 1.minutes) { cards.list().isNotEmpty() }
    // No picture here: while the modal course dialog is open, drawing the windows leaves an empty folder
    // The name is the upper line of a card
    return cards.list().map { card -> card.getAllVerticallyOrderedUiText().first().joinToString(" ") { it.text } }
  }

  private fun Driver.closeCourseDialog() {
    val dialog = ui.x("//div[@class='MyDialog']")
    val window = dialog.component
    withContext(OnDispatcher.EDT) { cast(window, DialogWindow::class).getDialogWrapper().close(CANCEL_EXIT_CODE) }
    waitFor("the course dialog to close", timeout = 10.seconds) { dialog.notPresent() }
  }

  /**
   * Opens the stage as the website does: a request to the IDE's built-in server, with the Hyperskill site as origin.
   * The plugin loads the project, shows the dialog to join it and answers the request only when the dialog is closed.
   * The project appears only after that, so `pauseOnIndicators` of the IDE start can't wait for its background tasks
   */
  private fun Driver.openStage(mock: HyperskillMockServer, stage: StageScenario) {
    step("Opening stage ${stage.stageId} of project ${stage.projectId} from the website")
    val response = sendOpenStageRequest(mock, stage)

    val startButton = ui.x("//div[@class='StartCourseButton']")
    // The IDE answers before showing the dialog only when it refuses the project, or doesn't serve the request at all
    waitFor("the Start button of the course dialog", timeout = 3.minutes) { startButton.present() || response.isDone }
    if (!startButton.present()) {
      val answer = response.get()
      error("The IDE answered ${answer.statusCode()} `${answer.body().take(300)}` instead of showing the course dialog")
    }
    // The dialog enables Start only when the settings of the course's language, such as its interpreter, are valid
    val canStart = runCatching { waitFor("the Start button to be enabled", timeout = 1.minutes) { startButton.isEnabled() } }.isSuccess
    check(canStart) {
      val dialogTexts = ui.x("//div[@class='MyDialog']").getAllTexts().joinToString(" | ") { it.text }
      "The course dialog doesn't let the course start: $dialogTexts"
    }
    step("Pressing Start in the course dialog")
    press(startButton)

    val status = response.get(10, TimeUnit.MINUTES).statusCode()
    check(status == 200) { "The IDE answered $status to the request to open the stage" }
    val project = waitForCourseProject(5.minutes)
    val basePath = project.getBasePath()
    check(Path(basePath).startsWith(UiTestIde.projectsDir(stage.testName))) {
      "The project was created in $basePath, not in the test's directory"
    }
    step("The project is open; waiting for its background tasks (SDK, build import, indexing)")
    waitForBackgroundTasks(project, 15.minutes)
    // The Gradle tool window opens with the first import and hides the task's window, which has the Check button
    withContext(OnDispatcher.EDT) { utility(ToolWindowManager::class).getInstance(project).getToolWindow(TASK_TOOL_WINDOW)?.show() }
    checkCourseView(project, stage)
  }

  /**
   * The Project tool window shows the course tree, with the stage's file. DataGrip's Project View takes only panes of
   * its own kinds, so the course is in a pane of such a kind there
   */
  private fun Driver.checkCourseView(project: Project, stage: StageScenario) {
    val expectedPane = if (UiTestIde.isDataGrip) DATAGRIP_COURSE_PANE else COURSE_PANE
    val projectView = utility(ProjectView::class).getInstance(project)
    // Only a tree on the screen is in the component tree, and its text is what its rows show
    val courseTree = ui.x("//div[contains(@javaclass, '$COURSE_TREE_CLASS') and contains(@visible_text, '${stage.solutionFile}')]")
    val shown = runCatching {
      waitFor("the course tree in the Project tool window", timeout = 1.minutes) {
        projectView.getCurrentViewId() == expectedPane && courseTree.present()
      }
    }.isSuccess
    check(shown) {
      "The Project tool window shows `${projectView.getCurrentViewId()}`, not the course tree of `$expectedPane` with ${stage.solutionFile}"
    }
  }

  /**
   * The open project with a course, once it is initialized. DataGrip has no welcome screen: while it starts, it opens
   * a project of its own, and the course opens in a window next to it
   */
  private fun Driver.waitForCourseProject(timeout: Duration): Project {
    var course: Project? = null
    waitFor("the course project to open", timeout = timeout) {
      course = getOpenProjects().singleOrNull { project ->
        project.getBasePath()?.let { Path(it).resolve(COURSE_INFO_FILE).exists() } == true
      }
      course?.isInitialized() == true
    }
    return checkNotNull(course)
  }

  private fun Driver.sendOpenStageRequest(mock: HyperskillMockServer, stage: StageScenario): CompletableFuture<HttpResponse<String>> {
    val port = service(BuiltInServerManager::class).getPort()
    val request = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/hyperskill?stage_id=${stage.stageId}&project_id=${stage.projectId}"))
      .header("Origin", mock.url)
      .timeout(java.time.Duration.ofMinutes(10))
      .GET()
      .build()
    return HttpClient.newHttpClient().sendAsync(request, HttpResponse.BodyHandlers.ofString())
  }

  /**
   * Background tasks come one after another, with pauses between them: the JDK the course needs, then the Gradle
   * import, which waits for it, then indexing. So one moment without them doesn't mean the project is ready
   */
  private fun Driver.waitForBackgroundTasks(project: Project, timeout: Duration) {
    var lastBusy = TimeSource.Monotonic.markNow()
    waitFor("no background tasks for $QUIET_PERIOD", timeout = timeout, interval = 1.seconds) {
      if (indicatorsRunningOrDumbMode(project)) lastBusy = TimeSource.Monotonic.markNow()
      lastBusy.elapsedNow() > QUIET_PERIOD
    }
  }

  /** Presses Check and waits until the server has the verdict on the new submission */
  private fun Driver.checkStage(mock: HyperskillMockServer, stepId: Int, expectedStatus: String, timeout: Duration = 10.minutes) {
    val submissionsBefore = mock.submissionsOf(stepId).size
    val checkButton = checkButton()
    waitFor("the Check button", timeout = 1.minutes) { checkButton.present() }
    press(checkButton)
    waitFor("a decided submission of step $stepId", timeout = timeout) {
      val submissions = mock.submissionsOf(stepId)
      submissions.size > submissionsBefore && submissions.first().status() != "evaluation"
    }
    val status = mock.submissionsOf(stepId).first().status()
    step("The verdict on step $stepId: $status")
    assertEquals(expectedStatus, status) { "The status of the new submission of step $stepId" }
  }

  /** Next leads to the next stage, which is not solved yet: it has Check again and no Next */
  private fun Driver.goToNextStage() {
    val nextButton = ui.x("//div[@class='JButton' and starts-with(@text, 'Next')]")
    waitFor("the Next button", timeout = 2.minutes) { nextButton.present() }
    press(nextButton)
    waitFor("the next stage", timeout = 2.minutes) { nextButton.notPresent() && checkButton().present() }
  }

  /**
   * Presses a button as a click on it does. Driver's own click moves the real mouse, which misses the button whenever
   * another window covers the IDE, as it does on a desktop someone works at
   */
  private fun Driver.press(button: UiComponent) {
    val component = button.component
    withContext(OnDispatcher.EDT) { cast(component, AbstractButton::class).doClick() }
  }

  private fun Driver.checkButton(): UiComponent = ui.x("//div[@class='JButton' and @text='Check']")

  /**
   * Progress lines for whoever follows the run, such as `.claude/skills/ui-tests`: `[ui-test]` names the test's
   * directories in the work directory, `[ui-step]` says what the learner does now, `[ui-picture]` that the windows of
   * the IDE were drawn into the test's `log/screenshots`
   */
  private fun announce(testName: String) = println("[ui-test] $testName")

  private fun step(text: String) = println("[ui-step] $text")

  /** The windows of the IDE only, whatever else is on the screen, so the pictures are taken on every run */
  private fun Driver.picture(name: String) {
    runCatching { utility(WindowPictures::class).takeScreenshotOfAllWindowsBlocking(name) }
      .onSuccess { println("[ui-picture] $name") }
      .onFailure { println("[ui-step] No picture of the windows ($name): $it") }
  }

  /** A screenshot shows the whole screen, with every other window on it, so the test takes them only when asked to */
  private fun Driver.screenshot(name: String) {
    if (System.getProperty("ui.test.screenshots").toBoolean()) {
      println("Screenshot $name: ${takeScreenshot(name)}")
    }
  }

  private fun kotlinx.serialization.json.JsonObject.status(): String = getValue("status").jsonPrimitive.content

  /** The first stage of a project, and what makes it pass */
  class StageScenario(
    val testName: String,
    val projectId: Int,
    val solutionFile: String,
    val solution: String,
    val isCorrect: (files: Map<String, String>) -> Boolean = { true },
    /** The plugins the project's language needs besides those of the free mode */
    val requiredPlugins: List<String> = emptyList(),
    /** Whether the template can be checked: an empty query file of a `sql` step is no answer, nothing is sent */
    val templateIsChecked: Boolean = true,
  ) {
    private val fixture = HyperskillMockServer.ProjectFixture.load(projectId)
    val stageId: Int = fixture.stageIds.first()
    val stepId: Int = fixture.stageSteps.first()
  }

  companion object {
    /** Simple Chat Bot with Java: its tests want two lines, the second with a year */
    private val JAVA_STAGE = StageScenario(
      testName = "java-stage",
      projectId = 113,
      solutionFile = "SimpleBot.java",
      solution = """
        |package bot;
        |
        |public class SimpleBot {
        |    public static void main(String[] args) {
        |        System.out.println("Hello! My name is Aid.");
        |        System.out.println("I was created in 2020.");
        |    }
        |}
        |""".trimMargin(),
    )

    /** `DialogWrapper.CANCEL_EXIT_CODE` */
    private const val CANCEL_EXIT_CODE = 1

    private const val TASK_TOOL_WINDOW = "Task"
    private const val COURSE_INFO_FILE = "course-info.yaml"
    private const val COURSE_PANE = "HyperskillCourse"
    private const val DATAGRIP_COURSE_PANE = "HyperskillCourseDataGrip"
    private const val COURSE_TREE_CLASS = "CourseViewPaneContent"
    private val QUIET_PERIOD = 20.seconds

    private const val ULTIMATE_PLUGIN_ID = "com.intellij.modules.ultimate"
    private const val FREE_MODE_MESSAGE = "The IDE cannot load Node.js, which this course needs: JetBrains Ultimate is turned off."
    private const val SEVERE = "SEVERE"
    private const val PLUGIN_TO_BLAME = "Plugin to blame: Hyperskill Academy"
    private const val EDT_ASSERTION = "Access is allowed from Event Dispatch Thread (EDT) only"

    private const val COFFEE_IS_READY = "Coffee is ready!"

    /** Coffee Machine (JavaScript): checked by the server, which wants the steps of making coffee */
    private val JAVASCRIPT_STAGE = StageScenario(
      testName = "javascript-stage",
      projectId = 220,
      solutionFile = "main.js",
      solution = """
        |const input = require('sync-input')
        |
        |console.log(`Starting to make a coffee
        |Grinding coffee beans
        |Boiling water
        |Mixing boiled water with crushed coffee beans
        |Pouring coffee into the cup
        |Pouring some milk into the cup
        |$COFFEE_IS_READY`)
        |""".trimMargin(),
      isCorrect = { files -> files.entries.any { (name, text) -> name.endsWith("main.js") && COFFEE_IS_READY in text } },
      requiredPlugins = listOf("JavaScript", "NodeJS"),
    )

    /** Library Management System: stages tested by the server with hs-test's `SQLTest`, which wants the table */
    private val SQL_REMOTE_STAGE = StageScenario(
      testName = "sql-remote-stage",
      projectId = 272,
      solutionFile = "main.sql",
      solution = "CREATE TABLE books (id INTEGER PRIMARY KEY, title TEXT);\n",
      isCorrect = { files -> files.entries.any { (name, text) -> name.endsWith("main.sql") && "CREATE TABLE" in text.uppercase() } },
      requiredPlugins = listOf(DATABASE_PLUGIN_ID),
    )

    /** Databases for Sales: `sql` steps, the server runs the query */
    private val SQL_STEP_STAGE = StageScenario(
      testName = "sql-step-stage",
      projectId = 358,
      solutionFile = HyperskillMockServer.SQL_QUERY_FILE,
      solution = "SELECT 1;\n",
      isCorrect = { files -> "SELECT" in files[HyperskillMockServer.SQL_QUERY_FILE].orEmpty().uppercase() },
      requiredPlugins = listOf(DATABASE_PLUGIN_ID),
      templateIsChecked = false,
    )

    private const val DATABASE_PLUGIN_ID = "com.intellij.database"
  }
}
