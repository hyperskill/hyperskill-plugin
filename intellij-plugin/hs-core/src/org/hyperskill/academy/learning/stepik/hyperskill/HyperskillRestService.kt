package org.hyperskill.academy.learning.stepik.hyperskill

import com.intellij.openapi.application.invokeAndWaitIfNeeded
import com.intellij.openapi.application.runInEdt
import com.intellij.openapi.ui.Messages
import com.intellij.util.io.origin
import io.netty.channel.ChannelHandlerContext
import io.netty.handler.codec.http.*
import org.hyperskill.academy.learning.*
import org.hyperskill.academy.learning.authUtils.*
import org.hyperskill.academy.learning.courseFormat.EduFormatNames.CODE_ARGUMENT
import org.hyperskill.academy.learning.courseFormat.EduFormatNames.HYPERSKILL
import org.hyperskill.academy.learning.courseFormat.ext.CourseValidationResult
import org.hyperskill.academy.learning.courseFormat.ext.PluginsRequired
import org.hyperskill.academy.learning.courseFormat.ext.ValidationErrorMessage
import org.hyperskill.academy.learning.courseGeneration.ProjectOpener
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.hyperskill.academy.learning.newproject.ui.showNotificationFromCourseValidation
import org.hyperskill.academy.learning.stepik.hyperskill.HyperskillRestService.Companion.ReLoginDialogResult.*
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillAccount
import org.hyperskill.academy.learning.stepik.hyperskill.api.HyperskillConnector
import org.hyperskill.academy.learning.stepik.hyperskill.api.User
import org.hyperskill.academy.learning.stepik.hyperskill.courseGeneration.*
import org.hyperskill.academy.learning.stepik.hyperskill.metrics.HyperskillMetricsService
import org.hyperskill.academy.learning.stepik.hyperskill.metrics.OpenInIdeOutcome
import org.hyperskill.academy.learning.stepik.hyperskill.settings.HyperskillSettings
import org.jetbrains.annotations.NonNls
import org.jetbrains.io.send
import java.io.IOException
import java.lang.reflect.InvocationTargetException

open class HyperskillRestService : OAuthRestService(HYPERSKILL) {

  @Throws(InterruptedException::class, InvocationTargetException::class)
  override fun isHostTrusted(request: FullHttpRequest, urlDecoder: QueryStringDecoder): Boolean {
    return if (request.method() === HttpMethod.GET
               // If isOriginAllowed is `false` check if it is a valid oAuth request with empty origin
               && ((isOriginAllowed(request) === OriginCheckResult.ALLOW || HyperskillConnector.getInstance()
        .isValidOAuthRequest(request, urlDecoder)))
    ) {
      true
    }
    else {
      super.isHostTrusted(request, urlDecoder)
    }
  }

  @Throws(IOException::class)
  override fun execute(
    urlDecoder: QueryStringDecoder,
    request: FullHttpRequest,
    context: ChannelHandlerContext
  ): String? {
    val uri = urlDecoder.uri()
    val hyperskillConnector = HyperskillConnector.getInstance()
    if (hyperskillConnector.getServicePattern("/info").matcher(uri).matches()) {
      sendPluginInfoResponse(request, context)
      return null
    }

    if (hyperskillConnector.getOAuthPattern("\\?error=(\\w+)").matcher(uri).matches()) {
      return sendErrorResponse(request, context, "Failed to login")
    }

    if (hyperskillConnector.getOAuthPattern().matcher(uri).matches()) {
      val code = getStringParameter(CODE_ARGUMENT, urlDecoder)!! // cannot be null because of pattern
      val success = hyperskillConnector.login(code)
      if (success) {
        LOG.info("$platformName: OAuth code is handled")
        sendRedirect(request, context, "$HYPERSKILL_URL/courses/")
        return null
      }
      return sendErrorResponse(request, context, "Failed to login using provided code")
    }

    if (hasOpenDialogs(EduNames.JBA)) {
      sendOk(request, context)
      return null
    }

    if (hyperskillConnector.getServicePattern("""\?$STAGE_ID=.+&$PROJECT_ID=.+""").matcher(uri).matches()) {
      val userId = getIntParameter(USER_ID, urlDecoder)
      return withHyperskillAuthorization(userId) { openStage(urlDecoder, request, context) }
    }

    if (hyperskillConnector.getServicePattern("""\?$STEP_ID=.+""").matcher(uri).matches()) {
      val userId = getIntParameter(USER_ID, urlDecoder)
      return withHyperskillAuthorization(userId) { openProblem(urlDecoder, request, context) }
    }

    sendStatus(HttpResponseStatus.BAD_REQUEST, false, context.channel())
    return "Unknown command: $uri"
  }

