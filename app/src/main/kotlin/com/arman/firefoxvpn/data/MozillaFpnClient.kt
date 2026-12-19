package com.arman.firefoxvpn.data

import com.arman.firefoxvpn.model.AccountQuota
import com.arman.firefoxvpn.model.CoreSettings
import com.arman.firefoxvpn.model.FailureCode
import com.arman.firefoxvpn.model.Location
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

sealed class FxaLoginResult {
    data class Authenticated(
        val email: String,
        val sessionToken: String,
        val accessToken: String,
        val refreshToken: String = "",
        val proxyPassJwt: String,
        val proxyEndpoint: String,
        val quota: AccountQuota,
    ) : FxaLoginResult()

    data class NeedsVerification(
        val email: String,
        val sessionToken: String,
        val method: String,
    ) : FxaLoginResult()

    data class NeedsUnblock(
        val email: String,
        val message: String,
    ) : FxaLoginResult()

    data class Error(
        val message: String,
        val failureCode: String = FailureCode.OTHER,
    ) : FxaLoginResult()
}

data class FpnTokenResponse(
    val ok: Boolean,
    val jwt: String = "",
    val endpoint: String = "",
    val quota: AccountQuota = AccountQuota(),
    val failureCode: String = "",
    val error: String = "",
    val httpCode: Int = 0,
    val authInvalid: Boolean = false,
)

/**
 * Pure Kotlin client for Firefox Accounts (FxA v1 QuickStretched authPW + Hawk signing + OAuth PKCE)
 * and Mozilla IP Protection / Guardian FPN token & quota endpoints.
 */
object MozillaFpnClient {
    private const val FXA_API = "https://api.accounts.firefox.com/v1"
    private const val FXA_OAUTH = "https://oauth.accounts.firefox.com/v1"
    private const val GUARDIAN_API = "https://vpn.mozilla.org/api/v1/fpn"
    private const val REMOTE_SETTINGS_SERVERLIST_URL =
        "https://firefox.settings.services.mozilla.com/v1/buckets/main/collections/vpn-serverlist/records"
    const val DEFAULT_PROXY_HOST = "p.m1.fastly-masque.net"
    const val DEFAULT_PROXY_PORT = 2499
    private const val FPN_CLIENT_ID = "5882386c6d801776"
    private const val FPN_REDIRECT_URI = "urn:ietf:wg:oauth:2.0:oob:oauth-redirect-webchannel"
    private const val FPN_SCOPE = "https://identity.mozilla.com/apps/vpn"
    private const val BROWSER_USER_AGENT =
        "Mozilla/5.0 (Android 14; Mobile; rv:145.0) Gecko/145.0 Firefox/145.0"

    private val OAUTH_CLIENT_CANDIDATES = listOf(
        "5882386c6d801776", // Firefox Desktop (public client)
        "e6eb0d1e856335fc", // Mozilla VPN
        "a2270f727f45f648", // Firefox for Android (Fenix)
    )

    private val OAUTH_SCOPE_CANDIDATES = listOf(
        "https://identity.mozilla.com/apps/vpn",
        "https://identity.mozilla.com/apps/fpn",
    )

    private val SHARED_RELAYS = listOf(
        "https://fxvpn-relay.arman-relay.workers.dev",
    )

    fun loginWithPassword(
        email: String,
        password: String,
        unblockCode: String = "",
        settings: CoreSettings,
    ): FxaLoginResult {
        val cleanEmail = email.trim().lowercase()
        return runCatching {
            val authPw = deriveQuickStretchAuthPw(cleanEmail, password)
            val body = JSONObject().apply {
                put("email", cleanEmail)
                put("authPW", authPw.toHex())
                put("reason", "login")
                put("verificationMethod", "email-2fa")
                if (unblockCode.isNotBlank()) put("unblockCode", unblockCode.trim())
            }
            val resp = postJson("$FXA_API/account/login", body.toString(), settings = settings)
            if (resp.code in 200..299) {
                val obj = JSONObject(resp.body)
                val sessionToken = obj.optString("sessionToken")
                val verified = obj.optBoolean("verified", false)
                val sessionVerified = if (obj.has("sessionVerified")) {
                    obj.optBoolean("sessionVerified", false)
                } else {
                    verified
                }
                val verMethod = obj.optString("verificationMethod", "")
                if (!verified || !sessionVerified || verMethod.isNotEmpty()) {
                    return when (verMethod) {
                        "totp-2fa" -> FxaLoginResult.NeedsVerification(cleanEmail, sessionToken, "totp")
                        "email-otp", "email-2fa" -> FxaLoginResult.NeedsVerification(cleanEmail, sessionToken, "email_code")
                        "email-link" -> FxaLoginResult.NeedsVerification(cleanEmail, sessionToken, "email_link")
                        else -> sendSessionConfirmationCode(cleanEmail, sessionToken, settings)
                    }
                }
                return completeWithSessionToken(cleanEmail, sessionToken, settings)
            } else {
                if (resp.code == 406) {
                    return FxaLoginResult.Error(
                        "HTTP 406: Mozilla blocked direct login (bot protection). Use browser sign-in instead.",
                        FailureCode.REFUSED,
                    )
                }
                val errObj = runCatching { JSONObject(resp.body) }.getOrNull()
                val errno = errObj?.optInt("errno", -1) ?: -1
                val msg = errObj?.optString("message").orEmpty().ifEmpty { "HTTP ${resp.code}" }
                when (errno) {
                    125, 149 -> FxaLoginResult.NeedsUnblock(cleanEmail, msg)
                    102, 103, 104, 110 -> FxaLoginResult.Error(msg, FailureCode.SIGN_IN)
                    114, 201 -> FxaLoginResult.Error("Rate limited by Firefox Accounts ($msg)", FailureCode.REFUSED)
                    else -> FxaLoginResult.Error(msg, if (resp.code == 0) FailureCode.UNREACHABLE else FailureCode.OTHER)
                }
            }
        }.getOrElse { e ->
            FxaLoginResult.Error(e.message ?: "Network error", FailureCode.UNREACHABLE)
        }
    }

