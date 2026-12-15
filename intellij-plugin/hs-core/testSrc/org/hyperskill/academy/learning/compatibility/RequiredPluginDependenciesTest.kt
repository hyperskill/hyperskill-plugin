package org.hyperskill.academy.learning.compatibility

import com.intellij.ide.plugins.IdeaPluginDescriptor
import com.intellij.ide.plugins.PluginXmlPathResolver
import com.intellij.ide.plugins.loadDescriptor
import com.intellij.openapi.extensions.PluginId
import com.intellij.openapi.util.io.FileUtil
import org.hyperskill.academy.learning.EduTestCase
import org.hyperskill.academy.learning.requiredDependencyIds
import org.junit.Test
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

/**
 * A course says that the IDE can't load a plugin it needs when a plugin that one depends on is turned off.
 * A descriptor names such a plugin in one of two ways, and the IDE keeps them apart.
 * The descriptors here are read by the IDE's own loader, so the tests fail when a platform starts to keep them differently
 */
class RequiredPluginDependenciesTest : EduTestCase() {

  /** The Go plugin needs JetBrains Ultimate this way */
  @Test
  fun `test plugin of the dependencies block`() {
    val plugin = loadPlugin(
      """
      <dependencies>
        <plugin id="$DEPENDENCY"/>
      </dependencies>
      """
    )
    assertEquals(setOf(PluginId.getId(DEPENDENCY)), plugin.requiredDependencyIds())
  }

  /** Node.js needs JetBrains Ultimate this way */
  @Test
  fun `test depends element`() {
    val plugin = loadPlugin("<depends>$DEPENDENCY</depends>")
    assertEquals(setOf(PluginId.getId(DEPENDENCY)), plugin.requiredDependencyIds())
  }

  @Test
  fun `test both ways in one descriptor`() {
    val plugin = loadPlugin(
      """
      <depends>$DEPENDENCY</depends>
      <dependencies>
        <plugin id="$OTHER_DEPENDENCY"/>
      </dependencies>
      """
    )
    assertEquals(setOf(PluginId.getId(DEPENDENCY), PluginId.getId(OTHER_DEPENDENCY)), plugin.requiredDependencyIds())
  }

  /** A plugin is loaded without its optional dependencies, so they don't explain why it isn't */
  @Test
  fun `test optional depends element`() {
    val plugin = loadPlugin(
      """<depends optional="true" config-file="optional.xml">$DEPENDENCY</depends>""",
      "optional.xml" to "<idea-plugin/>"
    )
    assertEquals(emptySet<PluginId>(), plugin.requiredDependencyIds())
  }

  private fun loadPlugin(dependencies: String, vararg extraFiles: Pair<String, String>): IdeaPluginDescriptor {
    val pluginDir = FileUtil.createTempDirectory("plugin", null).toPath()
    val metaInf = pluginDir.resolve("META-INF").createDirectories()
    metaInf.resolve("plugin.xml").writeText(
      """
      <idea-plugin>
        <id>org.hyperskill.academy.test.plugin</id>
        <name>Test plugin</name>
        ${dependencies.trimIndent()}
      </idea-plugin>
      """.trimIndent()
    )
    for ((name, text) in extraFiles) {
      metaInf.resolve(name).writeText(text)
    }
    return loadDescriptor(pluginDir, false, PluginXmlPathResolver.DEFAULT_PATH_RESOLVER) ?: error("The IDE didn't read the descriptor in $pluginDir")
  }

  companion object {
    private const val DEPENDENCY = "org.hyperskill.academy.test.dependency"
    private const val OTHER_DEPENDENCY = "org.hyperskill.academy.test.otherDependency"
  }
}
