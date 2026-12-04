package cn.pylin.xykcb

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.View
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.RequiresApi
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import cn.pylin.xykcb.ui.components.AppToastTone
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal object WebViewUrl {
    @Volatile
    var current: String? = null

    fun isPageUrl(url: String?): Boolean =
        url?.startsWith("http://", true) == true || url?.startsWith("https://", true) == true

    fun resolve(vararg candidates: String?): String =
        candidates.firstOrNull(::isPageUrl) ?: BuildConfig.APP_URL
}

enum class ShellErrorKind {
    OFFLINE,
    NETWORK,
    TIMEOUT,
    HTTP,
    SSL,
    RENDERER_CRASH,
}

object ShellErrorRules {
    private const val CHROME_ERROR_PREFIX = "chrome-error:"

    fun isErrorUrl(url: String?): Boolean =
        url == null ||
            url.startsWith(CHROME_ERROR_PREFIX, ignoreCase = true) ||
            url.startsWith("about:", ignoreCase = true)

    fun isChromeErrorUrl(url: String?): Boolean =
        url?.startsWith(CHROME_ERROR_PREFIX, ignoreCase = true) == true

    fun isIgnorableErrorDescription(description: String?): Boolean =
        description?.contains("ERR_ABORTED", ignoreCase = true) == true

    fun classifyWebError(
        errorCode: Int,
        description: String?,
        isNetworkAvailable: Boolean,
    ): ShellErrorKind {
        val text = description.orEmpty()
        if (!isNetworkAvailable || text.contains("ERR_INTERNET_DISCONNECTED", ignoreCase = true)) {
            return ShellErrorKind.OFFLINE
        }
        if (errorCode == WebViewClient.ERROR_TIMEOUT ||
            text.contains("ERR_TIMED_OUT", ignoreCase = true)
        ) {
            return ShellErrorKind.TIMEOUT
        }
        return ShellErrorKind.NETWORK
    }
}

data class ShellErrorState(
    val failedUrl: String,
    val kind: ShellErrorKind,
    val statusCode: Int? = null,
    val errorCode: Int? = null,
    val detail: String? = null,
    val retrying: Boolean = false,
)

