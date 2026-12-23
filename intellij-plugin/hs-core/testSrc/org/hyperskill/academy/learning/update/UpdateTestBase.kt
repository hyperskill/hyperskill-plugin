package org.hyperskill.academy.learning.update

import com.intellij.testFramework.runInEdtAndWait
import com.intellij.util.ui.UIUtil
import kotlinx.coroutines.runBlocking
import org.hyperskill.academy.learning.actions.navigate.NavigationTestBase
import org.hyperskill.academy.learning.courseFormat.copy
import org.hyperskill.academy.learning.courseFormat.copyFileContents
import org.hyperskill.academy.learning.courseFormat.hyperskill.HyperskillCourse
import org.hyperskill.academy.learning.stepik.hyperskill.update.HyperskillProjectUpdater

abstract class UpdateTestBase : NavigationTestBase() {
  protected lateinit var localCourse: HyperskillCourse

  abstract fun initiateLocalCourse()

  override fun runInDispatchThread(): Boolean = false

  protected fun updateCourse(remoteCourse: HyperskillCourse, isShouldBeUpdated: Boolean = true) {
    val updater = HyperskillProjectUpdater(project, localCourse)
    val updates = updater.collect(remoteCourse)
    assertEquals("Updates are" + (if (isShouldBeUpdated) " not" else "") + " available", isShouldBeUpdated, updates.isNotEmpty())
    val isUpdateSucceed = runBlocking {
      try {
        updater.update(remoteCourse)
        true
      }
      catch (e: Exception) {
        LOG.error(e)
        false
      }
    }
    // Update may trigger async operations via invokeLater (e.g., file system events).
    // Process all pending EDT events to ensure those complete before test assertions.
    runInEdtAndWait {
      UIUtil.dispatchAllInvocationEvents()
    }
    if (isShouldBeUpdated) {
      assertTrue("Update failed", isUpdateSucceed)
    }
  }

  protected fun toRemoteCourse(changeCourse: HyperskillCourse.() -> Unit): HyperskillCourse =
    localCourse.copy().apply {
      additionalFiles = localCourse.additionalFiles
      copyFileContents(localCourse, this)
      changeCourse()
      init(false)
    }
}