    fun verifyEmailCode(
        email: String,
        sessionToken: String,
        code: String,
        settings: CoreSettings,
    ): FxaLoginResult = runCatching {
        val cleanCode = code.trim()
        val body = JSONObject().apply { put("code", cleanCode) }
        val resp = postJsonWithHawk(
            "$FXA_API/session/verify_code",
            body.toString(),
            sessionTokenHex = sessionToken,
            hawkContext = "sessionToken",
            settings = settings,
        )
        if (resp.code in 200..299) {
            return completeWithSessionToken(email, sessionToken, settings)
        }

        val profileResp = getWithHawk(
            "$FXA_API/account/profile",
            sessionTokenHex = sessionToken,
            hawkContext = "sessionToken",
            settings = settings,
        )
        val uid = runCatching { JSONObject(profileResp.body).optString("uid") }.getOrDefault("")
        if (uid.isNotEmpty()) {
            val recBody = JSONObject().apply {
                put("uid", uid)
                put("code", cleanCode)
            }
            val recResp = postJson("$FXA_API/recovery_email/verify_code", recBody.toString(), settings = settings)
            if (recResp.code in 200..299) {
                return completeWithSessionToken(email, sessionToken, settings)
            }
        }

        val msg = runCatching { JSONObject(resp.body).optString("message") }.getOrNull()
            ?.ifEmpty { null } ?: "Invalid verification code"
        FxaLoginResult.Error(msg, FailureCode.SIGN_IN)
    }.getOrElse { e ->
        FxaLoginResult.Error(e.message ?: "Verification error", FailureCode.UNREACHABLE)
    }

    fun verifyTotpCode(
        email: String,
        sessionToken: String,
        code: String,
        settings: CoreSettings,
    ): FxaLoginResult = runCatching {
        val body = JSONObject().apply { put("code", code.trim()) }
        val resp = postJsonWithHawk(
            "$FXA_API/session/verify/totp",
            body.toString(),
            sessionTokenHex = sessionToken,
            hawkContext = "sessionToken",
            settings = settings,
        )
        if (resp.code in 200..299) {
            val obj = runCatching { JSONObject(resp.body) }.getOrNull()
            if (obj?.optBoolean("success", true) == false) {
                return FxaLoginResult.Error("Invalid authenticator code", FailureCode.SIGN_IN)
            }
            completeWithSessionToken(email, sessionToken, settings)
        } else {
            val msg = runCatching { JSONObject(resp.body).optString("message") }.getOrNull()
                ?.ifEmpty { null } ?: "Invalid TOTP code"
            FxaLoginResult.Error(msg, FailureCode.SIGN_IN)
        }
    }.getOrElse { e ->
        FxaLoginResult.Error(e.message ?: "Verification error", FailureCode.UNREACHABLE)
    }

    fun pollSessionVerification(
        email: String,
        sessionToken: String,
        settings: CoreSettings,
    ): FxaLoginResult? {
        val resp = getWithHawk(
            "$FXA_API/recovery_email/status",
            sessionTokenHex = sessionToken,
            hawkContext = "sessionToken",
            settings = settings,
        )
        if (resp.code !in 200..299) return null
        val verified = runCatching {
            val obj = JSONObject(resp.body)
            obj.optBoolean("verified", false) ||
                (obj.optBoolean("sessionVerified", false) && obj.optBoolean("emailVerified", true))
        }.getOrDefault(false)
        return if (verified) completeWithSessionToken(email, sessionToken, settings) else null
    }

    private fun sendSessionConfirmationCode(
        email: String,
        sessionToken: String,
        settings: CoreSettings,
    ): FxaLoginResult {
        val totpResp = getWithHawk(
            "$FXA_API/totp/exists",
            sessionTokenHex = sessionToken,
            hawkContext = "sessionToken",
            settings = settings,
        )
        if (totpResp.code in 200..299) {
            val totpObj = runCatching { JSONObject(totpResp.body) }.getOrNull()
            if (totpObj?.optBoolean("exists", false) == true && totpObj.optBoolean("verified", false)) {
                return FxaLoginResult.NeedsVerification(email, sessionToken, "totp")
            }
        }

        val resendBody = JSONObject().apply {
            put("verificationMethod", "email-2fa")
        }.toString()
        var resendResp = postJsonWithHawk(
            "$FXA_API/session/resend_code",
            resendBody,
            sessionTokenHex = sessionToken,
            hawkContext = "sessionToken",
            settings = settings,
        )
        if (resendResp.code !in 200..299) {
            resendResp = postJsonWithHawk(
                "$FXA_API/session/resend_code",
                "{}",
                sessionTokenHex = sessionToken,
                hawkContext = "sessionToken",
                settings = settings,
            )
        }
        if (resendResp.code in 200..299) {
            return FxaLoginResult.NeedsVerification(email, sessionToken, "email_code")
        }

        val recResp = postJsonWithHawk(
            "$FXA_API/recovery_email/resend_code",
            "{}",
            sessionTokenHex = sessionToken,
            hawkContext = "sessionToken",
            settings = settings,
        )
        if (recResp.code in 200..299) {
            return FxaLoginResult.NeedsVerification(email, sessionToken, "email_link")
        }

        val errMsg = runCatching { JSONObject(resendResp.body).optString("message") }.getOrNull()
            ?.ifEmpty { null } ?: "Session confirmation required"
        return FxaLoginResult.Error(errMsg, FailureCode.SIGN_IN)
    }

