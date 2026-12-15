package org.hyperskill.academy.python.learning.newproject

import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.impl.ProjectJdkImpl
import com.intellij.testFramework.LightPlatformTestCase
import com.jetbrains.python.sdk.PythonSdkType

/**
 * The version reported with an attempt to install Python is the bare number, whatever the suggestion's version string looks like
 */
class PySdkInstallVersionTest : LightPlatformTestCase() {

  fun testVersionNumberIsTakenFromTheSuggestion() {
    assertEquals("3.12.10", PyCourseProjectGenerator.pythonVersionOf(sdkToInstall("Python 3.12.10")))
    assertEquals("3.13.1", PyCourseProjectGenerator.pythonVersionOf(sdkToInstall("3.13.1")))
  }

  fun testSuggestionWithoutVersion() {
    assertEquals("", PyCourseProjectGenerator.pythonVersionOf(sdkToInstall(null)))
  }

  private fun sdkToInstall(version: String?): Sdk = ProjectJdkImpl("Python", PythonSdkType.getInstance(), "", version)
}
