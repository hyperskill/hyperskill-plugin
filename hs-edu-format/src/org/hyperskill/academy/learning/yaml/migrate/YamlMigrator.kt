package org.hyperskill.academy.learning.yaml.migrate

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import org.hyperskill.academy.learning.courseFormat.Course
import org.hyperskill.academy.learning.courseFormat.Lesson
import org.hyperskill.academy.learning.courseFormat.StudyItem
import org.hyperskill.academy.learning.courseFormat.logger
import org.hyperskill.academy.learning.yaml.InjectableValueKey
import org.hyperskill.academy.learning.yaml.YamlMapper.CURRENT_YAML_VERSION
import org.hyperskill.academy.learning.yaml.format.YamlMixinNames.YAML_VERSION
import org.hyperskill.academy.learning.yaml.getEduValue
import org.hyperskill.academy.learning.yaml.setEduValue
import org.jetbrains.annotations.TestOnly

/**
 * YAML version is added to an [ObjectMapper] after it has migrated a course.
 * The information about the YAML version of the course is then used to migrate all other study items.
 */
val YAML_VERSION_MAPPER_KEY = InjectableValueKey<Int>("yaml_version")

/**
 * The YAML version of a course written by a newer plugin, as it was before [YamlMigrator.migrateCourse] downgraded it.
 * [YAML_VERSION_MAPPER_KEY] then holds the downgraded version, so this key is the only record that the course is newer.
 * It is not set for a course the plugin supports.
 */
val NEWER_COURSE_YAML_VERSION_MAPPER_KEY = InjectableValueKey<Int>("newer_course_yaml_version")

class YamlMigrator(private val mapper: ObjectMapper) {

  init {
    mapper.mapperSetupForTests()
  }

  private fun getInitialYamlVersion(): Int? = mapper.getEduValue(YAML_VERSION_MAPPER_KEY)

  fun needMigration(): Boolean {
    val yamlVersion = getInitialYamlVersion()
    return yamlVersion != null && yamlVersion < currentYamlVersion
  }

  /**
   * Migrates tree of the course config, populates the mapper with the original YAML version
   */
  fun migrateCourse(configTree: ObjectNode): ObjectNode {
    val yamlVersion = configTree.get(YAML_VERSION)?.asInt(0) ?: 0

    // Handle courses created with newer plugin versions (backward compatibility)
    if (yamlVersion > currentYamlVersion) {
      logger<YamlMigrator>().warning(
        "Course YAML version ($yamlVersion) is newer than the supported version ($currentYamlVersion). " +
        "The course will be loaded with compatibility mode. " +
        "Some features from the newer plugin version may not be available. " +
        "The YAML version will be automatically downgraded to $currentYamlVersion."
      )

      // Downgrade YAML version to current supported version
      // This is safe because Jackson is configured with FAIL_ON_UNKNOWN_PROPERTIES = false
      configTree.put(YAML_VERSION, currentYamlVersion)
      mapper.setEduValue(YAML_VERSION_MAPPER_KEY, currentYamlVersion)
      mapper.setEduValue(NEWER_COURSE_YAML_VERSION_MAPPER_KEY, yamlVersion)

      // No migration steps needed - just use the current version
      return configTree
    }

    mapper.setEduValue(YAML_VERSION_MAPPER_KEY, yamlVersion)

    return runMigrationSteps(configTree) {
      migrateCourse(mapper, it)
    }
  }

  fun migrateSection(configTree: ObjectNode, parentCourse: Course, sectionFolder: String): ObjectNode = runMigrationSteps(configTree) {
    migrateSection(mapper, it, parentCourse, sectionFolder)
  }

  fun migrateLesson(configTree: ObjectNode, parentItem: StudyItem, lessonFolder: String): ObjectNode = runMigrationSteps(configTree) {
    migrateLesson(mapper, it, parentItem, lessonFolder)
  }

  fun migrateTask(configTree: ObjectNode, parentLesson: Lesson, taskFolder: String): ObjectNode = runMigrationSteps(configTree) {
    migrateTask(mapper, it, parentLesson, taskFolder)
  }

  private fun runMigrationSteps(configTree: ObjectNode, migrateItem: YamlMigrationStep.(ObjectNode) -> ObjectNode): ObjectNode {
    val yamlVersion = getInitialYamlVersion()
    if (yamlVersion == null) {
      LOG.severe("Failed to get current yaml version to migrate an item")
      return configTree
    }

    var migratedConfig = configTree
    for (version in yamlVersion + 1..currentYamlVersion) {
      val nextStep = migrationSteps[version] ?: continue
      migratedConfig = nextStep.migrateItem(migratedConfig)
    }

    return migratedConfig
  }

  companion object {
    private val LOG = logger<YamlMigrator>()

    private var migrationSteps: Map<Int, YamlMigrationStep> = mapOf(
      1 to ToVersion1Step,
      2 to ToVersion2StepAddAdditionalFiles
    )

    // The following values and methods allow overriding migrator behavior in tests
    private var currentYamlVersion = CURRENT_YAML_VERSION
    private var mapperSetupForTests: ObjectMapper.() -> Unit = {}

    @TestOnly
    fun withMigrationSteps(
      steps: Map<Int, YamlMigrationStep>,
      mapperSetup: ObjectMapper.() -> Unit = {},
      action: () -> Unit
    ) {
      val storedMigrationSteps = migrationSteps
      val storedCurrentYamlVersion = currentYamlVersion
      val storedMapperSetup = mapperSetupForTests

      migrationSteps = steps
      currentYamlVersion = steps.keys.maxOrNull() ?: 0
      mapperSetupForTests = mapperSetup

      try {
        action()
      }
      finally {
        migrationSteps = storedMigrationSteps
        currentYamlVersion = storedCurrentYamlVersion
        mapperSetupForTests = storedMapperSetup
      }
    }
  }
}