    fun completeWithSessionToken(
        email: String,
        sessionToken: String,
        settings: CoreSettings,
    ): FxaLoginResult = runCatching {
        val oauthResult = obtainFpnAccessToken(email, sessionToken, settings)
        if (oauthResult is FxaOAuthStepResult.NeedsConfirmation) {
            return sendSessionConfirmationCode(email, sessionToken, settings)
        }
        if (oauthResult is FxaOAuthStepResult.Failure) {
            return FxaLoginResult.Error(oauthResult.message, oauthResult.failureCode)
        }
        val tokens = oauthResult as FxaOAuthStepResult.Success
        val fpn = fetchFpnToken(tokens.accessToken, settings)
        if (!fpn.ok) {
            return FxaLoginResult.Error(fpn.error.ifEmpty { "Mozilla FPN token rejected" }, fpn.failureCode)
        }

        FxaLoginResult.Authenticated(
            email = email,
            sessionToken = sessionToken,
            accessToken = tokens.accessToken,
            refreshToken = tokens.refreshToken,
            proxyPassJwt = fpn.jwt,
            proxyEndpoint = fpn.endpoint,
            quota = fpn.quota,
        )
    }.getOrElse { e ->
        FxaLoginResult.Error(e.message ?: "Auth error", FailureCode.UNREACHABLE)
    }

    private sealed class FxaOAuthStepResult {
        data class Success(val accessToken: String, val refreshToken: String = "") : FxaOAuthStepResult()
        data object NeedsConfirmation : FxaOAuthStepResult()
        data class Failure(val message: String, val failureCode: String) : FxaOAuthStepResult()
    }

    private fun isUnconfirmedSession(resp: HttpResult): Boolean {
        val errObj = runCatching { JSONObject(resp.body) }.getOrNull()
        val errno = errObj?.optInt("errno", -1) ?: -1
        val msg = errObj?.optString("message").orEmpty()
        return errno == 138 || msg.contains("Unconfirmed session", ignoreCase = true)
    }

