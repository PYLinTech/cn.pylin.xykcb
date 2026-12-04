package cn.pylin.xykcb

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.URLUtil
import android.webkit.WebView
import androidx.core.net.toUri
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import cn.pylin.xykcb.ui.components.AppToastTone
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

internal object QqGroupLinks {
    private val GROUP_KEY_RE = Regex("^[A-Za-z0-9_-]{8,128}$")
    private val GROUP_NUMBER_RE = Regex("^\\d{5,20}$")

    fun buildJoinUrl(rawKey: String?): String? {
        val key = rawKey?.trim().orEmpty()
        if (!GROUP_KEY_RE.matches(key)) return null
        return "mqqopensdkapi://bizAgent/qm/qr?url=http%3A%2F%2Fqm.qq.com%2Fcgi-bin%2Fqm%2Fqr%3Ffrom%3Dapp%26p%3Dandroid%26jump_from%3Dwebapi%26k%3D$key"
    }

    fun sanitizeGroupNumber(rawNumber: String?): String? {
        val number = rawNumber?.trim().orEmpty()
        return number.takeIf { GROUP_NUMBER_RE.matches(it) }
    }
}

class WebViewBridge(
    private val activity: MainActivity,
    private val webView: WebView,
    private val onOpenSettings: () -> Unit,
    private val onCheckUpdate: () -> Unit,
    private val onToast: (String, AppToastTone) -> Unit = { _, _ -> },
) {
    private data class PendingHttpDownload(
        val url: String,
        val userAgent: String?,
        val contentDisposition: String?,
        val mimeType: String?,
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val token = UUID.randomUUID().toString()
    private val sessions = ConcurrentHashMap<String, DownloadSink>()

    @Volatile private var pendingHttpDownload: PendingHttpDownload? = null
    @Volatile private var insetTop = 0f
    @Volatile private var insetBottom = 0f
    @Volatile private var insetLeft = 0f
    @Volatile private var insetRight = 0f
    @Volatile private var imeHeight = 0f
    @Volatile private var released = false

    @SuppressLint("AddJavascriptInterface")
    fun install() {
        runCatching { webView.addJavascriptInterface(Bridge(), JS_NAME) }
            .onFailure { Log.w(TAG, "Unable to register JS bridge", it) }

        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            val versionName = ShellStatus.currentVersionName(activity)
            val versionCode = ShellStatus.currentVersionCode(activity)
            val script = SCRIPT
                .replace(TOKEN_PLACEHOLDER, JSONObject.quote(token))
                .replace(VERSION_NAME_PLACEHOLDER, JSONObject.quote(versionName))
                .replace(VERSION_CODE_PLACEHOLDER, versionCode.toString())
                .replace(PACKAGE_NAME_PLACEHOLDER, JSONObject.quote(activity.packageName))
            runCatching {
                val origins = allowedDocumentStartOrigins()
                if (origins.isNotEmpty()) {
                    WebViewCompat.addDocumentStartJavaScript(webView, script, origins)
                }
            }.onFailure { Log.w(TAG, "Unable to install document-start script", it) }
        } else {
            Log.w(TAG, "DOCUMENT_START_SCRIPT is not supported by this WebView")
        }

        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            handleDownload(url, userAgent, contentDisposition, mimeType)
        }
    }

    fun onStoragePermissionResult(granted: Boolean) {
        val pending = pendingHttpDownload
        pendingHttpDownload = null
        if (released) return
        if (!granted) {
            showToast(R.string.toast_storage_permission)
            return
        }
        if (pending != null) {
            WebDownloads.enqueue(
                activity,
                pending.url,
                pending.userAgent,
                pending.contentDisposition,
                pending.mimeType,
            ) {
                if (!released) showToast(R.string.toast_download_failed)
            }
        }
    }

    fun updateWindowInsets(
        top: Float,
        bottom: Float,
        left: Float,
        right: Float,
        ime: Float,
    ) {
        if (insetTop == top &&
            insetBottom == bottom &&
            insetLeft == left &&
            insetRight == right &&
            imeHeight == ime
        ) {
            return
        }
        insetTop = top
        insetBottom = bottom
        insetLeft = left
        insetRight = right
        imeHeight = ime
        val script = "window.__xykcbSetInsets&&window.__xykcbSetInsets($top,$bottom,$left,$right,$ime);"
        runJs(script)
    }

    fun release() {
        if (released) return
        released = true
        mainHandler.removeCallbacksAndMessages(null)
        pendingHttpDownload = null
        abortAllSessions()
        runCatching { webView.removeJavascriptInterface(JS_NAME) }
    }

    private fun handleDownload(
        url: String?,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
    ) {
        val target = url.orEmpty()
        if (target.isBlank()) return
        if (target.startsWith("http://", true) || target.startsWith("https://", true)) {
            if (!DownloadNames.canWritePublic(activity)) {
                pendingHttpDownload = PendingHttpDownload(target, userAgent, contentDisposition, mimeType)
                mainHandler.post {
                    if (!released) activity.requestWebStoragePermission()
                }
                return
            }
            WebDownloads.enqueue(activity, target, userAgent, contentDisposition, mimeType) {
                if (!released) showToast(R.string.toast_download_failed)
            }
            return
        }
        if (target.startsWith("blob:", true) || target.startsWith("data:", true)) {
            val guessed = runCatching { URLUtil.guessFileName(target, contentDisposition, mimeType) }
                .getOrDefault("download.bin")
            val name = DownloadNames.sanitize(guessed)
            runJs(
                "window.__xykcbWeb && window.__xykcbWeb.saveUrl(" +
                    JSONObject.quote(target) + "," + JSONObject.quote(name) + ");",
            )
            return
        }
        showToast(R.string.toast_download_failed)
    }

    private fun beginDownloadSink(name: String, mime: String? = null): String {
        val sink = DownloadSinks.create(activity, DownloadNames.sanitize(name), mime)
        if (sink == null) {
            if (!DownloadNames.canWritePublic(activity)) {
                showToast(R.string.toast_storage_permission)
                mainHandler.post {
                    if (!released) activity.requestWebStoragePermission()
                }
            } else {
                showToast(R.string.toast_download_failed)
            }
            return ""
        }
        val id = UUID.randomUUID().toString()
        sessions[id] = sink
        return id
    }

    private fun writeSession(id: String, base64: String): Boolean {
        if (base64.length > MAX_CHUNK_CHARS) {
            abortSession(id)
            return false
        }
        val session = sessions[id] ?: return false
        return try {
            session.write(base64)
            true
        } catch (_: Exception) {
            abortSession(id)
            false
        }
    }

    private fun finishSession(id: String): String {
        val session = sessions.remove(id) ?: return ""
        return try {
            val name = session.finish()
            showToastText(
                ShellPrefs.localizedContext(activity).getString(R.string.toast_saved_to_downloads, name),
            )
            name
        } catch (_: Exception) {
            session.abort()
            ""
        }
    }

    private fun abortSession(id: String) {
        sessions.remove(id)?.abort()
    }

    private fun abortAllSessions() {
        sessions.keys.toList().forEach { abortSession(it) }
    }

    private fun liveWebUrl(): String? {
        if (released) return null
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return runCatching { webView.url }.getOrNull()
        }
        var value: String? = null
        val latch = CountDownLatch(1)
        mainHandler.post {
            if (!released) value = runCatching { webView.url }.getOrNull()
            latch.countDown()
        }
        runCatching { latch.await(1000, TimeUnit.MILLISECONDS) }
        return value
    }

    private fun allowedDocumentStartOrigins(): Set<String> =
        AppOrigin.originString(BuildConfig.APP_URL)?.let { setOf(it) } ?: emptySet()

    private fun isTrustedAppOrigin(): Boolean {
        val raw = liveWebUrl() ?: return false
        val current = runCatching { raw.toUri() }.getOrNull() ?: return false
        return AppOrigin.isSameOrigin(current)
    }

    private fun runJs(script: String) {
        if (released) return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runCatching { webView.evaluateJavascript(script, null) }
        } else {
            mainHandler.post {
                if (!released) runCatching { webView.evaluateJavascript(script, null) }
            }
        }
    }

    private fun showToast(resId: Int, tone: AppToastTone = AppToastTone.INFO) {
        showToastText(ShellPrefs.localizedContext(activity).getString(resId), tone)
    }

    private fun showToastText(text: String, tone: AppToastTone = AppToastTone.INFO) {
        mainHandler.post {
            if (!released && !activity.isFinishing && !activity.isDestroyed) {
                onToast(text, tone)
            }
        }
    }

    private fun openQQGroup(joinUrl: String, groupNumber: String?) {
        val intent = Intent(Intent.ACTION_VIEW, joinUrl.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val launched = runCatching { activity.startActivity(intent) }.isSuccess
        if (launched) return
        if (groupNumber != null) {
            val copied = runCatching {
                val clipboard = activity.getSystemService(ClipboardManager::class.java) ?: return@runCatching false
                clipboard.setPrimaryClip(ClipData.newPlainText("QQ Group", groupNumber))
                true
            }.getOrDefault(false)
            if (copied) {
                showToast(R.string.toast_qq_jump_failed_copied, AppToastTone.INFO)
                return
            }
        }
        showToast(R.string.toast_external_app_unavailable, AppToastTone.INFO)
    }

    private fun validToken(value: String): Boolean = value == token

    inner class Bridge {
        @JavascriptInterface
        fun openSettings(token: String): Boolean {
            if (!validToken(token) || !isTrustedAppOrigin()) return false
            mainHandler.post {
                if (!released && isTrustedAppOrigin()) onOpenSettings()
            }
            return true
        }

        @JavascriptInterface
        fun checkUpdate(token: String): Boolean {
            if (!validToken(token) || !isTrustedAppOrigin()) return false
            mainHandler.post {
                if (!released && isTrustedAppOrigin()) onCheckUpdate()
            }
            return true
        }

        @JavascriptInterface
        fun joinQQGroup(token: String, groupKey: String, groupNumber: String): Boolean {
            if (!validToken(token) || !isTrustedAppOrigin()) return false
            val joinUrl = QqGroupLinks.buildJoinUrl(groupKey) ?: return false
            val sanitizedNumber = QqGroupLinks.sanitizeGroupNumber(groupNumber)
            mainHandler.post {
                if (!released && isTrustedAppOrigin()) openQQGroup(joinUrl, sanitizedNumber)
            }
            return true
        }

        @JavascriptInterface
        fun syncAppearance(token: String, themeMode: String, brandHex: String, lang: String) {
            if (!validToken(token) || !isTrustedAppOrigin()) return
            mainHandler.post {
                if (!released) {
                    val prev = ShellPrefs.appearance.value
                    ShellPrefs.updateAppearance(activity, themeMode, brandHex, lang)
                    val next = ShellPrefs.appearance.value
                    if (prev != next) {
                        CourseWidgetProvider.refreshAll(activity.applicationContext)
                    }
                    if (prev.language != next.language) {
                        CourseNotificationManager.createNotificationChannel(activity.applicationContext)
                    }
                }
            }
        }

        @JavascriptInterface
        fun syncScheduleSnapshot(token: String, payload: String) {
            if (!validToken(token) || !isTrustedAppOrigin()) return
            if (payload.isBlank() || payload.length > MAX_SNAPSHOT_CHARS) return
            val appContext = activity.applicationContext
            runCatching {
                ShellExecutors.io.execute {
                    val changed = CourseDataStore.save(appContext, payload)
                    if (changed) {
                        CourseWidgetProvider.updateAllNow(appContext)
                        CourseNotificationManager.refreshSchedules(appContext)
                    }
                }
            }
        }

        @JavascriptInterface
        fun windowInsets(token: String): String {
            if (!validToken(token)) return ""
            return JSONObject()
                .put("top", insetTop.toDouble())
                .put("bottom", insetBottom.toDouble())
                .put("left", insetLeft.toDouble())
                .put("right", insetRight.toDouble())
                .put("imeHeight", imeHeight.toDouble())
                .toString()
        }

        @JavascriptInterface
        fun beginBlobDownload(token: String, name: String, mime: String): String {
            if (!validToken(token)) return ""
            return beginDownloadSink(name, mime)
        }

        @JavascriptInterface
        fun writeSaveChunk(token: String, id: String, base64: String): Boolean {
            if (!validToken(token)) return false
            return writeSession(id, base64)
        }

        @JavascriptInterface
        fun finishSave(token: String, id: String): String {
            if (!validToken(token)) return ""
            return finishSession(id)
        }

        @JavascriptInterface
        fun abortSave(token: String, id: String) {
            if (!validToken(token)) return
            abortSession(id)
        }

        @JavascriptInterface
        fun abortAllSaves(token: String) {
            if (!validToken(token)) return
            abortAllSessions()
        }

        @JavascriptInterface
        fun readLegacyLoginUser(token: String): String {
            if (!validToken(token)) return ""
            return LegacyLoginBridge.readLegacyLoginUserJson(activity.applicationContext).orEmpty()
        }

        @JavascriptInterface
        fun consumeLegacyLoginUser(token: String) {
            if (!validToken(token)) return
            LegacyLoginBridge.clearLegacyCredentials(activity.applicationContext)
        }
    }

    private companion object {
        private const val TAG = "WebViewBridge"
        private const val JS_NAME = "XYKCBBridge"
        private const val TOKEN_PLACEHOLDER = "__XYKCB_TOKEN__"
        private const val VERSION_NAME_PLACEHOLDER = "__XYKCB_VERSION_NAME__"
        private const val VERSION_CODE_PLACEHOLDER = "__XYKCB_VERSION_CODE__"
        private const val PACKAGE_NAME_PLACEHOLDER = "__XYKCB_PACKAGE_NAME__"
        private const val MAX_CHUNK_CHARS = 8 * 1024 * 1024
        private const val MAX_SNAPSHOT_CHARS = 4 * 1024 * 1024

        private val SCRIPT = """
(function () {
  'use strict';
  if (window.top !== window) return;
  if (window.__xykcbBridgeInstalled) return;
  var native = window.XYKCBBridge;
  if (!native) return;
  window.__xykcbBridgeInstalled = true;

  var token = __XYKCB_TOKEN__;
  var versionName = __XYKCB_VERSION_NAME__;
  var versionCode = __XYKCB_VERSION_CODE__;
  var packageName = __XYKCB_PACKAGE_NAME__;
  var SAVE_CHUNK = 262144;
  var blobUrlMap = new Map();

  try {
    var legacyLogin = String(native.readLegacyLoginUser(token) || '');
    if (legacyLogin) {
      var existingCommonRaw = Storage.prototype.getItem.call(localStorage, 'xykcb:common');
      var hasV5Accounts = false;
      if (existingCommonRaw) {
        try {
          var parsedCommon = JSON.parse(existingCommonRaw);
          hasV5Accounts = Boolean(
            parsedCommon &&
            parsedCommon.auth &&
            Array.isArray(parsedCommon.auth.accounts) &&
            parsedCommon.auth.accounts.length > 0
          );
        } catch (_) {}
      }
      if (!hasV5Accounts && !Storage.prototype.getItem.call(localStorage, 'login_user')) {
        Storage.prototype.setItem.call(localStorage, 'login_user', legacyLogin);
      }
      native.consumeLegacyLoginUser(token);
    }
  } catch (_) {}

  function applyInsets(top, bottom, left, right, imeHeight) {
    var root = document.documentElement;
    if (!root) return;
    root.style.setProperty('--xykcb-inset-top', Math.max(0, Number(top) || 0) + 'px');
    root.style.setProperty('--xykcb-inset-bottom', Math.max(0, Number(bottom) || 0) + 'px');
    root.style.setProperty('--xykcb-inset-left', Math.max(0, Number(left) || 0) + 'px');
    root.style.setProperty('--xykcb-inset-right', Math.max(0, Number(right) || 0) + 'px');
    root.style.setProperty('--xykcb-ime-height', Math.max(0, Number(imeHeight) || 0) + 'px');
    try {
      window.dispatchEvent(new CustomEvent('xykcb-insets-change', {
        detail: { top: top, bottom: bottom, left: left, right: right, imeHeight: imeHeight }
      }));
    } catch (_) {}
  }

  function readInsets() {
    try {
      var data = JSON.parse(String(native.windowInsets(token) || '{}'));
      applyInsets(data.top, data.bottom, data.left, data.right, data.imeHeight);
    } catch (_) {}
  }
  window.__xykcbSetInsets = applyInsets;
  readInsets();

  var lastAppearance = '';
  function readActiveAccountSection() {
    try {
      var commonRaw = Storage.prototype.getItem.call(localStorage, 'xykcb:common');
      var common = commonRaw ? JSON.parse(commonRaw) : null;
      var activeId = common && common.auth && typeof common.auth.activeAccountId === 'string'
        ? common.auth.activeAccountId.trim()
        : '';
      var chunk = null;
      if (activeId) {
        var acctRaw = Storage.prototype.getItem.call(localStorage, 'xykcb:account:' + activeId);
        if (acctRaw) chunk = JSON.parse(acctRaw);
      } else if (common && common.guest && typeof common.guest === 'object') {
        chunk = common.guest;
      }
      return { activeId: activeId, chunk: chunk };
    } catch (_) {
      return { activeId: '', chunk: null };
    }
  }

  function resolveThemeMode() {
    var ds = document.documentElement && document.documentElement.dataset;
    var domMode = ds ? ds.themeMode : '';
    if (domMode === 'light' || domMode === 'dark' || domMode === 'system') {
      return domMode;
    }
    var attr = ds ? ds.theme : '';
    return attr === 'dark' ? 'dark' : (attr === 'light' ? 'light' : 'system');
  }

  function syncAppearanceValues(themeMode, brandHex, lang) {
    var mode = themeMode === 'light' || themeMode === 'dark' || themeMode === 'system'
      ? themeMode
      : resolveThemeMode();
    var hex = typeof brandHex === 'string' ? brandHex.trim() : '';
    var locale = typeof lang === 'string' && lang.trim() ? lang.trim() : 'zh-CN';
    var signature = mode + '|' + hex + '|' + locale;
    if (signature === lastAppearance) return;
    lastAppearance = signature;
    try {
      native.syncAppearance(token, mode, hex, locale);
    } catch (_) {}
  }

  function syncAppearanceNow() {
    var root = document.documentElement;
    if (!root) return;
    var themeMode = resolveThemeMode();
    var brandHex = (root.style && root.style.getPropertyValue('--brand') || '').trim();
    var lang = (root.lang || '').trim() || 'zh-CN';
    syncAppearanceValues(themeMode, brandHex, lang);
  }

  var lastScheduleSnapshot = '';
  var scheduleSyncTimer = 0;
  function buildSanitizedSnapshot() {
    var state = readActiveAccountSection();
    var chunk = state.chunk;
    if (!chunk || typeof chunk !== 'object') {
      return JSON.stringify({
        version: 5,
        activeAccountId: state.activeId || ''
      });
    }
    return JSON.stringify({
      version: 5,
      activeAccountId: state.activeId || '',
      settings: chunk.settings && typeof chunk.settings === 'object' ? {
        largeSection: chunk.settings.largeSection !== false,
        showWeekend: chunk.settings.showWeekend !== false,
        language: typeof chunk.settings.language === 'string' ? chunk.settings.language : 'zh-cn'
      } : null,
      scheduleCache: chunk.scheduleCache || null,
      localTerms: chunk.localTerms || null,
      customCourses: Array.isArray(chunk.customCourses) ? chunk.customCourses : null,
      bootSnapshot: chunk.bootSnapshot || null
    });
  }

  function syncScheduleSnapshotNow() {
    try {
      var json = buildSanitizedSnapshot();
      if (!json || json === lastScheduleSnapshot) return;
      lastScheduleSnapshot = json;
      native.syncScheduleSnapshot(token, json);
    } catch (_) {}
  }

  function scheduleSnapshotSyncSoon() {
    if (scheduleSyncTimer) clearTimeout(scheduleSyncTimer);
    scheduleSyncTimer = setTimeout(function () {
      scheduleSyncTimer = 0;
      syncScheduleSnapshotNow();
    }, 300);
  }

  try {
    var origSetItem = Storage.prototype.setItem;
    var origRemoveItem = Storage.prototype.removeItem;
    var origClear = Storage.prototype.clear;
    Storage.prototype.setItem = function (key, value) {
      origSetItem.call(this, key, value);
      if (this === localStorage) {
        var k = String(key);
        if (k === 'xykcb:common' || k.indexOf('xykcb:account:') === 0) {
          scheduleSnapshotSyncSoon();
        }
      }
    };
    Storage.prototype.removeItem = function (key) {
      origRemoveItem.call(this, key);
      if (this === localStorage) {
        var k = String(key);
        if (k === 'xykcb:common' || k.indexOf('xykcb:account:') === 0) {
          scheduleSnapshotSyncSoon();
        }
      }
    };
    Storage.prototype.clear = function () {
      origClear.call(this);
      if (this === localStorage) {
        scheduleSnapshotSyncSoon();
      }
    };
  } catch (_) {}

  var appearanceObserved = false;
  function installAppearanceObserver() {
    if (appearanceObserved) return;
    var root = document.documentElement;
    if (!root) return;
    appearanceObserved = true;
    syncAppearanceNow();
    syncScheduleSnapshotNow();
    if (typeof MutationObserver === 'undefined') return;
    new MutationObserver(syncAppearanceNow).observe(root, {
      attributes: true,
      attributeFilter: ['data-theme', 'data-theme-mode', 'data-brand', 'lang', 'style']
    });
  }

  if (!document.documentElement) {
    if (typeof MutationObserver !== 'undefined') {
      var bootRootObserver = new MutationObserver(function () {
        if (document.documentElement) {
          bootRootObserver.disconnect();
          readInsets();
          installAppearanceObserver();
        }
      });
      bootRootObserver.observe(document, { childList: true, subtree: true });
    }
    document.addEventListener('DOMContentLoaded', function () {
      readInsets();
      installAppearanceObserver();
    }, { once: true });
  } else {
    installAppearanceObserver();
    if (document.readyState === 'loading') {
      document.addEventListener('DOMContentLoaded', syncScheduleSnapshotNow, { once: true });
    }
  }
  window.addEventListener('load', syncScheduleSnapshotNow);
  document.addEventListener('visibilitychange', function () {
    if (document.visibilityState === 'hidden') {
      syncScheduleSnapshotNow();
    }
  });

  function text(value, limit) {
    return String(value == null ? '' : value).slice(0, limit);
  }

  if (typeof URL !== 'undefined' && typeof URL.createObjectURL === 'function') {
    var origCreateObjectURL = URL.createObjectURL.bind(URL);
    var origRevokeObjectURL = URL.revokeObjectURL ? URL.revokeObjectURL.bind(URL) : null;
    URL.createObjectURL = function (obj) {
      var url = origCreateObjectURL(obj);
      if (obj instanceof Blob) {
        if (blobUrlMap.size >= 32) {
          var oldest = blobUrlMap.keys().next().value;
          if (oldest !== undefined) blobUrlMap.delete(oldest);
        }
        blobUrlMap.set(url, obj);
      }
      return url;
    };
    if (origRevokeObjectURL) {
      URL.revokeObjectURL = function (url) {
        setTimeout(function () { blobUrlMap.delete(url); }, 15000);
        return origRevokeObjectURL(url);
      };
    }
  }

  function toBase64(bytes) {
    var binary = '';
    var step = 32768;
    for (var i = 0; i < bytes.length; i += step) {
      binary += String.fromCharCode.apply(null, bytes.subarray(i, i + step));
    }
    return btoa(binary);
  }

  function writeChunks(sessionId, bytes) {
    for (var offset = 0; offset < bytes.length; offset += SAVE_CHUNK) {
      var part = bytes.subarray(offset, Math.min(offset + SAVE_CHUNK, bytes.length));
      if (!native.writeSaveChunk(token, sessionId, toBase64(part))) {
        throw new Error('Write chunk failed.');
      }
    }
  }

  async function saveUrl(href, name) {
    var sessionId = '';
    try {
      var trackedBlob = blobUrlMap.get(href);
      if (trackedBlob instanceof Blob) {
        var id = String(native.beginBlobDownload(token, name, trackedBlob.type || '') || '');
        if (!id) throw new Error('Start download failed.');
        sessionId = id;
        if (typeof trackedBlob.stream === 'function') {
          var reader = trackedBlob.stream().getReader();
          while (true) {
            var part = await reader.read();
            if (part.done) break;
            writeChunks(sessionId, part.value);
          }
        } else {
          writeChunks(sessionId, new Uint8Array(await trackedBlob.arrayBuffer()));
        }
      } else {
        var response = await fetch(href);
        if (!response.ok && response.status !== 0) throw new Error('Read failed.');
        var mime = response.headers.get('content-type') || '';
        var fetchId = String(native.beginBlobDownload(token, name, mime) || '');
        if (!fetchId) throw new Error('Start download failed.');
        sessionId = fetchId;
        if (response.body && typeof response.body.getReader === 'function') {
          var bodyReader = response.body.getReader();
          while (true) {
            var result = await bodyReader.read();
            if (result.done) break;
            writeChunks(sessionId, result.value);
          }
        } else {
          writeChunks(sessionId, new Uint8Array(await response.arrayBuffer()));
        }
      }
      var saved = String(native.finishSave(token, sessionId) || '');
      sessionId = '';
      if (!saved) throw new Error('Finish failed.');
    } catch (err) {
      if (sessionId) {
        try { native.abortSave(token, sessionId); } catch (_) {}
      }
      if (window.console) console.error('Download failed', err);
    }
  }

  function anchorFor(node) {
    while (node && node.nodeType === 1) {
      if (node.tagName && node.tagName.toLowerCase() === 'a' && node.hasAttribute('download')) {
        return node;
      }
      node = node.parentNode;
    }
    return null;
  }

  document.addEventListener('click', function (event) {
    var anchor = anchorFor(event.target);
    if (!anchor) return;
    var href = anchor.href || '';
    if (!/^(blob:|data:)/i.test(href)) return;
    event.preventDefault();
    if (event.stopImmediatePropagation) event.stopImmediatePropagation();
    else event.stopPropagation();
    var name = text(anchor.getAttribute('download') || 'download.bin', 200) || 'download.bin';
    saveUrl(href, name);
  }, true);

  var appApi = Object.freeze({
    isApp: true,
    platform: 'android',
    versionName: versionName,
    versionCode: versionCode,
    packageName: packageName,
    openSettings: function () {
      try { return native.openSettings(token) === true; } catch (_) { return false; }
    },
    checkUpdate: function () {
      try { return native.checkUpdate(token) === true; } catch (_) { return false; }
    },
    joinQQGroup: function (groupKey, groupNumber) {
      try {
        return native.joinQQGroup(token, text(groupKey, 128), text(groupNumber, 32)) === true;
      } catch (_) {
        return false;
      }
    },
    getAppInfo: function () {
      return {
        platform: 'android',
        versionName: versionName,
        versionCode: versionCode,
        packageName: packageName
      };
    },
    syncAppearance: function (themeMode, brandHex, language) {
      syncAppearanceValues(themeMode, brandHex, language);
    }
  });
  try {
    Object.defineProperty(window, 'XYKCBApp', {
      value: appApi,
      configurable: false,
      writable: false
    });
  } catch (_) {
    window.XYKCBApp = appApi;
  }

  window.__xykcbWeb = {
    saveUrl: saveUrl
  };

  window.addEventListener('pagehide', function () {
    try { native.abortAllSaves(token); } catch (_) {}
  });
})();
"""
    }
}
