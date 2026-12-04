package cn.pylin.xykcb

import android.Manifest
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.net.URLConnection

interface DownloadSink {
    fun write(base64: String)
    fun finish(): String
    fun abort()
}

object DownloadSinks {
    fun create(context: Context, rawName: String, preferredMime: String? = null): DownloadSink? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ModernDownloadSink.create(context, rawName, preferredMime)
        } else {
            LegacyDownloadSink.create(context, rawName, preferredMime)
        }
}

internal object DownloadNames {
    const val DIRECTORY = "XYKCB"
    private val ILLEGAL_CHARS = Regex("[\\\\/:*?\"<>|\\x00-\\x1F]")

    fun sanitize(raw: String): String {
        val cleaned = raw.replace(ILLEGAL_CHARS, "").trim().take(200)
        return cleaned.ifEmpty { "download.bin" }
    }

    fun unique(name: String, existing: Set<String>): String {
        if (name !in existing) return name
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        for (index in 1..999) {
            val candidate = "$stem ($index)$ext"
            if (candidate !in existing) return candidate
        }
        return name
    }

    private val VALID_MIME_RE = Regex("^[A-Za-z0-9.+-]+/[A-Za-z0-9.+-]+$")
    private val EXTENSION_MIME = mapOf(
        "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "png" to "image/png",
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "webp" to "image/webp",
        "svg" to "image/svg+xml",
        "ics" to "text/calendar",
        "json" to "application/json",
        "csv" to "text/csv",
        "txt" to "text/plain",
        "pdf" to "application/pdf",
    )

    fun mime(name: String, preferredMime: String? = null): String {
        val candidate = preferredMime?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        if (candidate.isNotEmpty() &&
            candidate != "application/octet-stream" &&
            VALID_MIME_RE.matches(candidate)
        ) {
            return candidate
        }
        val ext = name.substringAfterLast('.', "").trim().lowercase()
        EXTENSION_MIME[ext]?.let { return it }
        return URLConnection.guessContentTypeFromName(name) ?: "application/octet-stream"
    }

    fun canWritePublic(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) == PackageManager.PERMISSION_GRANTED

    @RequiresApi(Build.VERSION_CODES.Q)
    fun existingNames(resolver: ContentResolver, relativePath: String): Set<String> {
        val selection = "${MediaStore.Downloads.RELATIVE_PATH}=?"
        return try {
            resolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Downloads.DISPLAY_NAME),
                selection,
                arrayOf(relativePath),
                null,
            )?.use { cursor ->
                val index = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME)
                buildSet {
                    while (cursor.moveToNext()) {
                        val name = cursor.getString(index)
                        if (name != null) add(name)
                    }
                }
            } ?: emptySet()
        } catch (_: Exception) {
            emptySet()
        }
    }

    fun existingNames(directory: File): Set<String> =
        directory.list()?.toHashSet() ?: emptySet()
}

@RequiresApi(Build.VERSION_CODES.Q)
private class ModernDownloadSink private constructor(
    private val resolver: ContentResolver,
    private val uri: Uri,
    private val stream: OutputStream,
    private val displayName: String,
) : DownloadSink {

    override fun write(base64: String) {
        synchronized(this) {
            stream.write(Base64.decode(base64, Base64.DEFAULT))
        }
    }

    override fun finish(): String {
        synchronized(this) {
            stream.flush()
            stream.close()
            val values = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            if (resolver.update(uri, values, null, null) <= 0) {
                throw IllegalStateException("Failed to finalize saved file")
            }
        }
        return displayName
    }

    override fun abort() {
        synchronized(this) {
            runCatching { stream.close() }
            runCatching { resolver.delete(uri, null, null) }
        }
    }

    companion object {
        private val RELATIVE_PATH = "${Environment.DIRECTORY_DOWNLOADS}/${DownloadNames.DIRECTORY}/"

        fun create(context: Context, rawName: String, preferredMime: String? = null): DownloadSink? {
            val resolver = context.contentResolver
            val existing = DownloadNames.existingNames(resolver, RELATIVE_PATH)
            val name = DownloadNames.unique(DownloadNames.sanitize(rawName), existing)
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, DownloadNames.mime(name, preferredMime))
                put(MediaStore.Downloads.RELATIVE_PATH, RELATIVE_PATH)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = runCatching {
                resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            }.getOrNull() ?: return null
            val stream = runCatching {
                resolver.openOutputStream(uri, "w")
            }.getOrNull()
            if (stream == null) {
                runCatching { resolver.delete(uri, null, null) }
                return null
            }
            return ModernDownloadSink(resolver, uri, stream, name)
        }
    }
}

private class LegacyDownloadSink private constructor(
    private val context: Context,
    private val file: File,
    private val stream: OutputStream,
    private val displayName: String,
    private val mime: String,
) : DownloadSink {

    override fun write(base64: String) {
        synchronized(this) {
            stream.write(Base64.decode(base64, Base64.DEFAULT))
        }
    }

    override fun finish(): String {
        synchronized(this) {
            stream.flush()
            stream.close()
        }
        MediaScannerConnection.scanFile(
            context,
            arrayOf(file.absolutePath),
            arrayOf(mime),
            null,
        )
        return displayName
    }

    override fun abort() {
        synchronized(this) {
            runCatching { stream.close() }
            runCatching { file.delete() }
        }
    }

    companion object {
        fun create(context: Context, rawName: String, preferredMime: String? = null): DownloadSink? {
            if (Build.VERSION.SDK_INT > Build.VERSION_CODES.P) return null
            if (!DownloadNames.canWritePublic(context)) return null
            @Suppress("DEPRECATION")
            val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val directory = File(downloads, DownloadNames.DIRECTORY)
            if (!directory.exists() && !directory.mkdirs()) return null
            val existing = DownloadNames.existingNames(directory)
            val name = DownloadNames.unique(DownloadNames.sanitize(rawName), existing)
            val file = File(directory, name)
            val stream = try {
                FileOutputStream(file)
            } catch (_: Exception) {
                file.delete()
                return null
            }
            return LegacyDownloadSink(context, file, stream, name, DownloadNames.mime(name, preferredMime))
        }
    }
}
