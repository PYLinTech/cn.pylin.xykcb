package cn.pylin.xykcb

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.webkit.ServiceWorkerControllerCompat
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import cn.pylin.xykcb.ui.components.AppToastController
import cn.pylin.xykcb.ui.components.AppToastHost
import cn.pylin.xykcb.ui.components.AppToastPlacement
import cn.pylin.xykcb.ui.components.AppToastTone
import cn.pylin.xykcb.ui.components.ShellErrorOverlay
import cn.pylin.xykcb.ui.components.UpdateDialogHost
import cn.pylin.xykcb.ui.theme.XykcbTheme
import java.net.URI

internal object WebBackRules {
    private val PRIMARY_ROOT_PATHS = setOf("", "/", "/schedule", "/features", "/mine")

    fun isPrimaryRootUrl(rawUrl: String?): Boolean {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        val path = uri.path.orEmpty().trimEnd('/').ifEmpty { "/" }
        if (path in PRIMARY_ROOT_PATHS) return true
        if (path == "/login") {
            val query = uri.rawQuery.orEmpty()
            val isAddMode = query.split('&').any { it.equals("mode=add", ignoreCase = true) }
            return !isAddMode
        }
        if (path == "/onboarding") {
            val query = uri.rawQuery.orEmpty()
            val isPreview = query.split('&').any { it.equals("preview=1", ignoreCase = true) }
            return !isPreview
        }
        return false
    }
}

class MainActivity : TauriActivity() {

    override val handleBackNavigation: Boolean = false

