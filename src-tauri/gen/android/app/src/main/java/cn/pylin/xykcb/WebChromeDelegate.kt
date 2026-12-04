package cn.pylin.xykcb

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.webkit.ConsoleMessage
import android.webkit.GeolocationPermissions
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.MimeTypeMap
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebChromeClient.FileChooserParams
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.result.ActivityResult
import androidx.core.net.toUri
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

class WebChromeDelegate(
    private val activity: MainActivity,
    private val webView: WebView,
    private val shellErrors: ShellErrorHandler,
) {
    private var chromeDelegate: WebChromeClient? = null
    private var installed = false
    private var pendingFileCallback: ValueCallback<Array<Uri?>?>? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val transientPopups = HashSet<WebView>()

    fun install() {
        if (installed) return
        val current = (if (WebViewFeature.isFeatureSupported(WebViewFeature.GET_WEB_CHROME_CLIENT)) {
            WebViewCompat.getWebChromeClient(webView)
        } else {
            null
        }) ?: WebChromeClient()
        installed = true
        val base = (current as? DelegateClient)?.delegate ?: current
        chromeDelegate = base
        webView.webChromeClient = DelegateClient(base, this)
    }

    internal fun createWindow(resultMsg: Message?): Boolean {
        val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
        if (activity.isFinishing || activity.isDestroyed) return false
        val transient = WebView(activity)
        transientPopups.add(transient)
        var handled = false
        val destroyTransient: () -> Unit = {
            transientPopups.remove(transient)
            runCatching {
                transient.stopLoading()
                transient.destroy()
            }
        }
        val timeoutRunnable = Runnable {
            if (handled) return@Runnable
            handled = true
            destroyTransient()
        }
        mainHandler.postDelayed(timeoutRunnable, 15_000L)
        transient.webViewClient = object : WebViewClient() {
            private fun routeAndDestroy(uri: Uri?) {
                if (handled) return
                handled = true
                mainHandler.removeCallbacks(timeoutRunnable)
                if (uri != null) {
                    val scheme = uri.scheme?.lowercase().orEmpty()
                    if ((scheme == "http" || scheme == "https") && shellErrors.isSameOrigin(uri)) {
                        webView.loadUrl(uri.toString())
                    } else if (scheme != "about" && scheme != "javascript") {
                        shellErrors.openExternalUri(uri)
                    }
                }
                destroyTransient()
            }

            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest,
            ): Boolean {
                routeAndDestroy(request.url)
                return true
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                routeAndDestroy(url?.let { runCatching { it.toUri() }.getOrNull() })
            }
        }
        transport.webView = transient
        resultMsg.sendToTarget()
        return true
    }

    internal fun chooseFile(
        callback: ValueCallback<Array<Uri?>?>,
        params: FileChooserParams,
    ): Boolean {
        if (!installed || activity.isFinishing || activity.isDestroyed) {
            callback.onReceiveValue(null)
            return true
        }
        cancelPendingFile()
        pendingFileCallback = callback
        return launchPicker(callback, params)
    }

    private fun launchPicker(
        callback: ValueCallback<Array<Uri?>?>,
        params: FileChooserParams,
    ): Boolean {
        val intent = runCatching { params.createIntent() }.getOrElse {
            cancelPendingFile()
            return true
        }
        if (params.mode == FileChooserParams.MODE_OPEN_MULTIPLE) {
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        if (intent.type.isNullOrBlank()) intent.type = "*/*"
        val type = intent.type.orEmpty()
        if (params.acceptTypes.size > 1 || type.startsWith(".")) {
            val validTypes = validTypes(params.acceptTypes)
            if (validTypes.isNotEmpty()) {
                intent.putExtra(Intent.EXTRA_MIME_TYPES, validTypes)
            }
            if (validTypes.size > 1) {
                intent.type = "*/*"
            } else if (type.startsWith(".")) {
                intent.type = validTypes.firstOrNull() ?: "*/*"
            }
        }

        val launched = startForResult(callback, intent) { result ->
            val data = result?.data
            val clip = data?.clipData
            val values: Array<Uri?>? = if (result?.resultCode == Activity.RESULT_OK && clip != null) {
                Array(clip.itemCount) { clip.getItemAt(it).uri }
            } else {
                FileChooserParams.parseResult(result?.resultCode ?: Activity.RESULT_CANCELED, data)
            }
            callback.onReceiveValue(values)
        }
        if (!launched) {
            pendingFileCallback = null
            callback.onReceiveValue(null)
        }
        return true
    }

    private fun startForResult(
        callback: ValueCallback<Array<Uri?>?>,
        intent: Intent,
        onResult: (ActivityResult?) -> Unit,
    ): Boolean = try {
        activity.launchActivityForResult(intent) { result ->
            if (pendingFileCallback !== callback) return@launchActivityForResult
            pendingFileCallback = null
            onResult(result)
        }
        true
    } catch (_: Exception) {
        false
    }

    private fun validTypes(types: Array<String>): Array<String> {
        val result = ArrayList<String>()
        val map = MimeTypeMap.getSingleton()
        types.forEach { raw ->
            val mime = if (raw.startsWith(".")) {
                map.getMimeTypeFromExtension(raw.substring(1))
            } else {
                raw
            }
            if (!mime.isNullOrBlank() && mime !in result) result.add(mime)
        }
        return result.toTypedArray()
    }

    private fun cancelPendingFile() {
        pendingFileCallback?.onReceiveValue(null)
        pendingFileCallback = null
    }

    fun release() {
        mainHandler.removeCallbacksAndMessages(null)
        val popups = transientPopups.toList()
        transientPopups.clear()
        popups.forEach { popup ->
            runCatching {
                popup.stopLoading()
                popup.destroy()
            }
        }
        cancelPendingFile()
        val base = chromeDelegate
        chromeDelegate = null
        val current = if (WebViewFeature.isFeatureSupported(WebViewFeature.GET_WEB_CHROME_CLIENT)) {
            WebViewCompat.getWebChromeClient(webView)
        } else {
            null
        }
        if (base != null && current is DelegateClient && current.owner === this) {
            webView.webChromeClient = base
        }
        installed = false
    }
}