    private fun obtainFpnAccessToken(
        email: String,
        sessionToken: String,
        settings: CoreSettings,
    ): FxaOAuthStepResult {
        var lastError = "OAuth authorization failed"
        var lastFailureCode = FailureCode.SIGN_IN

        for (clientId in OAUTH_CLIENT_CANDIDATES) {
            for (scope in OAUTH_SCOPE_CANDIDATES) {
                // 1. Prefer direct session-token exchange (fxa-credentials) — avoids redirect_uri / PKCE mismatch
                val directReq = JSONObject().apply {
                    put("client_id", clientId)
                    put("grant_type", "fxa-credentials")
                    put("scope", scope)
                    put("access_type", "offline")
                }
                val directResp = postJsonWithHawk(
                    "$FXA_API/oauth/token",
                    directReq.toString(),
                    sessionTokenHex = sessionToken,
                    hawkContext = "sessionToken",
                    settings = settings,
                )
                if (directResp.code in 200..299) {
                    val obj = runCatching { JSONObject(directResp.body) }.getOrNull()
                    val token = obj?.optString("access_token").orEmpty()
                    val refresh = obj?.optString("refresh_token").orEmpty()
                    if (token.isNotEmpty()) return FxaOAuthStepResult.Success(token, refresh)
                } else {
                    if (isUnconfirmedSession(directResp)) return FxaOAuthStepResult.NeedsConfirmation
                    if (directResp.code == 406) {
                        return FxaOAuthStepResult.Failure(
                            "HTTP 406: Mozilla blocked token exchange (bot protection).",
                            FailureCode.REFUSED,
                        )
                    }
                    val errObj = runCatching { JSONObject(directResp.body) }.getOrNull()
                    val msg = errObj?.optString("message").orEmpty().ifEmpty { "HTTP ${directResp.code}" }
                    lastError = msg
                    lastFailureCode = if (directResp.code in listOf(401, 403)) FailureCode.SIGN_IN else FailureCode.OTHER
                }

                // 2. Fallback to authorization code flow with PKCE
                val verifierBytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
                val codeVerifier = Base64.getUrlEncoder().withoutPadding().encodeToString(verifierBytes)
                val challengeHash = MessageDigest.getInstance("SHA-256")
                    .digest(codeVerifier.toByteArray(StandardCharsets.US_ASCII))
                val codeChallenge = Base64.getUrlEncoder().withoutPadding().encodeToString(challengeHash)
                val state = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(ByteArray(16).also { SecureRandom().nextBytes(it) })

                val authReq = JSONObject().apply {
                    put("client_id", clientId)
                    put("scope", scope)
                    put("state", state)
                    put("response_type", "code")
                    put("code_challenge", codeChallenge)
                    put("code_challenge_method", "S256")
                    put("access_type", "offline")
                    put("redirect_uri", FPN_REDIRECT_URI)
                }
                var authResp = postJsonWithHawk(
                    "$FXA_API/oauth/authorization",
                    authReq.toString(),
                    sessionTokenHex = sessionToken,
                    hawkContext = "sessionToken",
                    settings = settings,
                )
                if (authResp.code !in 200..299 && isUnconfirmedSession(authResp)) {
                    return FxaOAuthStepResult.NeedsConfirmation
                }
                if (authResp.code !in 200..299) {
                    val errObj = runCatching { JSONObject(authResp.body) }.getOrNull()
                    val errno = errObj?.optInt("errno", -1) ?: -1
                    if (errno == 166 || errno == 169) {
                        // Retry without PKCE/redirect_uri if server rejects public-client parameters
                        val plainReq = JSONObject().apply {
                            put("client_id", clientId)
                            put("scope", scope)
                            put("state", state)
                            put("response_type", "code")
                            put("access_type", "offline")
                        }
                        authResp = postJsonWithHawk(
                            "$FXA_API/oauth/authorization",
                            plainReq.toString(),
                            sessionTokenHex = sessionToken,
                            hawkContext = "sessionToken",
                            settings = settings,
                        )
                        if (authResp.code !in 200..299 && isUnconfirmedSession(authResp)) {
                            return FxaOAuthStepResult.NeedsConfirmation
                        }
                    } else if (authResp.code == 406) {
                        return FxaOAuthStepResult.Failure(
                            "HTTP 406: Mozilla blocked authorization (bot protection).",
                            FailureCode.REFUSED,
                        )
                    }
                }
                if (authResp.code in 200..299) {
                    val authJson = runCatching { JSONObject(authResp.body) }.getOrNull()
                    val directToken = authJson?.optString("access_token").orEmpty()
                    val directRefresh = authJson?.optString("refresh_token").orEmpty()
                    if (directToken.isNotEmpty()) return FxaOAuthStepResult.Success(directToken, directRefresh)

                    val code = authJson?.optString("code").orEmpty()
                    if (code.isNotEmpty()) {
                        val tokenReq = JSONObject().apply {
                            put("grant_type", "authorization_code")
                            put("client_id", clientId)
                            put("code", code)
                            put("code_verifier", codeVerifier)
                            put("redirect_uri", FPN_REDIRECT_URI)
                        }
                        var tokenResp = postJson("$FXA_API/oauth/token", tokenReq.toString(), settings = settings)
                        if (tokenResp.code !in 200..299) {
                            tokenResp = postJson("$FXA_OAUTH/token", tokenReq.toString(), settings = settings)
                        }
                        if (tokenResp.code in 200..299) {
                            val tObj = runCatching { JSONObject(tokenResp.body) }.getOrNull()
                            val token = tObj?.optString("access_token").orEmpty()
                            val refresh = tObj?.optString("refresh_token").orEmpty()
                            if (token.isNotEmpty()) return FxaOAuthStepResult.Success(token, refresh)
                        } else {
                            val tErr = runCatching { JSONObject(tokenResp.body).optString("message") }.getOrNull()
                                ?.ifEmpty { null } ?: "OAuth token exchange failed (${tokenResp.code})"
                            lastError = tErr
                            lastFailureCode = FailureCode.SIGN_IN
                        }
                    }
                } else {
                    val errObj = runCatching { JSONObject(authResp.body) }.getOrNull()
                    lastError = errObj?.optString("message").orEmpty().ifEmpty { "OAuth authorization failed (${authResp.code})" }
                    lastFailureCode = if (authResp.code in listOf(401, 403)) FailureCode.SIGN_IN else FailureCode.OTHER
                }
            }
        }
        return FxaOAuthStepResult.Failure(lastError, lastFailureCode)
    }

    fun exchangeAuthCode(
        email: String,
        code: String,
        codeVerifier: String,
        redirectUri: String,
        clientId: String,
        settings: CoreSettings,
    ): FxaLoginResult = runCatching {
        val tokenReq = JSONObject().apply {
            put("grant_type", "authorization_code")
            put("client_id", clientId.ifEmpty { FPN_CLIENT_ID })
            put("code", code)
            put("code_verifier", codeVerifier)
            put("redirect_uri", redirectUri.ifEmpty { FPN_REDIRECT_URI })
        }
        var tokenResp = postJson("$FXA_API/oauth/token", tokenReq.toString(), settings = settings)
        if (tokenResp.code !in 200..299) {
            tokenResp = postJson("$FXA_OAUTH/token", tokenReq.toString(), settings = settings)
        }
        if (tokenResp.code !in 200..299) {
            return FxaLoginResult.Error("Token exchange failed (${tokenResp.code})", FailureCode.SIGN_IN)
        }
        val tObj = JSONObject(tokenResp.body)
        val accessToken = tObj.optString("access_token")
        val refreshToken = tObj.optString("refresh_token")
        val fpn = fetchFpnToken(accessToken, settings)
        if (!fpn.ok) {
            return FxaLoginResult.Error(fpn.error, fpn.failureCode)
        }
        FxaLoginResult.Authenticated(
            email = email.ifEmpty { "firefox-user@mozilla" },
            sessionToken = "",
            accessToken = accessToken,
            refreshToken = refreshToken,
            proxyPassJwt = fpn.jwt,
            proxyEndpoint = fpn.endpoint,
            quota = fpn.quota,
        )
    }.getOrElse { e ->
        FxaLoginResult.Error(e.message ?: "OAuth error", FailureCode.UNREACHABLE)
    }