    private val startupNotificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                val appContext = applicationContext
                ShellExecutors.io.execute {
                    CourseNotificationManager.refreshSchedules(appContext, emitDueNow = true)
                }
            }
        }

    private val webStoragePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            webBridge?.onStoragePermissionResult(granted)
        }

    private var webView: WebView? = null
    private var webBridge: WebViewBridge? = null
    private var chromeDelegate: WebChromeDelegate? = null
    private var shellErrors: ShellErrorHandler? = null
    private lateinit var updateManager: UpdateManager
    private var overlayView: ComposeView? = null
    private var autoUpdateCheckedOnStart = false
    private var lastBackPressedAt = 0L
    private val toastController = AppToastController()

    private val backCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            val view = webView
            if (shellErrors?.isShowingError == true || view == null) {
                handleExitBackPress()
                return
            }
            view.evaluateJavascript(
                "(function(){try{return window.__xykcbHandleBack?window.__xykcbHandleBack()===true:false;}catch(e){return false;}})()",
            ) { result ->
                if (isFinishing || isDestroyed || webView !== view) return@evaluateJavascript
                if (result == "true") return@evaluateJavascript
                if (!WebBackRules.isPrimaryRootUrl(view.url) && view.canGoBack()) {
                    view.goBack()
                } else {
                    handleExitBackPress()
                }
            }
        }
    }

    private fun handleExitBackPress() {
        val now = SystemClock.elapsedRealtime()
        if (lastBackPressedAt > 0L && now - lastBackPressedAt < BACK_EXIT_INTERVAL_MS) {
            backCallback.isEnabled = false
            onBackPressedDispatcher.onBackPressed()
            return
        }
        lastBackPressedAt = now
        val fallbackExitHint = {
            val msg = ShellPrefs.localizedContext(this@MainActivity)
                .getString(R.string.press_back_again_exit)
            toastController.show(msg, AppToastTone.INFO)
        }
        val view = webView
        if (shellErrors?.isShowingError == true || view == null) {
            fallbackExitHint()
            return
        }
        val js = "(function(){try{return window.__xykcbShowExitHint?" +
            "window.__xykcbShowExitHint($BACK_EXIT_INTERVAL_MS)===true:false;}catch(e){return false;}})()"
        view.evaluateJavascript(js) { result ->
            if (isFinishing || isDestroyed) return@evaluateJavascript
            if (result != "true") {
                fallbackExitHint()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ShellPrefs.ensureInitialized(this)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        onBackPressedDispatcher.addCallback(this, backCallback)
        updateManager = UpdateManager(this) { text, tone -> toastController.show(text, tone) }
        applyHighRefreshRate()
        CourseNotificationManager.createNotificationChannel(this)
        requestStartupPermissionsIfNeeded()
    }

    override fun onWebViewCreate(webView: WebView) {
        super.onWebViewCreate(webView)
        this.webView = webView

        configureBrowserParity(webView)
        restoreSystemBars()
        applyAppUserAgent(webView)

        webBridge?.release()
        val bridge = WebViewBridge(
            activity = this,
            webView = webView,
            onOpenSettings = { launchAppSettings() },
            onCheckUpdate = { updateManager.checkForUpdates(manual = true) },
            onToast = { text, tone -> toastController.show(text, tone) },
        )
        webBridge = bridge
        bridge.install()

        chromeDelegate?.release()
        chromeDelegate = null
        shellErrors?.release()
        shellErrors = null

        val errorHandler = ShellErrorHandler(this, webView) { text, tone ->
            toastController.show(text, tone)
        }
        shellErrors = errorHandler
        val chrome = WebChromeDelegate(this, webView, errorHandler)
        chromeDelegate = chrome

        webView.post {
            if (isFinishing || isDestroyed || this.webView !== webView) return@post
            errorHandler.install()
            chrome.install()
            attachComposeOverlay(errorHandler)
            ViewCompat.requestApplyInsets(webView)
        }

        ViewCompat.setOnApplyWindowInsetsListener(webView) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val imeVisible = insets.isVisible(WindowInsetsCompat.Type.ime()) && ime.bottom > 0
            if (view.paddingLeft != 0 ||
                view.paddingTop != 0 ||
                view.paddingRight != 0 ||
                view.paddingBottom != 0
            ) {
                view.setPadding(0, 0, 0, 0)
            }
            val netImeBottom = (ime.bottom - bars.bottom).coerceAtLeast(0)
            val density = resources.displayMetrics.density.coerceAtLeast(1f)
            fun toCssPx(px: Int): Float = kotlin.math.round(px / density * 100f) / 100f
            webBridge?.updateWindowInsets(
                top = toCssPx(bars.top),
                bottom = toCssPx(bars.bottom),
                left = toCssPx(bars.left),
                right = toCssPx(bars.right),
                ime = if (imeVisible) toCssPx(netImeBottom) else 0f,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowInsetsCompat.CONSUMED
            } else {
                insets
            }
        }
        ViewCompat.requestApplyInsets(webView)
    }

    override fun onResume() {
        super.onResume()
        backCallback.isEnabled = true
        lastBackPressedAt = 0L
        applyHighRefreshRate()
        restoreSystemBars()

        updateManager.refreshInstallPermissionState()

        val appContext = applicationContext
        ShellExecutors.io.execute {
            CourseNotificationManager.refreshSchedulesIfNeeded(appContext)
            CourseWidgetProvider.updateAllNow(appContext)
        }

        if (!autoUpdateCheckedOnStart) {
            autoUpdateCheckedOnStart = true
            updateManager.checkForUpdates(manual = false)
        }
    }

    override fun onPause() {
        runCatching { CookieManager.getInstance().flush() }
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        restoreSystemBars()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyHighRefreshRate()
        restoreSystemBars()
        CourseWidgetProvider.refreshAll(applicationContext)
        webView?.let { ViewCompat.requestApplyInsets(it) }
    }

    override fun onDestroy() {
        (overlayView?.parent as? ViewGroup)?.removeView(overlayView)
        overlayView = null
        chromeDelegate?.release()
        chromeDelegate = null
        shellErrors?.release()
        shellErrors = null
        webBridge?.release()
        webBridge = null
        if (::updateManager.isInitialized) {
            updateManager.release()
        }
        webView = null
        super.onDestroy()
    }

    internal fun requestWebStoragePermission() {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            webStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    internal fun launchAppSettings() {
        if (isFinishing || isDestroyed) return
        startActivity(Intent(this, AppSettingsActivity::class.java))
    }

    internal fun restoreSystemBars() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
        controller.show(WindowInsetsCompat.Type.systemBars())
        applySystemBarAppearance(ShellPrefs.appearance.value.themeMode)
    }

    private fun configureBrowserParity(view: WebView) {
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(view, true)
        }

        view.settings.apply {
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            cacheMode = WebSettings.LOAD_DEFAULT
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            textZoom = 100
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            loadsImagesAutomatically = true
            allowContentAccess = true
            allowFileAccess = false
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(true)
        }

        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(view.settings, false)
        }

        if (WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_BASIC_USAGE)) {
            runCatching {
                ServiceWorkerControllerCompat.getInstance().serviceWorkerWebSettings.apply {
                    if (WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_CACHE_MODE)) {
                        cacheMode = WebSettings.LOAD_DEFAULT
                    }
                    if (WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_CONTENT_ACCESS)) {
                        allowContentAccess = true
                    }
                    if (WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_FILE_ACCESS)) {
                        allowFileAccess = false
                    }
                    if (WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_BLOCK_NETWORK_LOADS)) {
                        blockNetworkLoads = false
                    }
                }
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            view.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        }
    }

    private fun requestStartupPermissionsIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            val appContext = applicationContext
            ShellExecutors.io.execute {
                CourseNotificationManager.refreshSchedules(appContext, emitDueNow = true)
            }
            return
        }
        if (ShellPrefs.notificationAsked(this)) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            ShellPrefs.markNotificationAsked(this)
            val appContext = applicationContext
            ShellExecutors.io.execute {
                CourseNotificationManager.refreshSchedules(appContext, emitDueNow = true)
            }
            return
        }
        ShellPrefs.markNotificationAsked(this)
        runCatching {
            startupNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun attachComposeOverlay(errorHandler: ShellErrorHandler) {
        (overlayView?.parent as? ViewGroup)?.removeView(overlayView)
        val compose = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                val appearance by ShellPrefs.appearance.collectAsStateWithLifecycle()
                val errorState by errorHandler.errorState.collectAsStateWithLifecycle()
                val updateState by updateManager.uiState.collectAsStateWithLifecycle()

                LaunchedEffect(appearance.themeMode) {
                    applySystemBarAppearance(appearance.themeMode)
                }

                XykcbTheme(appearance = appearance) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        errorState?.let { err ->
                            ShellErrorOverlay(
                                state = err,
                                onRetry = { errorHandler.retry() },
                                onOpenSettings = { launchAppSettings() },
                            )
                        }
                        UpdateDialogHost(state = updateState, manager = updateManager)
                        AppToastHost(
                            controller = toastController,
                            placement = AppToastPlacement.TOP,
                        )
                    }
                }
            }
        }
        addContentView(
            compose,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        overlayView = compose
    }

    private fun applySystemBarAppearance(themeMode: String) {
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val isDark = when (themeMode) {
            ShellPrefs.THEME_DARK -> true
            ShellPrefs.THEME_LIGHT -> false
            else -> systemDark
        }
        val bgColor = if (isDark) Color.BLACK else Color.WHITE
        window.decorView.setBackgroundColor(bgColor)
        webView?.setBackgroundColor(bgColor)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = !isDark
        controller.isAppearanceLightNavigationBars = !isDark
    }

    private fun applyAppUserAgent(view: WebView) {
        val settings = view.settings
        val base = settings.userAgentString.orEmpty()
            .replace(UA_TOKEN_RE, "")
            .trim()
        if (base.isEmpty()) return
        val versionName = ShellStatus.currentVersionName(this)
        val versionCode = ShellStatus.currentVersionCode(this)
        settings.userAgentString = "$base XYKCBApp/$versionName (Android; Build/$versionCode)"
    }

    private fun applyHighRefreshRate() {
        val currentDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay
        } ?: return
        val activeMode = currentDisplay.mode ?: return
        val params = window.attributes
        val bestMode = currentDisplay.supportedModes
            .filter {
                it.physicalWidth == activeMode.physicalWidth &&
                    it.physicalHeight == activeMode.physicalHeight
            }
            .maxByOrNull { it.refreshRate }
            ?: return
        if (params.preferredDisplayModeId == bestMode.modeId) return
        if (bestMode.refreshRate <= activeMode.refreshRate && params.preferredDisplayModeId == 0) return
        params.preferredDisplayModeId = bestMode.modeId
        window.attributes = params
    }

    private companion object {
        const val BACK_EXIT_INTERVAL_MS = 2_000L
        val UA_TOKEN_RE = Regex("""\s*XYKCBApp/\S+\s*\([^)]*\)""", RegexOption.IGNORE_CASE)
    }
}
