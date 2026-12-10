package org.hyperskill.academy.learning.compatibility

import org.hyperskill.academy.learning.courseFormat.PluginInfo

sealed class CourseCompatibility {
  data object Compatible : CourseCompatibility()
  data object IncompatibleVersion : CourseCompatibility()
  class PluginsRequired(val toInstallOrEnable: List<PluginInfo>) : CourseCompatibility()

  /**
   * Required plugins are installed and enabled, but the IDE didn't load them: plugins they depend on are turned off.
   * Free mode of IntelliJ IDEA turns off its Ultimate module, and Node.js with it.
   * The course doesn't offer to turn the dependencies on: one of them can be the IDE's paid edition.
   * Both lists hold the names of the plugins, as the IDE shows them.
   */
  class PluginsBlocked(val plugins: List<String>, val disabledDependencies: List<String>) : CourseCompatibility()

  data object Unsupported : CourseCompatibility()
}
