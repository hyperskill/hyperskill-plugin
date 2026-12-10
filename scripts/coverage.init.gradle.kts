// Records which code of the plugin actually runs, with the JaCoCo agent.
// Opt-in: nothing changes unless this script is passed to Gradle with `-I`.
// See documentation/RuntimeCoverage.md for the walkthrough and how to read the report.
//
//   ./gradlew -I scripts/coverage.init.gradle.kts :intellij-plugin:runIdea   # collect: use the IDE, then exit it via File | Exit
//   ./gradlew -I scripts/coverage.init.gradle.kts coverageReport             # report on everything collected so far
//   ./gradlew -I scripts/coverage.init.gradle.kts :intellij-plugin:testUi uiTestCoverageReport   # the same for the UI tests
//
// Everything goes to build/coverage/<environmentName>/:
//   runtime/*.exec   one file per IDE session (run* tasks of :intellij-plugin)
//   tests/*.exec     one file per Test task run with this script
//   ui-tests/*.exec  one file per IDE the UI tests (`:intellij-plugin:testUi`) start
//   classes/         the exact class files the last IDE session ran, so a later rebuild can't skew the report
//   tests-classes/   the class files testCoverageReport read (the current build output)
//   ui-tests-classes/ the class files of the plugin the last UI test run installed
// and the reports to build/reports/coverage/<environmentName>/{runtime,tests,ui-tests}/ (index.html, coverage.xml, coverage.csv).

val jacocoVersion = "0.8.16"
val UI_TESTS_TASK = "testUi"
val includes = "org.hyperskill.academy.*"

