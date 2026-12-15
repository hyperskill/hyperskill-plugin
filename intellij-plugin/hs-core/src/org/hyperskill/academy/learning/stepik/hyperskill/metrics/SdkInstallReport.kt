package org.hyperskill.academy.learning.stepik.hyperskill.metrics

import org.hyperskill.academy.learning.courseFormat.Course
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Reports one attempt to install an SDK the course needs, a JDK or a Python interpreter, as an `sdk_install` event.
 *
 * Create it when the attempt starts: the event carries how long it took.
 * Only the first outcome counts. A failure is reported where its cause is known, and the vaguer failure the caller sees
 * afterwards must not replace it.
 */
class SdkInstallReport(private val course: Course?, private val sdk: String, private val sdkVersion: String) {
  private val startedAt = System.currentTimeMillis()
  private val finished = AtomicBoolean(false)

  fun installed() = finish(SdkInstallOutcome.INSTALLED, null)

  fun failed(reason: String) = finish(SdkInstallOutcome.FAILED, reason)

  fun canceled() = finish(SdkInstallOutcome.CANCELED, null)

  private fun finish(outcome: SdkInstallOutcome, reason: String?) {
    if (!finished.compareAndSet(false, true)) return
    val duration = System.currentTimeMillis() - startedAt
    HyperskillMetricsService.getInstance().sdkInstallFinished(course, sdk, sdkVersion, outcome, reason, duration)
  }

  companion object {
    const val JDK: String = "jdk"
    const val PYTHON: String = "python"

    /** The JDK feed has no build of the required version */
    const val NOT_OFFERED: String = "not_offered"

    const val DOWNLOAD_FAILED: String = "download_failed"

    /** The SDK was downloaded, but the IDE couldn't add it to its SDKs */
    const val REGISTER_FAILED: String = "register_failed"

    /** The Python plugin's installer failed or was stopped: the plugin can't tell these apart */
    const val INSTALL_FAILED: String = "install_failed"
  }
}

enum class SdkInstallOutcome(val code: String) {
  INSTALLED("installed"),
  FAILED("failed"),
  CANCELED("canceled")
}
