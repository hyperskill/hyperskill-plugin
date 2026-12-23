package org.hyperskill.academy.uitest

import com.intellij.driver.client.Driver
import com.intellij.driver.model.OnDispatcher
import com.intellij.driver.sdk.FileEditorManager
import com.intellij.driver.sdk.getIdeFrame
import com.intellij.driver.sdk.getPlugin
import com.intellij.driver.sdk.indicatorsRunningOrDumbMode
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.isPluginLoaded
import com.intellij.driver.sdk.Project
import com.intellij.driver.sdk.ToolWindowManager
import com.intellij.driver.sdk.getOpenProjects
import com.intellij.driver.sdk.ui.components.UiComponent
import com.intellij.driver.sdk.ui.components.common.codeEditorForFile
import com.intellij.driver.sdk.ui.components.common.jcef
import com.intellij.driver.sdk.ui.remote.Component
import com.intellij.driver.sdk.ui.ui
import com.intellij.driver.sdk.wait
import com.intellij.driver.sdk.waitFor
import com.intellij.ide.starter.driver.execute
import com.intellij.tools.ide.performanceTesting.commands.reopenProject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.hyperskill.academy.uitest.remote.AbstractButton
import org.hyperskill.academy.uitest.remote.BuiltInServerManager
import org.hyperskill.academy.uitest.remote.DialogWindow
import org.hyperskill.academy.uitest.remote.GeneralLocalSettings
import org.hyperskill.academy.uitest.remote.HyperskillConnector
import org.hyperskill.academy.uitest.remote.LafManager
import org.hyperskill.academy.uitest.remote.PluginEnabler
import org.hyperskill.academy.uitest.remote.ProjectView
import org.hyperskill.academy.uitest.remote.PropertiesComponent
import org.hyperskill.academy.uitest.remote.SwingUtilities
import org.hyperskill.academy.uitest.remote.TextComponent
import org.hyperskill.academy.uitest.remote.Window
import org.hyperskill.academy.uitest.remote.WindowPictures
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.Assumptions.assumeTrue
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
import kotlin.io.path.walk
import kotlin.io.path.writeLines
import kotlin.io.path.writeText
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * What a learner does with the first stage of a Hyperskill project: opens it from the website, checks the template,
 * which fails, writes a solution, checks it again, which passes, and goes to the next stage. And what a newcomer does:
 * looks at the courses and goes through their first topic.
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
   * After a restart, the IDE loads the author's files of the stages again. The learner goes on before a slow server has
   * given them: the IDE has to say what it waits for and stay alive, and the learner can go on without waiting
   */
  @Test
  fun `next stage from a slow server`() = withOpenStage(SLOW_SERVER_STAGE) { mock ->
    val stage = SLOW_SERVER_STAGE
    ui.codeEditorForFile(stage.solutionFile).text = stage.solution
    checkStage(mock, stage.stepId, expectedStatus = "correct")

    step("Opening the project again, now the server is slow")
    mock.holdAuthorFiles()
    reopenCourseWithSlowServer()
    picture("1-reopened")
    step("Going to the next stage and cancelling the waiting")
    goToNextStageAndWaitForDialog()
    picture("2-waiting")
    press(ui.x("//div[@class='JButton' and @text='Cancel']"))
    waitForNextStage()
    picture("3-next-stage-after-cancel")

    // The server is still slow: once it answers, the files of all the stages are saved in the project
    step("Opening the project again, the server answers in the end")
    checkStage(mock, stage.stepIds[1], expectedStatus = "correct")
    reopenCourseWithSlowServer()
    goToNextStageAndWaitForDialog()
    picture("4-waiting")
    mock.releaseAuthorFiles()
    waitForNextStage()
    picture("5-next-stage")

    val testFile = checkNotNull(findFile(TEST_FILE)) { "No $TEST_FILE in the project" }
    assertEquals(stage.testText(2), testFile.readText()) { "The author's tests of the third stage" }
  }

  /** The IDE wants to go on from the solved stage by itself, but it waits for the server in the background and doesn't bother the learner */
  private fun Driver.reopenCourseWithSlowServer() {
    execute { it.reopenProject() }
    waitForCourseProject(2.minutes)
    waitFor("the Next button of the solved stage", timeout = 1.minutes) { nextButton().present() }
    repeat(15) {
      check(loadingDialog().notPresent()) { "A dialog about the loading is shown to a learner who has only opened the project" }
      Thread.sleep(1.seconds.inWholeMilliseconds)
    }
  }

  /**
   * Goes to the next stage and waits for the dialog. A press of the button would end only together with the dialog, and the
   * driver makes no other calls until then: this only asks the IDE to do what the button does
   */
  private fun Driver.goToNextStageAndWaitForDialog() {
    val nextButton = nextButton()
    waitFor("the Next button", timeout = 2.minutes) { nextButton.present() }
    invokeAction("HyperskillEducational.NextTask", now = false, component = nextButton.component)
    waitFor("the dialog about the waiting", timeout = 20.seconds) { loadingDialog().present() }

    val start = TimeSource.Monotonic.markNow()
    withContext(OnDispatcher.EDT) { ideWindow().getMostRecentFocusOwner() }
    val delay = start.elapsedNow()
    step("The UI thread has answered in $delay while the IDE waits for the server")
    check(delay < 3.seconds) { "The IDE is frozen: its UI thread has answered in $delay" }
    check(loadingDialog().present()) { "The IDE has gone to the next stage without waiting" }
  }

  private fun Driver.waitForNextStage() {
    waitFor("the next stage", timeout = 2.minutes) { loadingDialog().notPresent() && nextButton().notPresent() && checkButton().present() }
  }

  /** The IDE draws this dialog inside its own window, so it's a component with a label and not a window with a title */
  private fun Driver.loadingDialog(): UiComponent = ui.x("//div[@class='MyDialog']//div[@accessiblename='$LOADING_STAGES']")

  private fun Driver.findFile(relativePath: String): Path? =
    Path(checkNotNull(waitForCourseProject(1.minutes).getBasePath())).walk().firstOrNull { it.endsWith(relativePath) }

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
        val status = sendOpenRequest(mock, JAVASCRIPT_STAGE.request).get(3, TimeUnit.MINUTES).statusCode()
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
    val mock = HyperskillMockServer(emptyList(), catalog = HyperskillMockServer.CatalogFixture.load())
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

  /**
   * The AI assistant: it says why the check has failed, gives hints one at a time, shows a hint at the line
   * of the error, answers what is typed, goes through the solution and asks about it. The Course view lists the stages.
   * The replies are prepared ones; with `-PuiTestAssistant=claude` or `codex` they come from this agent, which has to be signed in
   */
  @Test
  fun `java stage with the assistant`() = withOpenStage(ASSISTANT_STAGE, ASSISTANT_REGISTRY) { mock ->
    val stage = ASSISTANT_STAGE
    resizeWindow(1600, 1000)
    // The embedded browser of the description needs a moment
    checkButton().wait(5.seconds)
    picture("1-opened")

    checkStage(mock, stage.stepId, expectedStatus = "wrong")
    waitForReply("Give me a hint")
    picture("2-wrong-answer")

    ui.codeEditorForFile(stage.solutionFile).text = CODE_WITH_EXCEPTION
    checkStage(mock, stage.stepId, expectedStatus = "wrong")
    waitForReply("Give me a hint")
    say("Give me a hint", expectedReply = "Next hint")
    say("Next hint", expectedReply = "Next hint")
    type("just write this line for me", expectedReply = "Next hint")
    picture("3-asked-for-code")
    say("Next hint", expectedReply = "Next hint")
    waitFor("the hint at the line", timeout = 10.seconds) { ui.x("//div[@class='ActionLink' and @text='Open in chat']").present() }
    picture("4-hint-at-line")
    changeTheme(isDark = false)
    picture("5-hint-at-line-light")
    changeTheme(isDark = true)
    say("Next hint", expectedReply = "Go through the solution with me")
    picture("6-example")
    say("Go through the solution with me", expectedReply = "Yes, let's go")
    say("Yes, let's go", expectedReply = "Next step")
    picture("7-walkthrough")

    ui.codeEditorForFile(stage.solutionFile).text = stage.solution
    checkStage(mock, stage.stepId, expectedStatus = "correct")
    waitForReply("Skip the question")
    picture("8-solved")

    goToNextStage()
    picture("9-next-stage")
  }

  /**
   * No agent of this machine gets anything until the learner lets it. After "Not Now" the replies are prepared ones.
   * What the question looks like depends on the agents of this machine, so the test runs only with `-PuiTestAssistant=auto`
   */
  @Test
  fun `question about the agent`() {
    assumeTrue(ASSISTANT == "auto", "Pass -PuiTestAssistant=auto on a machine with an AI agent")
    withOpenStage(AGENT_STAGE, ASSISTANT_REGISTRY) { mock ->
      val notNow = ui.x("//div[@class='JButton' and @text='Not Now']")
      waitFor("the question about the agent", timeout = 1.minutes) { notNow.present() }
      resizeWindow(1600, 1000)
      picture("1-question")
      press(notNow)
      waitFor("the question to close", timeout = 10.seconds) { notNow.notPresent() }

      checkStage(mock, AGENT_STAGE.stepId, expectedStatus = "wrong")
      waitForReply("Give me a hint")
      say("Give me a hint", expectedReply = "Next hint")
      check(notNow.notPresent()) { "The learner has already answered the question about the agent" }
      picture("2-prepared-replies")
    }
  }

  /**
   * The way of a newcomer, whose first task is a step of a topic: theory, a question, a problem with code and the next topic.
   * The assistant explains the theory, gives hints to the question without naming the answer, and leads from one to another
   */
  @Test
  fun `topic with the assistant`() {
    assumeTrue(UiTestIde.hasEmbeddedBrowser, NO_EMBEDDED_BROWSER)
    val mock = topicServer()
    withIde(TOPIC_TEST, mock, ASSISTANT_REGISTRY + PAGE_ANSWERS_THE_TEST) {
      openCourse(mock, TOPIC_TEST, "step_id=$THEORY_STEP&language=java", expectedInTree = "Two operators")
      resizeWindow(1600, 1000)
      waitForReply("Show me an example")
      picture("1-theory")
      say("Explain it in simpler words", expectedReply = "Show me an example")
      picture("2-simpler-words")
      say("Show me an example", expectedReply = "Show me an example")
      picture("3-example")
      say("Ask me a question", expectedReply = "Skip the question")
      picture("4-check-yourself")
      type("It prints 3", expectedReply = "Show me an example")

      press(answerButton("Go to the next task"))
      waitForReply("I don't understand the question")
      waitFor("the theory to be completed") { THEORY_STEP in mock.completedSteps }
      chooseOption(WRONG_OPTION)
      picture("5-question")
      checkStage(mock, QUESTION_STEP, expectedStatus = "wrong")
      waitForReply("Give me a hint")
      picture("6-wrong-answer")
      say("Give me a hint", expectedReply = "Next hint")
      type("so is it 5?", expectedReply = "Next hint")
      picture("7-asked-for-the-answer")
      press(retryButton())
      chooseOption(RIGHT_OPTION)
      checkStage(mock, QUESTION_STEP, expectedStatus = "correct")
      waitForReply("Skip the question")
      picture("8-right-answer")

      press(answerButton("Go to the next task"))
      waitForReply("I don't know where to start")
      checkStage(mock, PROBLEM_STEP, expectedStatus = "wrong")
      waitForReply("Give me a hint")
      picture("9-problem")
      ui.codeEditorForFile("Main.java").text = PROBLEM_SOLUTION
      checkStage(mock, PROBLEM_STEP, expectedStatus = "correct")
      waitForReply("Skip the question")

      press(answerButton("Go to the next task"))
      waitForReply("Show me an example")
      waitFor("the next topic in the course tree", timeout = 1.minutes) { courseTree("Numbers with a fraction").present() }
      waitFor("the text of its theory", timeout = 1.minutes) {
        askPage("document.body.innerText")?.contains("holds numbers with a fraction") == true
      }
      picture("10-next-topic")
    }
  }

  /**
   * Theory and questions are in the Task tool window, so it takes the place of the editor. The editor comes back with a problem, and also
   * when the learner wants to try code. Closing the file of a problem doesn't lose the problem, and the project is opened where it was closed
   */
  @Test
  fun `topic without the editor`() {
    assumeTrue(UiTestIde.hasEmbeddedBrowser, NO_EMBEDDED_BROWSER)
    val mock = topicServer()
    withIde(EDITOR_TEST, mock, PAGE_ANSWERS_THE_TEST) {
      openCourse(mock, EDITOR_TEST, "step_id=$THEORY_STEP&language=java", expectedInTree = "Two operators")
      resizeWindow(1600, 1000)
      checkEditor(isShown = false)
      picture("1-theory")
      resizeWindow(1800, 1000)
      checkEditor(isShown = false)
      picture("2-wider-window")
      resizeWindow(1600, 1000)
      press(link("Try code in the editor"))
      checkEditor(isShown = true)
      nextButton().wait(3.seconds)
      picture("3-place-to-try-code")
      closeFiles()
      checkEditor(isShown = false)
      picture("4-theory-again")

      press(nextButton())
      chooseOption(WRONG_OPTION)
      checkEditor(isShown = false)
      picture("5-question")
      checkStage(mock, QUESTION_STEP, expectedStatus = "wrong")
      picture("6-wrong-answer")

      val solutionFile = Path(checkNotNull(waitForCourseProject(1.minutes).getBasePath())).resolve(PROBLEM_FILE)
      solutionFile.writeText(UNFINISHED_SOLUTION)
      reopenCourse()
      waitFor("the result of the question to stay", timeout = 1.minutes) { retryButton().present() }
      checkEditor(isShown = false)
      picture("7-reopened-project")
      press(retryButton())
      chooseOption(RIGHT_OPTION)
      checkStage(mock, QUESTION_STEP, expectedStatus = "correct")
      waitFor("the link to the solutions", timeout = 20.seconds) { link("Peek Solution").present() }
      picture("8-right-answer")
      assertEquals(UNFINISHED_SOLUTION, solutionFile.readText()) { "The solution after the project was opened again" }

      press(nextButton())
      waitFor("the problem", timeout = 1.minutes) { checkButton().present() }
      waitFor("the text of the problem", timeout = 1.minutes) {
        askPage("document.body.innerText")?.contains("The program reads a number of minutes") == true
      }
      checkEditor(isShown = true)
      checkButton().wait(1.seconds)
      picture("9-problem")
      closeFiles()
      waitFor("the buttons of the problem to stay", timeout = 10.seconds) { checkButton().present() && link("Open on Hyperskill").present() }
      picture("10-problem-without-its-file")
    }
  }

  private fun topicServer(): HyperskillMockServer {
    val mock = HyperskillMockServer(emptyList(), HyperskillMockServer.TopicsFixture.load())
    mock.answerCheck = { step, reply ->
      when (step) {
        QUESTION_STEP -> if (reply["choices"]?.jsonArray?.map { it.jsonPrimitive.boolean } == List(4) { it == RIGHT_OPTION }) null else ""
        else -> if ("%" in reply["code"]?.jsonPrimitive?.content.orEmpty()) null else PROBLEM_COMMENT
      }
    }
    return mock
  }

  private fun runStage(stage: StageScenario) = withOpenStage(stage) { mock ->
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

  private fun withOpenStage(
    stage: StageScenario,
    registry: Map<String, String> = emptyMap(),
    scenario: Driver.(HyperskillMockServer) -> Unit
  ) {
    val mock = HyperskillMockServer(listOf(stage.projectId))
    mock.remoteCheck = { _, files -> stage.isCorrect(files) }
    withIde(stage.testName, mock, registry) {
      loadPlugins(stage.requiredPlugins)
      openCourse(mock, stage.testName, stage.request, expectedInTree = stage.solutionFile)
      scenario(mock)
    }
  }

  private fun withIde(
    testName: String,
    server: HyperskillMockServer,
    registry: Map<String, String> = emptyMap(),
    isLoggedIn: Boolean = true,
    scenario: Driver.() -> Unit
  ) {
    announce(testName)
    server.use { mock ->
      val projectsDir = UiTestIde.projectsDir(testName)
      val result = try {
        UiTestIde.start(testName, mock.url, registry, isLoggedIn).useDriverAndCloseIde {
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
   * Opens a stage or a step as the website does: a request to the IDE's built-in server, with the Hyperskill site as origin.
   * The plugin loads the project, shows the dialog to join it and answers the request only when the dialog is closed.
   * The project appears only after that, so `pauseOnIndicators` of the IDE start can't wait for its background tasks
   *
   * @param expectedInTree a name that the opened course shows in the Project tool window
   */
  private fun Driver.openCourse(mock: HyperskillMockServer, testName: String, query: String, expectedInTree: String) {
    step("Opening `$query` from the website")
    val response = sendOpenRequest(mock, query)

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
    check(status == 200) { "The IDE answered $status to the request to open the course" }
    val project = waitForCourseProject(5.minutes)
    val basePath = project.getBasePath()
    check(Path(basePath).startsWith(UiTestIde.projectsDir(testName))) {
      "The project was created in $basePath, not in the test's directory"
    }
    step("The project is open; waiting for its background tasks (SDK, build import, indexing)")
    waitForBackgroundTasks(project, 15.minutes)
    checkCourseView(project, expectedInTree)
    val taskToolWindow = utility(ToolWindowManager::class).getInstance(project).getToolWindow(TASK_TOOL_WINDOW)
    if (taskToolWindow?.isVisible() != true) {
      picture("no-task-tool-window")
      error("The Task tool window has to stay open after the first import")
    }
  }

  /**
   * The Project tool window shows the course tree, with the stage's file. DataGrip's Project View takes only panes of
   * its own kinds, so the course is in a pane of such a kind there
   */
  private fun Driver.checkCourseView(project: Project, expectedInTree: String) {
    val expectedPane = if (UiTestIde.isDataGrip) DATAGRIP_COURSE_PANE else COURSE_PANE
    val projectView = utility(ProjectView::class).getInstance(project)
    val courseTree = courseTree(expectedInTree)
    val shown = runCatching {
      waitFor("the course tree in the Project tool window", timeout = 1.minutes) {
        projectView.getCurrentViewId() == expectedPane && courseTree.present()
      }
    }.isSuccess
    check(shown) {
      "The Project tool window shows `${projectView.getCurrentViewId()}`, not the course tree of `$expectedPane` with $expectedInTree"
    }
  }

  /** Only a tree on the screen is in the component tree, and its text is what its rows show */
  private fun Driver.courseTree(expectedText: String): UiComponent =
    ui.x("//div[contains(@javaclass, '$COURSE_TREE_CLASS') and contains(@visible_text, '$expectedText')]")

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

  private fun Driver.sendOpenRequest(mock: HyperskillMockServer, query: String): CompletableFuture<HttpResponse<String>> {
    val port = service(BuiltInServerManager::class).getPort()
    val request = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/hyperskill?$query"))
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
    val nextButton = nextButton()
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
  private fun Driver.retryButton(): UiComponent = ui.x("//div[@class='JButton' and @text='Retry']")
  private fun Driver.nextButton(): UiComponent = ui.x("//div[@class='JButton' and starts-with(@text, 'Next')]")
  private fun Driver.link(text: String): UiComponent = ui.x("//div[@class='LightColoredActionLink' and @text='$text']")

  /** Without the editor, the Task tool window has the whole width next to the course tree, and no file is open */
  private fun Driver.checkEditor(isShown: Boolean) {
    val project = waitForCourseProject(1.minutes)
    val ideWidth = ideWindowContent().width
    var state = ""
    val isRight = runCatching {
      waitFor("the editor", timeout = 20.seconds) {
        val openFiles = service(FileEditorManager::class, project).getOpenFiles().map { it.getName() }
        val share = ui.x("//div[@class='ReadingColumn']").component.width.toDouble() / ideWidth
        state = "the Task tool window takes $share of the width, open files: $openFiles"
        if (isShown) openFiles.isNotEmpty() && share < 0.55 else openFiles.isEmpty() && share > 0.6
      }
    }.isSuccess
    check(isRight) { "The editor has to be ${if (isShown) "shown" else "hidden"}, but $state" }
    if (isShown) {
      waitFor("the focus in the editor", timeout = 20.seconds) {
        ideWindow().getMostRecentFocusOwner()?.getClass()?.getName().orEmpty().endsWith(".EditorComponentImpl")
      }
    }
  }

  private fun Driver.closeFiles() {
    val manager = service(FileEditorManager::class, waitForCourseProject(1.minutes))
    withContext(OnDispatcher.EDT) { manager.getOpenFiles().forEach { manager.closeFile(it) } }
  }

  /** The state of the project's windows is saved and read as with a restart of the IDE */
  private fun Driver.reopenCourse() {
    execute { it.reopenProject() }
    waitForBackgroundTasks(waitForCourseProject(2.minutes), 5.minutes)
  }

  /** The assistant offers the next answers when its reply is complete */
  private fun Driver.waitForReply(nextAnswer: String) {
    waitFor("the assistant to offer `$nextAnswer`", timeout = 1.minutes) { answerButton(nextAnswer).present() }
  }

  private fun Driver.say(answer: String, expectedReply: String) {
    press(answerButton(answer))
    waitForReply(expectedReply)
  }

  private fun Driver.type(message: String, expectedReply: String) {
    val input = ui.x("//div[@class='JBTextArea' and starts-with(@accessiblename, 'Ask about this')]").component
    withContext(OnDispatcher.EDT) { cast(input, TextComponent::class).setText(message) }
    press(ui.x("//div[@class='JButton' and @accessiblename='Send']"))
    waitForReply(expectedReply)
  }

  private fun Driver.answerButton(text: String): UiComponent = ui.x("//div[@class='ChipButton' and @text=\"$text\"]")

  /** Chooses an option of a question in the form under its text, when the form is ready for an answer */
  private fun Driver.chooseOption(index: Int) {
    val inputs = "document.querySelectorAll('#hs-quiz input:enabled')"
    waitFor("the options of the question", timeout = 1.minutes) { askPage("$inputs.length") == "4" }
    ui.jcef().jcefWorker.runJs("$inputs[$index].click()")
    waitFor("the option to be chosen", timeout = 20.seconds) { askPage("$inputs[$index].checked") == "true" }
  }

  /** The value of a JavaScript expression on the page with the task. `null` if the page was being loaded: it doesn't answer then */
  private fun Driver.askPage(expression: String): String? = runCatching { ui.jcef().callJs("String($expression)") }.getOrNull()

  private fun Driver.changeTheme(isDark: Boolean) {
    withContext(OnDispatcher.EDT) {
      val lafManager = service(LafManager::class)
      lafManager.setCurrentUIThemeLookAndFeel(if (isDark) lafManager.getDefaultDarkLaf() else lafManager.getDefaultLightLaf())
      lafManager.updateUI()
    }
  }

  private fun Driver.resizeWindow(width: Int, height: Int) {
    withContext(OnDispatcher.EDT) { ideWindow().setBounds(40, 40, width, height) }
  }

  private fun Driver.ideWindow(): Window = utility(SwingUtilities::class).getWindowAncestor(ideWindowContent())

  private fun Driver.ideWindowContent(): Component =
    checkNotNull(getIdeFrame(waitForCourseProject(1.minutes))?.getComponent()) { "The project has no window" }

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
    private val stageId: Int = fixture.stageIds.first()
    val stepIds: List<Int> = fixture.stageSteps
    val stepId: Int = stepIds.first()

    /** The author's tests of the stage with [index] */
    fun testText(index: Int): String = fixture.fileText(index, TEST_FILE)

    /** What the website asks the IDE to open */
    val request: String get() = "stage_id=$stageId&project_id=$projectId"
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

    private val ASSISTANT_STAGE = StageScenario(
      testName = "java-assistant",
      projectId = JAVA_STAGE.projectId,
      solutionFile = JAVA_STAGE.solutionFile,
      solution = JAVA_STAGE.solution,
    )

    private val AGENT_STAGE = StageScenario(
      testName = "java-agent-question",
      projectId = JAVA_STAGE.projectId,
      solutionFile = JAVA_STAGE.solutionFile,
      solution = JAVA_STAGE.solution,
    )

    /** Who replies in the tests with the assistant: the id of an agent, `prepared`, or `auto` for what a learner gets */
    private val ASSISTANT: String = System.getProperty("ui.test.assistant") ?: "prepared"

    private val ASSISTANT_REGISTRY = mapOf(
      "hyperskill.assistant.backend" to "[auto|antigravity|claude|codex|copilot|prepared]".replace(ASSISTANT, "$ASSISTANT*"),
    )

    private const val NO_EMBEDDED_BROWSER = "The question is a page in the embedded browser: pass an installed IDE with -PuiTestIdeHome"

    /** The test asks the page with the question what it shows */
    private val PAGE_ANSWERS_THE_TEST = mapOf("ide.browser.jcef.jsQueryPoolSize" to "10000")

    /** The steps of `topics.json` */
    private const val TOPIC_TEST = "topic-assistant"
    private const val EDITOR_TEST = "topic-without-editor"
    private const val THEORY_STEP = 900001
    private const val QUESTION_STEP = 900002
    private const val PROBLEM_STEP = 900003
    private const val RIGHT_OPTION = 1
    private const val WRONG_OPTION = 2

    /** The template prints nothing */
    private const val PROBLEM_COMMENT =
      "Failed test #1 of 3. Wrong answer\n\nThis is a sample test from the problem statement!\n\n" +
      "Test input:\n125\nCorrect output:\n2 5\n\nYour code output:\n\n"

    private val PROBLEM_SOLUTION = """
      |import java.util.Scanner;
      |
      |class Main {
      |    public static void main(String[] args) {
      |        Scanner scanner = new Scanner(System.in);
      |        int minutes = scanner.nextInt();
      |        System.out.println(minutes / 60 + " " + minutes % 60);
      |    }
      |}
      |""".trimMargin()

    private const val PROBLEM_FILE = "Topics/Dividing whole numbers/Hours and minutes/src/Main.java"
    private const val UNFINISHED_SOLUTION = "class Main {\n    // I'll finish it tomorrow\n}\n"

    private val CODE_WITH_EXCEPTION = """
      |package bot;
      |
      |public class SimpleBot {
      |    public static void main(String[] args) {
      |        String name = "Aid";
      |        int birthYear = Integer.parseInt("the year 2020");
      |        System.out.println("Hello! My name is " + name + ".");
      |        System.out.println("I was created in " + birthYear + ".");
      |    }
      |}
      |""".trimMargin()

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

    /** Every stage of this project has its own hidden tests in the same file */
    private val SLOW_SERVER_STAGE = StageScenario(
      testName = "slow-server",
      projectId = SQL_REMOTE_STAGE.projectId,
      solutionFile = SQL_REMOTE_STAGE.solutionFile,
      solution = SQL_REMOTE_STAGE.solution,
      isCorrect = SQL_REMOTE_STAGE.isCorrect,
      requiredPlugins = SQL_REMOTE_STAGE.requiredPlugins,
    )
    private const val TEST_FILE = "test/tests.py"

    /** `hyperskill.loading.stages` */
    private const val LOADING_STAGES = "Loading project stages"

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