  override fun getServiceName(): String = HyperskillConnector.getInstance().oAuthServiceName

  override fun isOriginAllowed(request: HttpRequest): OriginCheckResult {
    val originAllowed = super.isOriginAllowed(request)
    if (originAllowed == OriginCheckResult.FORBID) {
      val origin = request.origin ?: return OriginCheckResult.FORBID
      return if (origin == HYPERSKILL_URL) OriginCheckResult.ALLOW
      else OriginCheckResult.ASK_CONFIRMATION
    }
    return originAllowed
  }

  private fun withHyperskillAuthorization(userId: Int, action: () -> String?): String? {
    val connector = HyperskillConnector.getInstance()
    return if (!connector.isLoggedIn()) {
      connector.doAuthorize({ action() }, authorizationPlace = AuthorizationPlace.WEBSITE)
      null
    }
    else {
      withUserIdCheck(userId) { action() }
    }
  }

  private fun withUserIdCheck(userId: Int, action: () -> String?): String? {
    if (userId == -1) return action()

    val localAccount = HyperskillSettings.INSTANCE.account
    if (localAccount == null) {
      val message = "Attempt to verify unauthorized user"
      LOG.warn(message)
      return message
    }
    if (localAccount.userInfo?.id == userId) {
      return action()
    }

    val browserAccount = HyperskillConnector.getInstance().getUser(userId).onError { error ->
      // Usually a network problem, not a plugin bug: tell the user instead of reporting an internal IDE error
      val message = "Failed to get Hyperskill user $userId: $error"
      LOG.warn(message)
      showError(ValidationErrorMessage(EduCoreBundle.message("hyperskill.accounts.check.failed")))
      return message
    }

    val reLoginAskResult = try {
      askToReLogin(localAccount, browserAccount)
    }
    catch (e: IllegalStateException) {
      LOG.error(e)
      return e.message
    }

    return when (reLoginAskResult) {
      YES -> {
        // logout
        HyperskillSettings.INSTANCE.account = null

        // login
        HyperskillConnector.getInstance().doAuthorize({ action() }, authorizationPlace = AuthorizationPlace.WEBSITE)
        null
      }

      NO -> action()
      CANCEL -> "Mismatching Hyperskill Accounts dialog has been canceled"
    }
  }

  private fun openProblem(urlDecoder: QueryStringDecoder, request: FullHttpRequest, context: ChannelHandlerContext): String? {
    val stepId = getIntParameter(STEP_ID, urlDecoder)
    val languageParameter = getStringParameter(LANGUAGE, urlDecoder)
    val language = languageParameter ?: getLanguageSelectedByUser().onError { error -> return error }
    val isLanguageSelectedByUser = languageParameter == null
    if (!HyperskillConnector.getInstance().isLoggedIn()) {
      error("Attempt to open step for unauthorized user")
    }
    // Problems are always opened in a separate problems project, so the project selected
    // on Hyperskill is irrelevant here and must not be requested: an extra API call slows
    // opening down and its failure would block opening the problem
    return openInIDE(HyperskillOpenStepRequest(stepId, language, isLanguageSelectedByUser), request, context)
  }

