import groovy.util.Node
import groovy.xml.XmlParser
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.jvm.JvmTargetValidationMode
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
  id("common-conventions")
  id("net.saliman.properties")
}

java {
  sourceSets {
    main {
      // Include default sources/resources along with branch-specific overrides
      java.srcDirs("src", "branches/$environmentName/src")
      resources.srcDirs("resources", "branches/$environmentName/resources")
    }

    test {
      // Include default test sources/resources along with branch-specific overrides
      java.srcDirs("testSrc", "branches/$environmentName/testSrc")
      resources.srcDirs("testResources", "branches/$environmentName/testResources")
    }
  }
}

kotlin {
  sourceSets {
    main {
      kotlin.srcDirs("branches/$environmentName/src")
    }
    test {
      kotlin.srcDirs("branches/$environmentName/testSrc")
    }
  }
}

if (environmentName.toInt() >= 262) {
  // For 2026.2+ our Kotlin is compiled with `jvmTarget = 25` (see the KotlinCompile block below),
  // so our own Kotlin output is Java 25 bytecode. javac from older JDKs cannot read Java 25 class
  // files ("class file has wrong version 69.0, should be 65.0"), which breaks any module whose
  // Java sources reference Kotlin-compiled classes (e.g. hs-Python). So the Java toolchain must
  // match the Kotlin target and use JDK 25 as well, while keeping the Java 21 language level
  // (sourceCompatibility/targetCompatibility) common for all platform versions.
  java {
    toolchain {
      languageVersion = JavaLanguageVersion.of(25)
    }
  }
}

// It's not possible to use version catalogs in convention plugin as usual,
// so we have to get the catalog itself and libraries manually
// See https://docs.gradle.org/current/userguide/version_catalogs.html#sec:buildsrc-version-catalog
val libs = the<VersionCatalogsExtension>().named("libs")

dependencies {
  testImplementation(libs.findLibrary("junit").get())
  testImplementation(libs.findLibrary("openTest4J").get())
  testImplementation(libs.findLibrary("classgraph").get())
  testImplementationWithoutKotlin(libs.findLibrary("kotlin.test.junit").get())
  // Most modules reuse hs-core test classes through its `testOutput` configuration, which carries only the classes.
  // Base classes like `EduTestCase` need hs-core's own test dependencies at runtime, otherwise every test class fails
  // with `NoClassDefFoundError: okhttp3/mockwebserver/MockResponse`
  testImplementationWithoutKotlin(libs.findLibrary("mockwebserver").get())
  testImplementationWithoutKotlin(libs.findLibrary("mockk").get())
}

tasks {
  withType<JavaCompile> {
    // Prevents unexpected incremental compilation errors after changing value of `environmentName` property
    inputs.property("environmentName", providers.gradleProperty("environmentName"))
  }
  withType<KotlinCompile> {
    // Prevents unexpected incremental compilation errors after changing value of `environmentName` property
    inputs.property("environmentName", providers.gradleProperty("environmentName"))
    if (environmentName.toInt() >= 262) {
      // IntelliJ Platform 2026.2+ contains inline Kotlin APIs compiled to Java 25 bytecode.
      compilerOptions.jvmTarget = JvmTarget.JVM_25
      jvmTargetValidationMode.set(JvmTargetValidationMode.WARNING)
    }
  }

  processResources {
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
  }

  processTestResources {
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
  }

  register(VERIFY_CLASSES_TASK_NAME) {
    dependsOn(jar)
    // `verifyClasses` relies on resources from the current and `intellij-plugin` modules.
    // So, we need to be sure that all necessary recourses are already located in expected placed
    dependsOn(project(":intellij-plugin").tasks.jar)
    doLast {
      verifyClasses(project)
    }
  }
}

private fun parseManifest(file: File): Node {
  val node = XmlParser().parse(file)
  check(node.name() == "idea-plugin") {
    "Manifest file `$file` doesn't contain top-level `idea-plugin` attribute"
  }
  return node
}