gradle.projectsEvaluated {
  val root = rootProject
  // Init scripts also apply to buildSrc, which has nothing to measure
  val pluginProject = root.findProject(":intellij-plugin") ?: return@projectsEvaluated
  val env = root.findProperty("environmentName")?.toString() ?: error("`environmentName` is not set")
  val coverageDir = root.layout.buildDirectory.dir("coverage/$env").get().asFile
  val runtimeDir = coverageDir.resolve("runtime")
  val testsDir = coverageDir.resolve("tests")
  val classesSnapshotDir = coverageDir.resolve("classes")
  val uiTestsDir = coverageDir.resolve("ui-tests")
  val uiTestsClassesDir = coverageDir.resolve("ui-tests-classes")
  val stamp = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))

  // Gradle resolves a configuration only from tasks of the project that owns it, so each project gets its own
  fun Project.jacocoJar(notation: String): Configuration =
    configurations.detachedConfiguration(dependencies.create(notation)).apply { isTransitive = false }

  // `runtime` is the classifier of the agent jar meant for `-javaagent`
  fun Project.agentArgProvider(destFile: File): CommandLineArgumentProvider {
    val agentJar = jacocoJar("org.jacoco:org.jacoco.agent:$jacocoVersion:runtime")
    return CommandLineArgumentProvider {
      // inclnolocationclasses: plugin class loaders may define classes without a code source location
      listOf("-javaagent:${agentJar.singleFile.absolutePath}=destfile=${destFile.absolutePath},append=true,includes=$includes,inclnolocationclasses=true")
    }
  }

  // Main class directories and sources of every module that ends up in the plugin
  val modules = root.allprojects.filter { it.extensions.findByType(SourceSetContainer::class.java) != null && it.path != ":" }
  fun mainSourceSet(p: Project) = p.extensions.getByType(SourceSetContainer::class.java).getByName("main")
  fun snapshotName(p: Project) = p.path.removePrefix(":").replace(':', '_')

  // Copies the plugin's own class files (not the copies of platform classes some modules keep in branches/) per module
  fun snapshotClasses(target: File) {
    root.delete(target)
    for (module in modules) {
      root.copy {
        from(mainSourceSet(module).output.classesDirs)
        include("org/hyperskill/academy/**")
        into(target.resolve(snapshotName(module)))
      }
    }
  }

  pluginProject.tasks.withType(JavaExec::class.java)
    // the run* tasks start an IDE with the plugin; buildEventsScheme and runInSplitMode are left out
    .matching { it.name.startsWith("run") && it.name != "runInSplitMode" }
    .configureEach {
      val destFile = runtimeDir.resolve("$name-$stamp.exec")
      jvmArgumentProviders.add(pluginProject.agentArgProvider(destFile))
      doFirst {
        // The report must read the same class files this IDE session runs
        snapshotClasses(classesSnapshotDir)
        logger.lifecycle("Coverage of this IDE session goes to $destFile. Exit the IDE via File | Exit, otherwise nothing is written.")
      }
    }

  // UI tests start the IDE themselves: the agent goes to that IDE, not to the test JVM (see UiTestIde in intellij-plugin/testUi)
  pluginProject.tasks.withType(Test::class.java).matching { it.name == UI_TESTS_TASK }.configureEach {
    val agentJar = pluginProject.jacocoJar("org.jacoco:org.jacoco.agent:$jacocoVersion:runtime")
    jvmArgumentProviders.add(CommandLineArgumentProvider {
      listOf("-Dui.test.coverage.agent=${agentJar.singleFile.absolutePath}", "-Dui.test.coverage.dir=${uiTestsDir.absolutePath}")
    })
    doFirst {
      // The plugin under test is built from the current build output
      snapshotClasses(uiTestsClassesDir)
    }
  }

  for (module in modules) {
    module.tasks.withType(Test::class.java).matching { it.name != UI_TESTS_TASK }.configureEach {
      val destFile = testsDir.resolve("${snapshotName(module)}-$name-$stamp.exec")
      jvmArgumentProviders.add(module.agentArgProvider(destFile))
    }
  }

  fun registerReport(taskName: String, execDir: File, reportDir: File, classes: () -> File) {
    root.tasks.register(taskName, JavaExec::class.java) {
      group = "verification"
      description = "Builds a coverage report from ${execDir.relativeTo(root.projectDir)}"
      classpath = root.jacocoJar("org.jacoco:org.jacoco.cli:$jacocoVersion:nodeps")
      mainClass.set("org.jacoco.cli.internal.Main")
      doFirst {
        val execFiles = execDir.listFiles { f -> f.extension == "exec" }.orEmpty().sorted()
        if (execFiles.isEmpty()) throw GradleException("No coverage data in $execDir. Collect some first, see documentation/RuntimeCoverage.md")
        val classDirs = classes().listFiles().orEmpty().sorted()
        val sourceDirs = modules.flatMap { mainSourceSet(it).allSource.srcDirs }.filter { it.exists() }
        root.delete(reportDir)
        reportDir.mkdirs() // the CLI doesn't create parent directories for the XML and CSV files
        args(buildList {
          add("report")
          execFiles.forEach { add(it.absolutePath) }
          classDirs.forEach { add("--classfiles"); add(it.absolutePath) }
          sourceDirs.forEach { add("--sourcefiles"); add(it.absolutePath) }
          add("--encoding"); add("UTF-8")
          add("--name"); add("Hyperskill Academy plugin ($env)")
          add("--html"); add(reportDir.absolutePath)
          add("--xml"); add(reportDir.resolve("coverage.xml").absolutePath)
          add("--csv"); add(reportDir.resolve("coverage.csv").absolutePath)
        })
        logger.lifecycle("${execFiles.size} coverage file(s) -> ${reportDir.resolve("index.html")}")
      }
    }
  }

  val reportsDir = root.layout.buildDirectory.dir("reports/coverage/$env").get().asFile
  registerReport("coverageReport", runtimeDir, reportsDir.resolve("runtime")) {
    classesSnapshotDir.takeIf { it.isDirectory }
      ?: throw GradleException("No class snapshot in $classesSnapshotDir: no IDE session was started with this script")
  }
  // Tests run against the current build output, so this report reads it
  registerReport("testCoverageReport", testsDir, reportsDir.resolve("tests")) {
    coverageDir.resolve("tests-classes").also { snapshotClasses(it) }
  }
  registerReport("uiTestCoverageReport", uiTestsDir, reportsDir.resolve("ui-tests")) {
    uiTestsClassesDir.takeIf { it.isDirectory }
      ?: throw GradleException("No class snapshot in $uiTestsClassesDir: the UI tests were not run with this script")
  }
}