  private fun getLanguageSelectedByUser(): Result<String, String> {
    return invokeAndWaitIfNeeded {
      val dialog = HyperskillChooseLanguageDialog()
      if (!dialog.areLanguagesAvailable()) {
        showError(ValidationErrorMessage(EduCoreBundle.message("hyperskill.error.no.supported.languages")))
        return@invokeAndWaitIfNeeded Err("No available languages to choose")
      }
      if (!dialog.showAndGet()) {
        return@invokeAndWaitIfNeeded Err("You should select language to open the problem")
      }
      val requestLanguage = dialog.selectedLanguage().requestLanguage
      Ok(requestLanguage)
    }
  }

  private fun openStage(decoder: QueryStringDecoder, request: FullHttpRequest, context: ChannelHandlerContext): String? {
    val stageId = getIntParameter(STAGE_ID, decoder)
    val projectId = getIntParameter(PROJECT_ID, decoder)
    return openInIDE(HyperskillOpenProjectStageRequest(projectId, stageId), request, context)
  }

  private fun askToReLogin(localAccount: HyperskillAccount, browserAccount: User): ReLoginDialogResult {
    return getInEdt {
      requestFocus()
      val localUserName = localAccount.userInfo?.getFullName() ?: ""

      val dialogResult = Messages.showDialog(
        "<html>${
          EduCoreBundle.message(
            "hyperskill.accounts.are.different", localUserName,
            browserAccount.fullname
          )
        }</html>",
        EduCoreBundle.message("hyperskill.accounts.are.different.title"),
        arrayOf(
          EduCoreBundle.message("hyperskill.accounts.are.different.re.login", browserAccount.fullname),
          EduCoreBundle.message("hyperskill.accounts.are.different.continue", localUserName)
        ),
        0,
        null
      )
      ReLoginDialogResult.valueOf(dialogResult)
    }
  }

  private fun openInIDE(
    openInProjectRequest: HyperskillOpenRequest,
    request: FullHttpRequest,
    context: ChannelHandlerContext
  ): String? {
    LOG.info("Opening ${EduNames.JBA} project: $openInProjectRequest")
    val startTime = System.currentTimeMillis()
    val result = ProjectOpener.getInstance().open(HyperskillOpenInIdeRequestHandler, openInProjectRequest)
    HyperskillMetricsService.getInstance().openInIdeFinished(
      openInProjectRequest,
      OpenInIdeOutcome.of(result),
      OpenInIdeOutcome.failureReason(result),
      System.currentTimeMillis() - startTime
    )
    return when (result) {
      is Ok -> {
        sendOk(request, context)
        LOG.info("${EduNames.JBA} project opened: $openInProjectRequest")
        null
      }

      is Err -> {
        val validationResult = result.error
        val message = validationResult.message
        LOG.warn(message)
        // For PluginsRequired, return OK so Hyperskill doesn't show error in browser.
        // The user will see a dialog in IDE that installs and enables the plugins.
        if (validationResult is PluginsRequired) {
          sendOk(request, context)
          // This is a Netty thread: the window calls and the dialog's modal progress need the EDT
          runInEdt {
            requestFocus()
            showError(validationResult)
          }
        }
        else {
          showError(validationResult)
          sendStatus(HttpResponseStatus.NOT_FOUND, false, context.channel())
        }
        message
      }
    }
  }

  private fun showError(validationResult: CourseValidationResult) {
    showNotificationFromCourseValidation(validationResult, EduNames.JBA)
  }

  override fun isAccessible(request: HttpRequest): Boolean = isHyperskillSupportAvailable()

  companion object {
    // Parameters
    @NonNls
    private const val LANGUAGE: String = "language"

    @NonNls
    private const val PROJECT_ID: String = "project_id"

    @NonNls
    private const val STAGE_ID: String = "stage_id"

    @NonNls
    private const val STEP_ID: String = "step_id"

    @NonNls
    private const val USER_ID: String = "user_id"

    private enum class ReLoginDialogResult(private val result: Int) {
      YES(0), NO(1), CANCEL(-1);

      companion object {
        fun valueOf(value: Int): ReLoginDialogResult = values().find { it.result == value } ?: error("Unexpected value: $value")
      }
    }
  }
}
