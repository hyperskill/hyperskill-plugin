package org.hyperskill.academy.learning.api

import com.intellij.openapi.diagnostic.Logger
import com.intellij.util.Urls
import com.intellij.util.io.origin
import io.netty.handler.codec.http.FullHttpRequest
import io.netty.handler.codec.http.QueryStringDecoder
import org.apache.commons.codec.binary.Base64
import org.apache.http.client.utils.URIBuilder
import org.hyperskill.academy.learning.EduBrowser
import org.hyperskill.academy.learning.EduLogInListener
import org.hyperskill.academy.learning.EduTestAware
import org.hyperskill.academy.learning.authUtils.*
import org.hyperskill.academy.learning.courseFormat.UserInfo
import org.hyperskill.academy.learning.isUnitTestMode
import org.hyperskill.academy.learning.messages.EduCoreBundle
import org.hyperskill.academy.learning.network.executeCall
import org.hyperskill.academy.learning.network.executeHandlingExceptions
import org.hyperskill.academy.learning.notification.EduNotificationManager
import org.hyperskill.academy.learning.onError
import org.jetbrains.ide.BuiltInServerManager
import org.jetbrains.annotations.TestOnly
import org.jetbrains.ide.RestService
import java.net.HttpURLConnection.*
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import kotlin.text.Charsets.US_ASCII

/**
 * Base class for OAuthConnectors using [Authorization Code Flow with Proof Key for Code Exchange (PKCE)](https://auth0.com/docs/get-started/authentication-and-authorization-flow/authorization-code-flow-with-proof-key-for-code-exchange-pkce)
 */
