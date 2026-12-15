package org.hyperskill.academy.python.learning.checker

import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ProjectRootManager
import com.jetbrains.python.sdk.pythonSdk
import org.hyperskill.academy.learning.EduNames.ENVIRONMENT_CONFIGURATION_LINK_PYTHON
import org.hyperskill.academy.learning.checker.EnvironmentChecker
import org.hyperskill.academy.learning.courseFormat.CheckResult
import org.hyperskill.academy.learning.courseFormat.CheckStatus
import org.hyperskill.academy.learning.courseFormat.UncheckedReason
import org.hyperskill.academy.learning.courseFormat.tasks.Task
import org.hyperskill.academy.python.learning.messages.EduPythonBundle

class PyEnvironmentChecker : EnvironmentChecker() {
  override fun getEnvironmentError(project: Project, task: Task): CheckResult? {
    if (project.pythonSdk != null) return null

    // Logged only when the check fails, so that a user's log shows which SDKs the project and the IDE had
    LOG.warn(noInterpreterDiagnostics(project))
    return CheckResult(
      CheckStatus.Unchecked,
      EduPythonBundle.message("error.no.python.interpreter", ENVIRONMENT_CONFIGURATION_LINK_PYTHON),
      uncheckedReason = UncheckedReason.NO_SDK
    )
  }

  private fun noInterpreterDiagnostics(project: Project): String = buildString {
    append("No Python interpreter for the project. ")
    append("ProjectRootManager.projectSdk = ${ProjectRootManager.getInstance(project).projectSdk.describe()}")
    for (module in ModuleManager.getInstance(project).modules) {
      append("; module ${module.name} pythonSdk = ${module.pythonSdk.describe()}")
    }
    append("; registered SDKs: ")
    append(ProjectJdkTable.getInstance().allJdks.joinToString { it.describe() }.ifEmpty { "none" })
  }

  private fun Sdk?.describe(): String = if (this == null) "none" else "$name at $homePath"

  companion object {
    private val LOG = logger<PyEnvironmentChecker>()
  }
}