private class DelegateClient(
    internal val delegate: WebChromeClient,
    internal val owner: WebChromeDelegate,
) : WebChromeClient() {
    override fun onCreateWindow(
        view: WebView,
        isDialog: Boolean,
        isUserGesture: Boolean,
        resultMsg: Message?,
    ): Boolean = owner.createWindow(resultMsg)

    override fun onPermissionRequest(request: PermissionRequest) {
        delegate.onPermissionRequest(request)
    }

    override fun onGeolocationPermissionsShowPrompt(
        origin: String,
        callback: GeolocationPermissions.Callback,
    ) {
        delegate.onGeolocationPermissionsShowPrompt(origin, callback)
    }

    override fun onShowFileChooser(
        webView: WebView,
        filePathCallback: ValueCallback<Array<Uri?>?>?,
        fileChooserParams: FileChooserParams,
    ): Boolean {
        val callback = filePathCallback ?: return false
        return owner.chooseFile(callback, fileChooserParams)
    }

    override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean =
        delegate.onConsoleMessage(consoleMessage)

    override fun onJsAlert(
        view: WebView,
        url: String,
        message: String,
        result: JsResult,
    ): Boolean = delegate.onJsAlert(view, url, message, result)

    override fun onJsConfirm(
        view: WebView,
        url: String,
        message: String,
        result: JsResult,
    ): Boolean = delegate.onJsConfirm(view, url, message, result)

    override fun onJsPrompt(
        view: WebView,
        url: String,
        message: String,
        defaultValue: String,
        result: JsPromptResult,
    ): Boolean = delegate.onJsPrompt(view, url, message, defaultValue, result)

    override fun onReceivedTitle(view: WebView, title: String) {
        delegate.onReceivedTitle(view, title)
    }

    override fun getDefaultVideoPoster(): Bitmap? = delegate.defaultVideoPoster
}
