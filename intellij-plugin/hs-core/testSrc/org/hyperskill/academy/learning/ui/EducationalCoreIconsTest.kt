package org.hyperskill.academy.learning.ui

import com.intellij.ide.ui.IconMapLoader
import com.intellij.ide.ui.IconMapperBean
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.IconLoader
import com.intellij.ui.icons.CachedImageIcon
import kotlinx.coroutines.runBlocking
import org.hyperskill.academy.EducationalCoreIcons
import org.hyperskill.academy.learning.EduTestCase
import org.junit.Assert
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.lang.reflect.Modifier
import javax.swing.Icon

@Suppress("Junit4RunWithInspection")
@RunWith(Parameterized::class)
class EducationalCoreIconsTest(
  private val icon: CachedImageIcon,
  @Suppress("unused") private val name: String
) : EduTestCase() {
  @Test
  fun `test icon path is correct`() {
    val mappings = loadIconMappings(project)

    val iconPath = icon.originalPath ?: error("Can't get original path of icon")
    doTest(iconPath)

    if (icon in excludedFromMappings) return

    val expUIIconPath = mappings[iconPath.trimStart('/')]
    Assert.assertNotNull("Path for icon ($iconPath) in new UI is null", expUIIconPath)

    if (expUIIconPath != null) {
      doTest(expUIIconPath)
    }
  }

  private fun doTest(path: String) {
    if (!path.endsWith(".svg") && !path.endsWith(".png")) {
      error("Path should end with .svg or .png : $path")
    }

    Assert.assertTrue("$path doesn't exist in resources folder", iconExists(path))
  }

  companion object {
    private val aClass = EducationalCoreIcons::class.java

    /**
     * Loads the icon mappings the platform has for this plugin's classloader, `EduToolsIconMappings.json` among them,
     * as a map from an old UI icon path to its new UI icon path.
     * An entry that maps one new UI icon to several old UI icons becomes several entries.
     * In tests, the mappings of other plugins that share the classloader are in the map too.
     */
    internal fun loadIconMappings(project: Project): Map<String, String> {
      // Find plugin by checking for either "org.hyperskill.academy.core" (module name)
      // or "org.hyperskill.academy" (main plugin when running tests from main project)
      val pluginClassLoader = IconMapperBean.EP_NAME.filterableLazySequence()
        .firstOrNull { it.pluginDescriptor.name == "org.hyperskill.academy.core" }
        ?.pluginDescriptor
        ?.pluginClassLoader
        ?: IconMapperBean.EP_NAME.filterableLazySequence()
          .firstOrNull { it.pluginDescriptor.pluginId?.idString == "org.hyperskill.academy" }
          ?.pluginDescriptor
          ?.pluginClassLoader
        ?: aClass.classLoader  // Fallback to the icons class's classloader

      @Suppress("SSBasedInspection")
      val mappings = runBlocking { project.service<IconMapLoader>().doLoadIconMapping() }[pluginClassLoader]
                     ?: emptyMap()  // Return empty map if no mappings found instead of error
      return mappings
    }

    internal fun iconExists(path: String): Boolean = (IconLoader.getIcon(path, aClass) as CachedImageIcon).url != null

    @JvmStatic
    @Parameterized.Parameters(name = "{1}")
    fun icons(): Collection<Array<Any>> = getIconPathsFromClass(aClass).map { arrayOf(it.icon, it.name) }

    /**
     * List of icons that should be ignored during the check for mapping to the new UI icon,
     * because they have already been created for the new UI
     */
    private val excludedFromMappings = listOf(
      EducationalCoreIcons.Actions.IgnoreSyncFile,
      EducationalCoreIcons.Actions.Hint,
      EducationalCoreIcons.CourseCreator.GuidedProject,
      EducationalCoreIcons.CourseCreator.GuidedProjectSelected,
      EducationalCoreIcons.CourseCreator.SimpleLesson,
      EducationalCoreIcons.CourseCreator.SimpleLessonSelected,
      EducationalCoreIcons.CourseView.SyncFilesModInfo,
      EducationalCoreIcons.CourseView.SyncFilesModWarning,
      EducationalCoreIcons.Language.CSharp,
      EducationalCoreIcons.Submission.TaskFailed,
      EducationalCoreIcons.Submission.TaskFailedHighContrast,
      EducationalCoreIcons.Submission.TaskSolved,
      EducationalCoreIcons.Submission.TaskSolvedHighContrast,
      EducationalCoreIcons.DOT,
      EducationalCoreIcons.CourseCreator.NewTask,
      EducationalCoreIcons.CourseCreator.NewLesson
    )

    private fun getIconPathsFromClass(aClass: Class<*>): Collection<EduIconTestData> {
      val result = mutableListOf<EduIconTestData>()

      aClass.declaredFields
        .filter { field ->
          Icon::class.java.isAssignableFrom(field.type) && Modifier.isStatic(field.modifiers) && Modifier.isFinal(field.modifiers)
        }
        .forEach { field ->
          val icon = field.apply { isAccessible = true }.get(null) as? CachedImageIcon
          if (icon != null) {
            result.add(EduIconTestData(icon, field.name))
          }
        }

      aClass.declaredClasses.forEach { innerClass ->
        result.addAll(getIconPathsFromClass(innerClass))
      }

      return result
    }

    data class EduIconTestData(
      val icon: CachedImageIcon,
      val name: String
    )
  }
}