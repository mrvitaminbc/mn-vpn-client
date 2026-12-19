package com.arman.firefoxvpn.ui.screens

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import com.arman.firefoxvpn.R
import org.json.JSONObject

private const val FXA_USER_AGENT =
    "Mozilla/5.0 (Android 14; Mobile; rv:145.0) Gecko/145.0 Firefox/145.0"

private val FXA_HOOK_JS = """
(function () {
  if (window.__fxVpnHooked) return;
  window.__fxVpnHooked = true;
  var send = function (o) { try { FxVpnFxa.postMessage(JSON.stringify(o)); } catch (e) {} };
  var onChannel = function (e) {
    var d = e.detail;
    if (typeof d === 'string') { try { d = JSON.parse(d); } catch (e) { return; } }
    if (d && d.message) send({ kind: 'webchannel', detail: d });
  };
  window.addEventListener('WebChannelMessageToChrome', onChannel);
  document.addEventListener('WebChannelMessageToChrome', onChannel);
  window.__fxVpnReply = function (id, messageId, command, data) {
    var detail = { id: id, message: { messageId: messageId, command: command, data: data } };
    window.dispatchEvent(new CustomEvent('WebChannelMessageToContent', { detail: detail }));
    document.dispatchEvent(new CustomEvent('WebChannelMessageToContent', { detail: detail }));
  };
})();
""".trimIndent()

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserSignInScreen(
    initialEmail: String,
    onSessionCaptured: (email: String, sessionToken: String) -> Unit,
    onBack: () -> Unit,
) {
    var loading by remember { mutableStateOf(true) }
    var captured by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    val loginUrl = remember(initialEmail) {
        Uri.Builder()
            .scheme("https")
            .authority("accounts.firefox.com")
            .path("/")
            .appendQueryParameter("context", "fx_desktop_v3")
            .appendQueryParameter("service", "sync")
            .appendQueryParameter("action", "email")
            .apply {
                if (initialEmail.isNotBlank()) appendQueryParameter("email", initialEmail)
            }
            .build()
            .toString()
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.sign_in_method_browser)) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("browser_signin_back")) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.back_cd),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.userAgentString = FXA_USER_AGENT
                        addJavascriptInterface(
                            object {
                                @JavascriptInterface
                                fun postMessage(raw: String) {
                                    runCatching {
                                        val obj = JSONObject(raw)
                                        if (obj.optString("kind") != "webchannel") return
                                        val detail = obj.optJSONObject("detail") ?: return
                                        val id = detail.optString("id")
                                        val msg = detail.optJSONObject("message") ?: return
                                        val cmd = msg.optString("command")
                                        val msgId = msg.opt("messageId")
                                        when (cmd) {
                                            "fxaccounts:fxa_status" -> {
                                                val replyData = JSONObject(
                                                    mapOf(
                                                        "capabilities" to emptyMap<String, Any>(),
                                                        "signedInUser" to JSONObject.NULL,
                                                    ),
                                                )
                                                val js = "window.__fxVpnReply(${JSONObject.quote(id)}, $msgId, ${JSONObject.quote(cmd)}, $replyData)"
                                                post { evaluateJavascript(js, null) }
                                            }
                                            "fxaccounts:can_link_account" -> {
                                                val js = "window.__fxVpnReply(${JSONObject.quote(id)}, $msgId, ${JSONObject.quote(cmd)}, {\"ok\":true})"
                                                post { evaluateJavascript(js, null) }
                                            }
                                            "fxaccounts:loaded" -> {
                                                val js = "window.__fxVpnReply(${JSONObject.quote(id)}, $msgId, ${JSONObject.quote(cmd)}, {})"
                                                post { evaluateJavascript(js, null) }
                                            }
                                            "fxaccounts:login", "fxaccounts:oauth_login" -> {
                                                val data = msg.optJSONObject("data") ?: return
                                                val token = data.optString("sessionToken").ifEmpty { data.optString("token") }
                                                val email = data.optString("email").ifEmpty { initialEmail }
                                                if (msgId != null) {
                                                    val js = "window.__fxVpnReply(${JSONObject.quote(id)}, $msgId, ${JSONObject.quote(cmd)}, {})"
                                                    post { evaluateJavascript(js, null) }
                                                }
                                                if (token.isNotEmpty() && !captured) {
                                                    captured = true
                                                    post {
                                                        onSessionCaptured(email, token)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            },
                            "FxVpnFxa",
                        )
                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                                loading = true
                                view?.evaluateJavascript(FXA_HOOK_JS, null)
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                view?.evaluateJavascript(FXA_HOOK_JS, null)
                                loading = false
                            }
                        }
                        loadUrl(loginUrl)
                        webViewRef = this
                    }
                },
            )
            if (loading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.destroy()
        }
    }
}
