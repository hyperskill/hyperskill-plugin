package org.hyperskill.academy.learning.authUtils

import com.fasterxml.jackson.databind.ObjectMapper
import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.wm.IdeFrame
import com.intellij.openapi.wm.WindowManager
import com.intellij.ui.AppIcon
import io.netty.buffer.Unpooled
import io.netty.channel.ChannelHandlerContext
import io.netty.handler.codec.http.FullHttpRequest
import io.netty.handler.codec.http.HttpResponse
import org.hyperskill.academy.learning.EduNames
import org.hyperskill.academy.learning.getInEdt
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.hyperskill.academy.learning.pluginVersion
import org.jetbrains.io.addNoCache
import org.jetbrains.io.response
import org.jetbrains.io.send
import java.io.IOException
import java.nio.charset.StandardCharsets

fun hasOpenDialogs(platformName: String): Boolean {
  val hasOpenDialogs = getInEdt(modalityState = ModalityState.any()) { ModalityState.current() != ModalityState.nonModal() }
  if (hasOpenDialogs) {
    // Not waited for: the request would wait until the learner closes the message, and the browser with it
    ApplicationManager.getApplication().invokeLater({
      requestFocus()
      Messages.showInfoMessage(
        EduCoreBundle.message("rest.service.modal.dialogs.message", platformName),
        EduCoreBundle.message("rest.service.modal.dialogs.title", platformName)
      )
    }, ModalityState.any())
  }
  return hasOpenDialogs
}

// We have to use visible frame here because project is not yet created
// See `com.intellij.ide.impl.ProjectUtil.focusProjectWindow` implementation for more details
fun requestFocus() {
  val frame = WindowManager.getInstance().findVisibleFrame()
  if (frame is IdeFrame) {
    AppIcon.getInstance().requestFocus(frame as IdeFrame)
  }
  frame?.toFront()
}

fun sendPluginInfoResponse(request: FullHttpRequest, context: ChannelHandlerContext) {
  val appInfo = ApplicationInfo.getInstance()
  createResponse(
    ObjectMapper().writeValueAsString(
      PluginInfo(
        "${appInfo.versionName} ${appInfo.fullVersion}",
        pluginVersion(EduNames.PLUGIN_ID)
      )
    )
  )
    .send(context.channel(), request)
}

@Throws(IOException::class)
fun createResponse(template: String): HttpResponse {
  val response = response("text/html", Unpooled.wrappedBuffer(template.toByteArray(StandardCharsets.UTF_8)))
  response.addNoCache()
  response.headers()["X-Frame-Options"] = "Deny"
  return response
}

private data class PluginInfo(val version: String?, val edutools: String?)