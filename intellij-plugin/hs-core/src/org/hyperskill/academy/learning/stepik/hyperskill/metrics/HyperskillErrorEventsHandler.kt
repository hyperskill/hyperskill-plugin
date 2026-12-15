package org.hyperskill.academy.learning.stepik.hyperskill.metrics

import com.intellij.openapi.Disposable
import com.intellij.openapi.diagnostic.ControlFlowException
import com.intellij.openapi.util.Disposer
import org.jetbrains.annotations.VisibleForTesting
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger

/**
 * Records every error that the plugin's code throws or logs as a Hyperskill event, see [HyperskillMetricsService.errorThrown].
 *
 * The IDE logs through `java.util.logging`: an error reaches its error dialog from a handler on the root logger,
 * so a handler next to that one sees the same errors
 */
class HyperskillErrorEventsHandler : Handler() {
  private val isPublishing = ThreadLocal.withInitial { false }

  init {
    level = Level.SEVERE
  }

  override fun publish(record: LogRecord) {
    if (record.level.intValue() < Level.SEVERE.intValue()) return
    val throwable = record.thrown ?: return
    if (throwable is ControlFlowException || isPublishing.get()) return

    isPublishing.set(true)
    try {
      val (exceptionClass, location) = findPluginError(throwable) ?: return
      HyperskillMetricsService.getInstance().errorThrown(exceptionClass, location)
    }
    catch (e: Throwable) {
      // Recording an error must not fail with another one: it would be logged and come back here
    }
    finally {
      isPublishing.set(false)
    }
  }

  override fun flush() {}

  override fun close() {}

  companion object {
    private const val PLUGIN_PACKAGE: String = "org.hyperskill.academy."
    private const val MAX_CAUSES: Int = 10

    fun install(parentDisposable: Disposable) {
      val handler = HyperskillErrorEventsHandler()
      val rootLogger = Logger.getLogger("")
      rootLogger.addHandler(handler)
      Disposer.register(parentDisposable) { rootLogger.removeHandler(handler) }
    }

    /**
     * Returns the class of the exception and the plugin's code that threw it, or `null` if the plugin's code is not involved.
     *
     * The innermost cause that passed through the plugin's code is taken: the exceptions around it only wrap it
     */
    @VisibleForTesting
    fun findPluginError(throwable: Throwable): Pair<String, String>? {
      val causes = generateSequence(throwable) { cause -> cause.cause?.takeIf { it !== cause } }.take(MAX_CAUSES)
      return causes.mapNotNull { cause ->
        val frame = cause.stackTrace.firstOrNull { it.className.startsWith(PLUGIN_PACKAGE) } ?: return@mapNotNull null
        cause.javaClass.name to "${frame.className}.${frame.methodName}:${frame.lineNumber}"
      }.lastOrNull()
    }
  }
}