    /**
     * Exchanges a persisted OAuth refresh_token for a fresh access_token (and optional rotated refresh_token).
     * Returns null on transient errors; returns empty pair ("", "") only if all clients explicitly reject with 401/invalid_grant.
     */
    fun refreshOAuthAccessToken(refreshToken: String, settings: CoreSettings): Pair<String, String>? {
        if (refreshToken.isBlank()) return null
        var sawHardReject = false
        for (clientId in OAUTH_CLIENT_CANDIDATES) {
            val body = JSONObject().apply {
                put("grant_type", "refresh_token")
                put("client_id", clientId)
                put("refresh_token", refreshToken)
            }.toString()
            var resp = postJson("$FXA_API/oauth/token", body, settings = settings)
            if (resp.code == 0 || resp.code == 404) {
                resp = postJson("$FXA_OAUTH/token", body, settings = settings)
            }
            if (resp.code in 200..299) {
                val obj = runCatching { JSONObject(resp.body) }.getOrNull() ?: continue
                val access = obj.optString("access_token")
                val nextRefresh = obj.optString("refresh_token").ifEmpty { refreshToken }
                if (access.isNotEmpty()) return access to nextRefresh
            } else if (resp.code == 400 || resp.code == 401) {
                val errObj = runCatching { JSONObject(resp.body) }.getOrNull()
                val errno = errObj?.optInt("errno", -1) ?: -1
                if (resp.code == 401 || errno == 108 || errno == 110 || errno == 115) {
                    sawHardReject = true
                }
            }
        }
        return if (sawHardReject) ("" to "") else null
    }