class ShellErrorHandler(
    private val activity: MainActivity,
    private val webView: WebView,
    private val onToast: (String, AppToastTone) -> Unit = { _, _ -> },
) {
    private val handler = Handler(Looper.getMainLooper())

    private var rendererGone = false
    private var failedUrl = ""
    private var loadFailed = false
    private var installed = false
    private var clientDelegate: WebViewClient? = null

    private val _errorState = MutableStateFlow<ShellErrorState?>(null)
    val errorState: StateFlow<ShellErrorState?> = _errorState.asStateFlow()

    val isShowingError: Boolean
        get() = _errorState.value != null

    private val timeoutRunnable = Runnable {
        val current = _errorState.value
        if ((current == null || current.retrying) && webView.progress < 100) {
            val kind = if (ShellStatus.isNetworkAvailable(activity)) {
                ShellErrorKind.TIMEOUT
            } else {
                ShellErrorKind.OFFLINE
            }
            showError(
                url = webView.url,
                kind = kind,
                detail = if (kind == ShellErrorKind.TIMEOUT) "ERR_TIMED_OUT" else "OFFLINE",
            )
        }
    }

    fun install() {
        if (installed) return
        installed = true
        val current = if (WebViewFeature.isFeatureSupported(WebViewFeature.GET_WEB_VIEW_CLIENT)) {
            WebViewCompat.getWebViewClient(webView)
        } else {
            WebViewClient()
        }
        val base = (current as? ShellWebViewClient)?.delegate ?: current
        clientDelegate = base
        webView.webViewClient = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ShellWebViewClient26(base, this)
        } else {
            ShellWebViewClient(base, this)
        }
        if (ShellErrorRules.isChromeErrorUrl(webView.url)) {
            val kind = if (ShellStatus.isNetworkAvailable(activity)) {
                ShellErrorKind.NETWORK
            } else {
                ShellErrorKind.OFFLINE
            }
            showError(url = null, kind = kind, detail = "chrome-error")
        } else {
            scheduleTimeout()
        }
    }

    fun release() {
        cancelTimeout()
        webView.visibility = View.VISIBLE
        _errorState.value = null
        failedUrl = ""
        loadFailed = false
        rendererGone = false
        WebViewUrl.current = null
        val base = clientDelegate
        clientDelegate = null
        val client = if (WebViewFeature.isFeatureSupported(WebViewFeature.GET_WEB_VIEW_CLIENT)) {
            WebViewCompat.getWebViewClient(webView)
        } else {
            null
        }
        if (base != null && client is ShellWebViewClient && client.errors === this) {
            webView.webViewClient = base
        }
        installed = false
    }

    fun onPageStarted(url: String?) {
        cancelTimeout()
        if (ShellErrorRules.isErrorUrl(url)) {
            if (ShellErrorRules.isChromeErrorUrl(url)) handleChromeErrorPage()
            return
        }
        val current = _errorState.value
        if (current == null || current.retrying) {
            scheduleTimeout()
        }
    }

    fun onPageFinished(url: String?) {
        cancelTimeout()
        if (ShellErrorRules.isErrorUrl(url)) {
            if (ShellErrorRules.isChromeErrorUrl(url)) handleChromeErrorPage()
            return
        }
        if (!loadFailed) {
            failedUrl = ""
            _errorState.value = null
            webView.visibility = View.VISIBLE
        }
    }

    private fun handleChromeErrorPage() {
        webView.visibility = View.INVISIBLE
        val current = _errorState.value
        if (current == null || current.retrying) {
            val kind = if (ShellStatus.isNetworkAvailable(activity)) {
                ShellErrorKind.NETWORK
            } else {
                ShellErrorKind.OFFLINE
            }
            showError(url = null, kind = kind)
        }
    }

    fun onResourceError(url: String?, errorCode: Int, description: String?) {
        if (ShellErrorRules.isIgnorableErrorDescription(description)) return
        val kind = ShellErrorRules.classifyWebError(
            errorCode = errorCode,
            description = description,
            isNetworkAvailable = ShellStatus.isNetworkAvailable(activity),
        )
        showError(
            url = url,
            kind = kind,
            errorCode = errorCode,
            detail = description?.takeIf { it.isNotBlank() },
        )
    }

    fun onHttpError(url: String?, statusCode: Int, reasonPhrase: String?) {
        val reason = reasonPhrase?.trim()?.takeIf { it.isNotEmpty() }
        val detail = if (reason != null) "HTTP $statusCode · $reason" else "HTTP $statusCode"
        showError(
            url = url,
            kind = ShellErrorKind.HTTP,
            statusCode = statusCode,
            detail = detail,
        )
    }

    fun onSslError(url: String?, primaryError: Int) {
        showError(
            url = url,
            kind = ShellErrorKind.SSL,
            errorCode = primaryError,
            detail = "SSL #$primaryError",
        )
    }

    fun onRenderProcessGone() {
        rendererGone = true
        showError(
            url = webView.url ?: failedUrl,
            kind = ShellErrorKind.RENDERER_CRASH,
            detail = "RENDERER_GONE",
            stopWebView = false,
        )
    }

    fun retry() {
        if (rendererGone) {
            runCatching {
                val launchIntent =
                    activity.packageManager.getLaunchIntentForPackage(activity.packageName)
                if (launchIntent != null) {
                    launchIntent.addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK,
                    )
                    activity.startActivity(launchIntent)
                }
                activity.finishAffinity()
            }
            Process.killProcess(Process.myPid())
            return
        }
        val target = WebViewUrl.resolve(failedUrl, WebViewUrl.current, webView.url)
        loadFailed = false
        // Keep WebView hidden until onPageFinished succeeds to avoid flashing chrome-error://
        webView.visibility = View.INVISIBLE
        val existing = _errorState.value
        _errorState.value = (existing ?: ShellErrorState(
            failedUrl = target,
            kind = ShellErrorKind.NETWORK,
        )).copy(
            failedUrl = target,
            retrying = true,
        )
        scheduleTimeout()
        webView.loadUrl(target)
    }

    internal fun handleOverrideUrl(uri: Uri?): Boolean? {
        if (uri == null) return null
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme == "http" || scheme == "https") {
            if (isSameOrigin(uri)) return false
            openExternalUri(uri)
            return true
        }
        if (scheme == "about" || scheme == "data" || scheme == "blob") return false
        openExternalUri(uri)
        return true
    }

    internal fun openExternalUri(uri: Uri) {
        val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val launched = runCatching { activity.startActivity(intent) }.isSuccess
        if (!launched) {
            val text = ShellPrefs.localizedContext(activity)
                .getString(R.string.toast_external_app_unavailable)
            onToast(text, AppToastTone.INFO)
        }
    }

    internal fun isSameOrigin(uri: Uri?): Boolean = AppOrigin.isSameOrigin(uri)

    private fun showError(
        url: String?,
        kind: ShellErrorKind,
        statusCode: Int? = null,
        errorCode: Int? = null,
        detail: String? = null,
        stopWebView: Boolean = true,
    ) {
        cancelTimeout()
        if (stopWebView) {
            webView.stopLoading()
        }
        webView.visibility = View.INVISIBLE
        val existing = _errorState.value
        if (existing != null && !existing.retrying) {
            loadFailed = true
            return
        }
        val resolvedUrl = WebViewUrl.resolve(url, failedUrl, WebViewUrl.current, webView.url)
        failedUrl = resolvedUrl
        loadFailed = true
        _errorState.value = ShellErrorState(
            failedUrl = resolvedUrl,
            kind = kind,
            statusCode = statusCode,
            errorCode = errorCode,
            detail = detail,
            retrying = false,
        )
    }

    private fun scheduleTimeout() {
        handler.removeCallbacks(timeoutRunnable)
        handler.postDelayed(timeoutRunnable, LOAD_TIMEOUT_MS)
    }

    private fun cancelTimeout() {
        handler.removeCallbacks(timeoutRunnable)
    }

    private companion object {
        const val LOAD_TIMEOUT_MS = 30_000L
    }
}

