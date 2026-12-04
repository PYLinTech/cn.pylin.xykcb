package cn.pylin.xykcb

import android.app.DownloadManager
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.URLUtil
import androidx.core.net.toUri
import java.io.File

object WebDownloads {

    private const val RELATIVE_DIR = DownloadNames.DIRECTORY
    private val mainHandler = Handler(Looper.getMainLooper())

    fun enqueue(
        context: Context,
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
        onFailure: () -> Unit,
    ) {
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) {
            onFailure()
            return
        }
        val appContext = context.applicationContext
        val cookie = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
        ShellExecutors.io.execute {
            val success = runCatching {
                enqueueBlocking(appContext, url, userAgent, cookie, contentDisposition, mimeType)
            }.getOrDefault(false)
            if (!success) mainHandler.post(onFailure)
        }
    }

    private fun enqueueBlocking(
        context: Context,
        url: String,
        userAgent: String?,
        cookie: String?,
        contentDisposition: String?,
        mimeType: String?,
    ): Boolean {
        val manager = context.getSystemService(DownloadManager::class.java) ?: return false
        val guessed = URLUtil.guessFileName(url, contentDisposition, mimeType)
        val existing = existingNames(context)
        val name = DownloadNames.unique(DownloadNames.sanitize(guessed), existing)
        val type = mimeType.orEmpty().substringBefore(';').trim()
            .ifBlank { DownloadNames.mime(name) }
        return try {
            val request = DownloadManager.Request(url.toUri()).apply {
                setTitle(name)
                setMimeType(type)
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setAllowedOverMetered(true)
                setAllowedOverRoaming(true)
                userAgent?.takeIf { it.isNotBlank() }?.let { addRequestHeader("User-Agent", it) }
                cookie?.takeIf { it.isNotBlank() }?.let { addRequestHeader("Cookie", it) }
                if (DownloadNames.canWritePublic(context)) {
                    setDestinationInExternalPublicDir(
                        Environment.DIRECTORY_DOWNLOADS,
                        "$RELATIVE_DIR/$name",
                    )
                } else {
                    setDestinationInExternalFilesDir(
                        context,
                        Environment.DIRECTORY_DOWNLOADS,
                        "$RELATIVE_DIR/$name",
                    )
                }
            }
            manager.enqueue(request)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun existingNames(context: Context): Set<String> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relative = "${Environment.DIRECTORY_DOWNLOADS}/$RELATIVE_DIR/"
            return DownloadNames.existingNames(context.contentResolver, relative)
        }
        @Suppress("DEPRECATION")
        val base = if (DownloadNames.canWritePublic(context)) {
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        } else {
            context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
        } ?: return emptySet()
        return DownloadNames.existingNames(File(base, RELATIVE_DIR))
    }
}