    /**
     * Checks whether a JWT is missing, malformed, or within [bufferSeconds] of its `exp` timestamp.
     * Avoids unnecessarily hammering Mozilla's token endpoint on every reconnect.
     */
    fun isJwtExpiringSoon(jwt: String, bufferSeconds: Long = 120L): Boolean {
        val parts = jwt.split('.')
        if (parts.size != 3) return true
        return runCatching {
            val payloadJson = String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8)
            val expSec = JSONObject(payloadJson).optLong("exp", 0L)
            if (expSec <= 0L) return@runCatching true
            val nowSec = System.currentTimeMillis() / 1000L
            nowSec + bufferSeconds >= expSec
        }.getOrDefault(true)
    }

    /**
     * Verifies whether a stored FxA sessionToken has actually been revoked by Mozilla.
     * Returns true ONLY on explicit HTTP 401 / errno 110 invalid-token responses.
     */
    fun isSessionTokenDefinitivelyRevoked(sessionToken: String, settings: CoreSettings): Boolean {
        if (sessionToken.isBlank()) return false
        val resp = getWithHawk(
            "$FXA_API/account/profile",
            sessionTokenHex = sessionToken,
            hawkContext = "sessionToken",
            settings = settings,
        )
        if (resp.code == 401) return true
        val errno = runCatching { JSONObject(resp.body).optInt("errno", -1) }.getOrDefault(-1)
        return errno == 110
    }

    fun fetchFpnToken(accessToken: String, settings: CoreSettings): FpnTokenResponse {
        val authHeaders = mapOf("Authorization" to "Bearer $accessToken")
        var resp = httpRequest(
            method = "GET",
            url = "$GUARDIAN_API/token",
            body = null,
            headers = authHeaders,
            settings = settings,
        )
        if (resp.code == 403 || resp.code == 404) {
            val actResp = postJson("$GUARDIAN_API/activate", "{}", headers = authHeaders, settings = settings)
            if (actResp.code in 200..299) {
                resp = httpRequest("GET", "$GUARDIAN_API/token", null, authHeaders, settings)
            }
        }
        if (resp.code == 405) {
            resp = postJson("$GUARDIAN_API/token", "{}", headers = authHeaders, settings = settings)
        }
        if (resp.code in 200..299) {
            val obj = runCatching { JSONObject(resp.body) }.getOrNull() ?: JSONObject()
            val jwt = obj.optString("token")
                .ifEmpty { obj.optString("jwt") }
                .ifEmpty { resp.body.trim().takeIf { it.count { c -> c == '.' } == 2 }.orEmpty() }
            val endpoint = extractEndpointFromJson(obj)
            val quota = parseQuota(obj, resp.headers)
            return FpnTokenResponse(
                ok = jwt.isNotEmpty(),
                jwt = jwt,
                endpoint = endpoint,
                quota = quota,
                httpCode = resp.code,
            )
        }
        val code = when (resp.code) {
            401 -> FailureCode.SIGN_IN
            403 -> FailureCode.NOT_ENTITLED
            429 -> FailureCode.QUOTA
            451 -> FailureCode.REGION
            in 500..599 -> FailureCode.SERVER
            0 -> FailureCode.UNREACHABLE
            else -> FailureCode.OTHER
        }
        val msg = runCatching { JSONObject(resp.body).optString("error") }.getOrNull()
            ?.ifEmpty { null } ?: "Guardian HTTP ${resp.code}"
        return FpnTokenResponse(
            ok = false,
            failureCode = code,
            error = msg,
            httpCode = resp.code,
            authInvalid = resp.code == 401,
        )
    }

    fun fetchFpnStatus(accessToken: String, settings: CoreSettings): AccountQuota? {
        val resp = httpRequest(
            method = "GET",
            url = "$GUARDIAN_API/status",
            body = null,
            headers = mapOf("Authorization" to "Bearer $accessToken"),
            settings = settings,
        )
        if (resp.code !in 200..299) return null
        return runCatching { parseQuota(JSONObject(resp.body), resp.headers) }.getOrNull()
    }

    /**
     * Fetches the official Mozilla IP Protection / Fastly MASQUE server list from
     * Firefox Remote Settings (`vpn-serverlist`). Returns an empty list if unreachable.
     */
    fun fetchServerList(settings: CoreSettings): List<Location> {
        val resp = httpRequest(
            method = "GET",
            url = REMOTE_SETTINGS_SERVERLIST_URL,
            body = null,
            headers = emptyMap(),
            settings = settings,
        )
        if (resp.code !in 200..299 || resp.body.isBlank()) return emptyList()
        return runCatching {
            val root = JSONObject(resp.body)
            val data = root.optJSONArray("data") ?: return@runCatching emptyList()
            val byCountry = linkedMapOf<String, Location>()
            for (i in 0 until data.length()) {
                val rec = data.optJSONObject(i) ?: continue
                if (rec.optBoolean("quarantined", false)) continue
                val rawCode = rec.optString("code")
                    .ifEmpty { rec.optString("country_code") }
                    .ifEmpty { rec.optString("countryCode") }
                    .ifEmpty { rec.optString("id") }
                    .trim()
                    .lowercase(Locale.US)
                if (rawCode.length != 2 || rawCode == "rec") continue
                val countryName = rec.optString("name")
                    .ifEmpty { rec.optString("country") }
                    .ifEmpty { Locale("", rawCode).displayCountry.ifEmpty { rawCode.uppercase(Locale.US) } }

                val (cityName, hostname, port) = extractServerFromRecord(rec, rawCode)
                if (hostname.isEmpty() || hostname.contains("protected.firefox.com", ignoreCase = true)) continue
                val probe = if (hostname.contains(':')) hostname else "$hostname:${if (port > 0) port else DEFAULT_PROXY_PORT}"

                val existing = byCountry[rawCode]
                if (existing == null || existing.probeHost.isEmpty()) {
                    byCountry[rawCode] = Location(
                        code = rawCode,
                        name = countryName,
                        city = cityName,
                        probeHost = probe,
                    )
                }
            }
            byCountry.values.toList()
        }.getOrDefault(emptyList())
    }

    private fun extractServerFromRecord(rec: JSONObject, countryCode: String): Triple<String, String, Int> {
        val defaultPort = rec.optInt("port", DEFAULT_PROXY_PORT).takeIf { it in 1..65535 } ?: DEFAULT_PROXY_PORT

        val directHost = rec.optString("hostname")
            .ifEmpty { rec.optString("host") }
            .ifEmpty { rec.optString("server") }
            .ifEmpty { rec.optString("endpoint") }
            .ifEmpty { rec.optString("proxy") }
            .trim()
        val directCity = rec.optString("city").trim()
        if (directHost.isNotEmpty()) {
            val cleaned = cleanHostPort(directHost, defaultPort)
            return Triple(directCity, cleaned.first, cleaned.second)
        }

        val cities: JSONArray? = rec.optJSONArray("cities")
        if (cities != null) {
            for (c in 0 until cities.length()) {
                val cityObj = cities.optJSONObject(c) ?: continue
                if (cityObj.optBoolean("quarantined", false)) continue
                val cName = cityObj.optString("name").ifEmpty { cityObj.optString("city") }.trim()
                val cityHost = cityObj.optString("hostname").ifEmpty { cityObj.optString("server") }.trim()
                if (cityHost.isNotEmpty()) {
                    val cleaned = cleanHostPort(cityHost, defaultPort)
                    return Triple(cName, cleaned.first, cleaned.second)
                }
                val servers = cityObj.optJSONArray("servers") ?: cityObj.optJSONArray("proxies")
                if (servers != null) {
                    for (s in 0 until servers.length()) {
                        val srv = servers.optJSONObject(s) ?: continue
                        if (srv.optBoolean("quarantined", false)) continue
                        val h = srv.optString("hostname")
                            .ifEmpty { srv.optString("host") }
                            .ifEmpty { srv.optString("ipv4_addr_in") }
                            .trim()
                        if (h.isNotEmpty()) {
                            val p = srv.optInt("port", defaultPort).takeIf { it in 1..65535 } ?: defaultPort
                            val cleaned = cleanHostPort(h, p)
                            return Triple(cName, cleaned.first, cleaned.second)
                        }
                    }
                }
            }
        }

        val flatServers = rec.optJSONArray("servers") ?: rec.optJSONArray("proxies")
        if (flatServers != null) {
            for (s in 0 until flatServers.length()) {
                val srv = flatServers.optJSONObject(s) ?: continue
                if (srv.optBoolean("quarantined", false)) continue
                val h = srv.optString("hostname").ifEmpty { srv.optString("host") }.trim()
                if (h.isNotEmpty()) {
                    val p = srv.optInt("port", defaultPort).takeIf { it in 1..65535 } ?: defaultPort
                    val cleaned = cleanHostPort(h, p)
                    return Triple(directCity, cleaned.first, cleaned.second)
                }
            }
        }

        return Triple(directCity, "$countryCode.m1.fastly-masque.net", defaultPort)
    }

    private fun extractEndpointFromJson(obj: JSONObject): String {
        val raw = obj.optString("endpoint")
            .ifEmpty { obj.optString("proxy_host") }
            .ifEmpty { obj.optString("proxy_url") }
            .ifEmpty { obj.optString("server") }
            .trim()
        if (raw.isEmpty() || raw.contains("protected.firefox.com", ignoreCase = true)) return ""
        val (h, p) = cleanHostPort(raw, DEFAULT_PROXY_PORT)
        return if (h.isNotEmpty()) "$h:$p" else ""
    }

    private fun cleanHostPort(raw: String, defaultPort: Int): Pair<String, Int> {
        val stripped = raw
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore('/')
            .trim()
        if (stripped.isEmpty()) return "" to defaultPort
        if (stripped.startsWith("[")) {
            val end = stripped.indexOf(']')
            if (end > 0) {
                val h = stripped.substring(1, end)
                val p = stripped.substring(end + 1).removePrefix(":").toIntOrNull() ?: defaultPort
                return h to p
            }
        }
        val colon = stripped.lastIndexOf(':')
        return if (colon > 0) {
            val h = stripped.substring(0, colon)
            val p = stripped.substring(colon + 1).toIntOrNull() ?: defaultPort
            h to (if (p in 1..65535) p else defaultPort)
        } else {
            stripped to defaultPort
        }
    }

    private fun parseQuota(obj: JSONObject, headers: Map<String, String> = emptyMap()): AccountQuota {
        val usage = obj.optJSONObject("usage") ?: obj
        val headerLimit = headers["x-quota-limit"]?.toLongOrNull()
        val headerRemaining = headers["x-quota-remaining"]?.toLongOrNull()
        val headerReset = headers["x-quota-reset"]?.toLongOrNull()?.let { if (it in 1..9_999_999_999L) it * 1000L else it }

        val max = headerLimit ?: usage.optLong("max_bytes", usage.optLong("limitBytes", 53687091200L))
        val used = if (headerLimit != null && headerRemaining != null) {
            (headerLimit - headerRemaining).coerceAtLeast(0L)
        } else {
            usage.optLong("used_bytes", usage.optLong("usedBytes", 0L))
        }
        val unlimited = usage.optBoolean("unlimited", false) || max <= 0L
        val resetMs = headerReset ?: usage.optLong("resets_at", 0L).takeIf { it > 0L }
        return AccountQuota(
            usedBytes = used,
            limitBytes = if (max > 0L) max else 53687091200L,
            resetAtMs = resetMs,
            unlimited = unlimited,
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    fun testRelayHealth(relayUrl: String, settings: CoreSettings): Pair<Boolean, String> {
        val base = relayUrl.trim().trimEnd('/')
        if (!base.startsWith("https://")) return false to "Invalid https:// relay URL"
        val t0 = System.currentTimeMillis()
        val resp = httpRequest(
            method = "GET",
            url = "$base/health",
            body = null,
            headers = emptyMap(),
            settings = settings,
            useRelay = false,
        )
        val ms = System.currentTimeMillis() - t0
        return if (resp.code in 200..399) {
            true to "HTTP ${resp.code} in ${ms}ms"
        } else {
            false to "HTTP ${resp.code} (${resp.body.take(120)})"
        }
    }

    private data class HttpResult(
        val code: Int,
        val body: String,
        val headers: Map<String, String> = emptyMap(),
    )

    private fun postJson(
        url: String,
        body: String,
        headers: Map<String, String> = emptyMap(),
        settings: CoreSettings,
    ): HttpResult = httpRequest("POST", url, body, headers, settings)

    private fun postJsonWithHawk(
        url: String,
        body: String,
        sessionTokenHex: String,
        hawkContext: String,
        settings: CoreSettings,
    ): HttpResult {
        val hawk = buildHawkHeader("POST", url, body, sessionTokenHex, hawkContext)
        return httpRequest("POST", url, body, mapOf("Authorization" to hawk), settings)
    }

    private fun getWithHawk(
        url: String,
        sessionTokenHex: String,
        hawkContext: String,
        settings: CoreSettings,
    ): HttpResult {
        val hawk = buildHawkHeader("GET", url, "", sessionTokenHex, hawkContext)
        return httpRequest("GET", url, null, mapOf("Authorization" to hawk), settings)
    }

    private fun httpRequest(
        method: String,
        url: String,
        body: String?,
        headers: Map<String, String>,
        settings: CoreSettings,
        useRelay: Boolean = true,
    ): HttpResult {
        val direct = executeRawHttp(method, url, body, headers, settings)
        if (direct.code != 0 && direct.code != 403 && direct.code != 451) return direct
        if (!useRelay) return direct

        val relay = when {
            settings.networkApiRelayEnabled && settings.networkApiRelayUrl.startsWith("https://") ->
                settings.networkApiRelayUrl.trim().trimEnd('/')
            settings.networkSharedRelay -> SHARED_RELAYS.firstOrNull()
            else -> null
        } ?: return direct

        val encoded = URLEncoder.encode(url, "UTF-8")
        val relayedUrl = "$relay/?target=$encoded"
        val relayed = executeRawHttp(method, relayedUrl, body, headers, settings)
        return if (relayed.code in 200..499) relayed else direct
    }

    private fun executeRawHttp(
        method: String,
        url: String,
        body: String?,
        headers: Map<String, String>,
        settings: CoreSettings,
        includeBrowserHeaders: Boolean = true,
    ): HttpResult {
        val result = runCatching {
            val proxy = buildUpstreamProxy(settings)
            val conn = (if (proxy != null) URL(url).openConnection(proxy) else URL(url).openConnection()) as HttpURLConnection
            conn.requestMethod = method
            conn.connectTimeout = 12_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            if (body != null) {
                conn.setRequestProperty("Content-Type", "application/json")
            }
            if (includeBrowserHeaders) {
                conn.setRequestProperty("User-Agent", BROWSER_USER_AGENT)
                if (url.contains("accounts.firefox.com")) {
                    conn.setRequestProperty("Origin", "https://accounts.firefox.com")
                    conn.setRequestProperty("Referer", "https://accounts.firefox.com/")
                }
            } else {
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) Firefox/145.0")
            }
            for ((k, v) in headers) conn.setRequestProperty(k, v)
            if (body != null) {
                conn.doOutput = true
                conn.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.use { BufferedReader(InputStreamReader(it, StandardCharsets.UTF_8)).readText() }.orEmpty()
            val respHeaders = mutableMapOf<String, String>()
            conn.headerFields?.forEach { (key, values) ->
                if (key != null && !values.isNullOrEmpty()) {
                    respHeaders[key.lowercase()] = values.first()
                }
            }
            HttpResult(code, text, respHeaders)
        }.getOrElse { e ->
            HttpResult(0, e.message ?: "Connection failed")
        }
        // Retry once without Origin/Referer headers if FxA WAF returned 406 on direct API call
        if (result.code == 406 && includeBrowserHeaders && url.contains("api.accounts.firefox.com")) {
            return executeRawHttp(method, url, body, headers, settings, includeBrowserHeaders = false)
        }
        return result
    }

    private fun buildUpstreamProxy(settings: CoreSettings): Proxy? {
        val raw = settings.networkUpstreamProxy.trim()
        if (raw.isEmpty()) return null
        val i = raw.lastIndexOf(':')
        if (i <= 0) return null
        val host = raw.substring(0, i).trim('[', ']')
        val port = raw.substring(i + 1).toIntOrNull() ?: return null
        return Proxy(Proxy.Type.SOCKS, InetSocketAddress(host, port))
    }

    private fun deriveQuickStretchAuthPw(email: String, password: String): ByteArray {
        val salt = "identity.mozilla.com/picl/v1/quickStretch:$email".toByteArray(StandardCharsets.UTF_8)
        val passBytes = password.toByteArray(StandardCharsets.UTF_8)
        val quickStretched = pbkdf2HmacSha256(passBytes, salt, iterations = 1000, keyLenBytes = 32)
        return hkdfSha256(
            ikm = quickStretched,
            salt = ByteArray(32),
            info = "identity.mozilla.com/picl/v1/authPW".toByteArray(StandardCharsets.UTF_8),
            length = 32,
        )
    }

    private fun buildHawkHeader(
        method: String,
        urlStr: String,
        payload: String,
        tokenHex: String,
        contextName: String,
    ): String {
        val tokenBytes = hexToBytes(tokenHex)
        val derived = hkdfSha256(
            ikm = tokenBytes,
            salt = ByteArray(32),
            info = "identity.mozilla.com/picl/v1/$contextName".toByteArray(StandardCharsets.UTF_8),
            length = 64,
        )
        val tokenId = derived.copyOfRange(0, 32).toHex()
        val hmacKey = derived.copyOfRange(32, 64)

        val u = URL(urlStr)
        val ts = (System.currentTimeMillis() / 1000L).toString()
        val nonce = ByteArray(6).also { SecureRandom().nextBytes(it) }.toHex()
        val port = if (u.port > 0) u.port else u.defaultPort
        val resource = u.file.ifEmpty { "/" }

        val hashHeader = if (payload.isNotEmpty()) {
            val payloadStr = "hawk.1.payload\napplication/json\n$payload\n"
            val digest = MessageDigest.getInstance("SHA-256").digest(payloadStr.toByteArray(StandardCharsets.UTF_8))
            Base64.getEncoder().encodeToString(digest)
        } else ""

        val normalized = buildString {
            append("hawk.1.header\n")
            append(ts).append('\n')
            append(nonce).append('\n')
            append(method.uppercase()).append('\n')
            append(resource).append('\n')
            append(u.host).append('\n')
            append(port).append('\n')
            append(hashHeader).append('\n')
            append('\n')
        }
        val mac = Mac.getInstance("HmacSHA256").apply {
            init(SecretKeySpec(hmacKey, "HmacSHA256"))
        }.doFinal(normalized.toByteArray(StandardCharsets.UTF_8))
        val macB64 = Base64.getEncoder().encodeToString(mac)

        return buildString {
            append("Hawk id=\"").append(tokenId).append('"')
            append(", ts=\"").append(ts).append('"')
            append(", nonce=\"").append(nonce).append('"')
            if (hashHeader.isNotEmpty()) append(", hash=\"").append(hashHeader).append('"')
            append(", mac=\"").append(macB64).append('"')
        }
    }

    private fun pbkdf2HmacSha256(password: ByteArray, salt: ByteArray, iterations: Int, keyLenBytes: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(password, "HmacSHA256"))
        val block = ByteArray(salt.size + 4)
        System.arraycopy(salt, 0, block, 0, salt.size)
        block[salt.size + 3] = 1
        var u = mac.doFinal(block)
        val result = u.copyOf()
        for (i in 1 until iterations) {
            u = mac.doFinal(u)
            for (j in result.indices) {
                result[j] = (result[j].toInt() xor u[j].toInt()).toByte()
            }
        }
        return result.copyOf(keyLenBytes)
    }

    private fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val extract = Mac.getInstance("HmacSHA256").apply {
            init(SecretKeySpec(if (salt.isEmpty()) ByteArray(32) else salt, "HmacSHA256"))
        }.doFinal(ikm)
        val okm = ByteArray(length)
        var t = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(extract, "HmacSHA256")) }
            mac.update(t)
            mac.update(info)
            mac.update(counter.toByte())
            t = mac.doFinal()
            val copy = minOf(t.size, length - offset)
            System.arraycopy(t, 0, okm, offset, copy)
            offset += copy
            counter++
        }
        return okm
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim()
        val out = ByteArray(clean.length / 2)
        for (i in out.indices) {
            out[i] = clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return out
    }
}