abstract class EduOAuthCodeFlowConnector<Account : OAuthAccount<*>, SpecificUserInfo : UserInfo> :
  EduLoginConnector<Account, SpecificUserInfo>(), EduTestAware {
  protected open val redirectHost = "localhost"

  protected open val baseOAuthTokenUrl: String = "oauth2/token/"

  private var state: String = generateSafeRandomString()

  // change to private after LinkedIn secret removed
  protected var codeVerifier: String = generateSafeRandomString()
  private var codeChallenge: String? = null

  /**
   * The page that asks the learner to authorize the IDE.
   * With [signUp] the learner has said they have no account yet, see [doSignUp]
   */
  protected abstract fun authorizationUrlBuilder(signUp: Boolean): URIBuilder

  /**
   * Must be changed only with synchronization
   */
  private var postLoginActions: List<Runnable>? = null

  /**
   * Must be changed only with synchronization
   */
  private var submissionTabListener: EduLogInListener? = null

  /**
   * The login started by [doAuthorize] that hasn't succeeded yet, reported by [loginFinished] once it does.
   * Kept apart from [authorizationPlace], which a logout also sets and clears.
   * Must be changed only with synchronization
   */
  private var pendingLogin: PendingLogin? = null

  private class PendingLogin(val place: AuthorizationPlace, val startedAt: Long, val attempts: Int, val signUp: Boolean)

  override fun doAuthorize(
    vararg postLoginActions: Runnable,
    authorizationPlace: AuthorizationPlace
  ) {
    startAuthorization(postLoginActions.asList(), authorizationPlace, signUp = false)
  }

  /**
   * The same as [doAuthorize] for a learner who said they have no account yet.
   * It opens the same page: the website can't show its sign-up form to a learner who is already logged in there,
   * so [authorizationUrlBuilder] only marks the page as opened to sign up
   */
  fun doSignUp(
    vararg postLoginActions: Runnable,
    authorizationPlace: AuthorizationPlace
  ) {
    startAuthorization(postLoginActions.asList(), authorizationPlace, signUp = true)
  }

  @Synchronized
  private fun startAuthorization(postLoginActions: List<Runnable>, authorizationPlace: AuthorizationPlace, signUp: Boolean) {
    LOG.info("Authorization (signUp=$signUp) called for $platformName from $authorizationPlace")
    // Unit tests use completely different port and
    // `OAuthUtils.checkBuiltinPortValid()` always returns false here since it relies only on the default production port number
    if (!isUnitTestMode && !OAuthUtils.checkBuiltinPortValid()) {
      LOG.warn("doAuthorize aborted: built-in port is not valid")
      return
    }

    this.authorizationPlace = authorizationPlace
    pendingLogin = PendingLogin(authorizationPlace, System.currentTimeMillis(), (pendingLogin?.attempts ?: 0) + 1, signUp)
    setPostLoginActions(postLoginActions)
    val url = generateAuthorizationUrl(signUp)
    LOG.info("Opening authorization URL in browser for $platformName")
    EduBrowser.getInstance().browse(url.toString())
  }

  /**
   * @param postLoginActions - actions to be happened after successful authorization
   * this could be actions to update some UI e.x. to hide panels with login offering messages
   * on every doAuthorize call these actions are being rewritten
   */
  @Synchronized
  protected open fun setPostLoginActions(postLoginActions: List<Runnable>) {
    this.postLoginActions = postLoginActions
  }

  /**
   * @param logInListener - listener to update submissions list and
   * [org.hyperskill.academy.learning.submissions.SubmissionsTab]
   */
  @Synchronized
  fun setSubmissionTabListener(logInListener: EduLogInListener) {
    submissionTabListener = logInListener
  }

  /**
   * Designed to be called in a single place `*Settings.setAccount` for every platform
   * @see org.hyperskill.academy.learning.EduSettings.user
   */
  @Synchronized
  fun notifyUserLoggedIn() {
    LOG.info("User logged in to $platformName, executing ${postLoginActions?.size ?: 0} post-login actions")
    postLoginActions?.forEach {
      it.run()
    }
    submissionTabListener?.userLoggedIn()
    // The account is also set when the IDE loads it at startup: that is not a login
    pendingLogin?.let { loginFinished(it.place, System.currentTimeMillis() - it.startedAt, it.attempts, it.signUp) }
    pendingLogin = null
    authorizationPlace = null
  }

  /**
   * Called once a login started by [doAuthorize] has succeeded.
   * [durationMs] is the time since the last [doAuthorize], mostly spent in the browser;
   * [attempts] counts the logins started since the previous one that succeeded, this one included;
   * [signUp] tells whether the last of them was started with [doSignUp]
   */
  protected open fun loginFinished(place: AuthorizationPlace, durationMs: Long, attempts: Int, signUp: Boolean) {}

  /**
   * Designed to be called in a single place `*Settings.setAccount` for every platform
   * @see org.hyperskill.academy.learning.EduSettings.user
   */
  @Synchronized
  fun notifyUserLoggedOut() {
    LOG.info("User logged out from $platformName")
    submissionTabListener?.userLoggedOut()
    authorizationPlace = null
  }

  @TestOnly
  @Synchronized
  override fun cleanUpState() {
    pendingLogin = null
  }

  /**
   * Must be synchronized to avoid race condition
   * `receivedState` MUST BE COMPARED with the `state` before any action performed
   */
  abstract fun login(code: String): Boolean

  @Synchronized
  fun doLogout(authorizationPlace: AuthorizationPlace = AuthorizationPlace.UNKNOWN) {
    LOG.info("doLogout called for $platformName from $authorizationPlace")
    this.authorizationPlace = authorizationPlace
    account = null
  }

  protected fun getRedirectUri(): String {
    val currentPort = BuiltInServerManager.getInstance().port
    return Urls.newHttpUrl("$redirectHost:${currentPort}", oAuthServicePath).toString()
  }

  private fun getNewTokens(): TokenInfo {
    val currentAccount = account ?: error("No logged-in user")
    val refreshToken = currentAccount.getRefreshToken() ?: error("Refresh token is null")
    val response = getEduOAuthEndpoints()
      .refreshTokens(baseOAuthTokenUrl, OAuthUtils.GrantType.REFRESH_TOKEN, clientId, refreshToken)
      .executeCall().onError { error(EduCoreBundle.message("error.failed.to.refresh.tokens")) }
    if (response.isSuccessful) return response.body() ?: error("Failed to refresh token")

    // logout the user if the server did not accept Hyperskill refresh token
    if (response.code() in BROKEN_TOKEN_RESPONSE_CODES && response.errorBody()?.string() == "{\"error\": \"invalid_grant\"}") {
      doLogout()
      EduNotificationManager.showErrorNotification(
        title = @Suppress("DialogTitleCapitalization") EduCoreBundle.message("error.authorization.error"),
        content = EduCoreBundle.message("notification.hyperskill.no.next.activity.login.content")
      )
    }
    error("Failed to refresh token")
  }

  // remove open when LinkedIn secret removed
  protected open fun retrieveLoginToken(code: String, redirectUri: String, codeVerifierFieldName: String = "code_verifier"): TokenInfo? {
    val codeVerifierField = mapOf(codeVerifierFieldName to codeVerifier)
    val response = getEduOAuthEndpoints()
      .getTokens(baseOAuthTokenUrl, clientId, redirectUri, code, OAuthUtils.GrantType.AUTHORIZATION_CODE, codeVerifierField)
      .executeHandlingExceptions()
    return response?.body()
  }

  open fun refreshTokens() {
    //synchronized block needed here because a number of threads can try to refresh tokens at the same time (e.g. 15 for Stepik startup
    // which causes tokens corruption
    synchronized(this) {
      val currentAccount = account ?: return
      LOG.info("Refreshing tokens for $platformName")
      val startTime = System.currentTimeMillis()
      val tokens = getNewTokens()
      currentAccount.tokenExpiresIn = tokens.expiresIn
      currentAccount.saveTokens(tokens)
      LOG.info("Successfully refreshed tokens for $platformName in ${System.currentTimeMillis() - startTime}ms")
    }
  }

  override fun getCurrentUserInfo(): SpecificUserInfo? {
    val currentAccount = account ?: return null
    return getUserInfo(currentAccount, currentAccount.getAccessToken())
  }

  abstract fun getUserInfo(account: Account, accessToken: String?): SpecificUserInfo?

  override fun getFreshAccessToken(userAccount: Account?, accessToken: String?): String? {
    return if (!isUnitTestMode && userAccount != null && !userAccount.isUpToDate()) {
      refreshTokens()
      account?.getAccessToken()
    }
    else {
      accessToken
    }
  }

  private fun generateAuthorizationUrl(signUp: Boolean): URI {
    state = generateSafeRandomString()
    codeVerifier = generateSafeRandomString()

    val bytes = codeVerifier.toByteArray(US_ASCII)
    val md = MessageDigest.getInstance("SHA-256")
    val digest = md.digest(bytes)
    codeChallenge = Base64.encodeBase64URLSafeString(digest)

    return authorizationUrlBuilder(signUp)
      .addParameter(STATE, state)
      .addParameter("code_challenge", codeChallenge)
      .addParameter("code_challenge_method", "S256")
      .build()
  }

  private fun generateSafeRandomString(): String {
    val sr = SecureRandom()
    val bytes = ByteArray(32)
    sr.nextBytes(bytes)
    return Base64.encodeBase64URLSafeString(bytes)
  }

  fun isValidOAuthRequest(request: FullHttpRequest, urlDecoder: QueryStringDecoder): Boolean {
    val origin = request.origin
    if (origin.isNullOrEmpty()) return RestService.getStringParameter(STATE, urlDecoder) == state
    LOG.warn("RestService got request with empty origin")
    return false
  }

  protected inline fun <reified Endpoints> getEndpoints(): Endpoints {
    return getEndpoints(accessToken = account?.getAccessToken())
  }

  companion object {
    private val LOG = Logger.getInstance(EduOAuthCodeFlowConnector::class.java)
    private val BROKEN_TOKEN_RESPONSE_CODES = arrayOf(HTTP_BAD_REQUEST, HTTP_FORBIDDEN, HTTP_UNAUTHORIZED)
  }
}