open class ShellWebViewClient(
    internal val delegate: WebViewClient,
    internal val errors: ShellErrorHandler,
) : WebViewClient() {
    private val clientStateLock = Any()
    private val delegateStateField = runCatching {
        delegate.javaClass.getDeclaredField("interceptedState").apply { isAccessible = true }
    }.getOrNull()

    override fun shouldInterceptRequest(
        view: WebView,
        request: WebResourceRequest,
    ): WebResourceResponse? = synchronized(clientStateLock) {
        delegate.shouldInterceptRequest(view, request)
    }

    override fun shouldOverrideUrlLoading(
        view: WebView,
        request: WebResourceRequest,
    ): Boolean {
        if (request.isForMainFrame) {
            val handled = errors.handleOverrideUrl(request.url)
            if (handled != null) return handled
        }
        return delegate.shouldOverrideUrlLoading(view, request)
    }

    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
        synchronized(clientStateLock) {
            delegate.onPageStarted(view, url, favicon)
            runCatching { (delegateStateField?.get(delegate) as? MutableMap<*, *>)?.clear() }
        }
        if (WebViewUrl.isPageUrl(url)) WebViewUrl.current = url
        errors.onPageStarted(url)
    }

    override fun onPageFinished(view: WebView, url: String?) {
        delegate.onPageFinished(view, url)
        if (WebViewUrl.isPageUrl(url)) WebViewUrl.current = url
        errors.onPageFinished(url)
    }

    override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
        delegate.doUpdateVisitedHistory(view, url, isReload)
        if (WebViewUrl.isPageUrl(url)) WebViewUrl.current = url
    }

    override fun onReceivedError(
        view: WebView,
        request: WebResourceRequest,
        error: WebResourceError,
    ) {
        synchronized(clientStateLock) { delegate.onReceivedError(view, request, error) }
        if (request.isForMainFrame) {
            errors.onResourceError(
                url = request.url?.toString(),
                errorCode = error.errorCode,
                description = error.description?.toString(),
            )
        }
    }

    override fun onReceivedHttpError(
        view: WebView,
        request: WebResourceRequest,
        errorResponse: WebResourceResponse,
    ) {
        delegate.onReceivedHttpError(view, request, errorResponse)
        if (request.isForMainFrame && errorResponse.statusCode >= 400) {
            errors.onHttpError(
                url = request.url?.toString(),
                statusCode = errorResponse.statusCode,
                reasonPhrase = errorResponse.reasonPhrase,
            )
        }
    }

    override fun onReceivedSslError(
        view: WebView,
        handler: SslErrorHandler,
        error: SslError,
    ) {
        handler.cancel()
        val failingUrl = error.url
        val mainUrl = view.url
        if (failingUrl.isNullOrBlank() || mainUrl.isNullOrBlank() || failingUrl == mainUrl) {
            errors.onSslError(
                url = failingUrl ?: mainUrl,
                primaryError = error.primaryError,
            )
        }
    }
}

@RequiresApi(Build.VERSION_CODES.O)
class ShellWebViewClient26(
    delegate: WebViewClient,
    errors: ShellErrorHandler,
) : ShellWebViewClient(delegate, errors) {
    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        errors.onRenderProcessGone()
        return true
    }
}