private fun manifestFile(project: Project): File? {
  var filePath: String? = null
  // Some gradle projects are not modules from IDEA plugin point of view
  // because we use `include` for them inside manifests, i.e. they just a part of another module.
  // That's why we delegate manifest search to other projects in some cases
  when (project.path) {
    ":intellij-plugin" -> {
      filePath = "META-INF/plugin.xml"
    }

    ":intellij-plugin:hs-core" -> return manifestFile(project.parent!!)
    // Localization module is not supposed to have a plugin manifest.
    // Since it also is not supposed to have any code, only resources, no need to verify anything for it
    ":intellij-plugin:hs-localization" -> return null
  }

  val mainOutput = project.sourceSets.main.get().output
  val resourcesDir = mainOutput.resourcesDir ?: error("Failed to find resources dir for ${project.name}")

  if (filePath != null) {
    return resourcesDir.resolve(filePath).takeIf { it.exists() } ?: error("Failed to find manifest file for ${project.name} module")
  }
  val rootManifestFile = manifestFile(project(":intellij-plugin")) ?: error("Failed to find manifest file for :intellij-plugin module")
  val rootManifest = parseManifest(rootManifestFile)
  val children = ((rootManifest["content"] as? List<*>)?.single() as? Node)?.children()
                 ?: error("Failed to find module declarations in root manifest")
  return children.filterIsInstance<Node>()
           .flatMap { node ->
             if (node.name() != "module") return@flatMap emptyList()
             val name = node.attribute("name") as? String ?: return@flatMap emptyList()
             listOfNotNull(resourcesDir.resolve("$name.xml").takeIf { it.exists() })
           }.firstOrNull() ?: error("Failed to find manifest file for ${project.name} module")
}

private fun findModulePackage(project: Project): String? {
  val moduleManifest = manifestFile(project) ?: return null
  val node = parseManifest(moduleManifest)
  return node.attribute("package") as? String ?: error("Failed to find package for ${project.name}")
}

private fun verifyClasses(project: Project) {
  val pkg = findModulePackage(project) ?: return
  val expectedDir = pkg.replace('.', '/')
  // Packages the module explicitly opted out for, see `VERIFY_CLASSES_ALLOWED_PACKAGES`.
  val allowedDirs = (project.findProperty(VERIFY_CLASSES_ALLOWED_PACKAGES) as? String)
    .orEmpty()
    .split(',')
    .map { it.trim().replace('.', '/') }
    .filter { it.isNotEmpty() }

  var hasErrors = false
  for (classesDir in project.sourceSets.main.get().output.classesDirs) {
    val basePath = classesDir.toPath()
    for (file in classesDir.walk()) {
      if (file.isFile && file.extension == "class") {
        val relativePath = basePath.relativize(file.toPath())
        if (!relativePath.startsWith(expectedDir) && allowedDirs.none { relativePath.startsWith(it) }) {
          logger.error("Wrong package of `${relativePath.joinToString(".").removeSuffix(".class")}` class. Expected `$pkg`")
          hasErrors = true
        }
      }
    }
  }

  if (hasErrors) {
    throw GradleException("Classes with wrong package were found. See https://docs.google.com/document/d/1pOy-qNlGOJe6wftHVYHkH8sZOoAfav1fdGDPJgkQWJo")
  }

  verifyManifestClassReferences(project, pkg)
}

// Attributes of the module manifest which hold class names
private val CLASS_ATTRIBUTES = setOf(
  "implementation", "implementationClass", "serviceInterface", "serviceImplementation", "testServiceImplementation",
  "headlessImplementation", "interface", "beanClass", "class", "instance", "factoryClass", "topic"
)

/**
 * Checks that every class of the module package mentioned in its manifest is compiled into the module.
 *
 * The platform resolves such classes only at runtime, and a missing one (a wrong package or a source not compiled
 * for the current platform) fails the whole extension point.
 * Plugin Verifier doesn't catch it, as it can't know which attributes of custom extension points are class names.
 */
private fun verifyManifestClassReferences(project: Project, pkg: String) {
  val moduleManifest = manifestFile(project) ?: return
  val classesDirs = project.sourceSets.main.get().output.classesDirs.files

  val missingClasses = parseManifest(moduleManifest).depthFirst()
    .filterIsInstance<Node>()
    .flatMap { node -> node.attributes().map { (name, value) -> name.toString() to value.toString() } }
    .filter { (name, value) -> name in CLASS_ATTRIBUTES && value.startsWith("$pkg.") }
    .map { (_, className) -> className }
    .distinct()
    .filter { className ->
      val classFilePath = className.replace('.', '/') + ".class"
      classesDirs.none { it.resolve(classFilePath).exists() }
    }

  if (missingClasses.isNotEmpty()) {
    throw GradleException(
      "`${moduleManifest.name}` refers to classes not found in ${project.path}: ${missingClasses.joinToString()}"
    )
  }
}
