package cn.pylin.xykcb

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.net.toUri
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

object ShellExecutors {
    val io: ExecutorService = Executors.newSingleThreadExecutor()
}

object ShellStatus {
    fun notificationsAllowed(context: Context): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        }
        return true
    }

    fun canInstallPackages(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        return runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)
    }

    fun currentVersionCode(context: Context): Long = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        PackageInfoCompat.getLongVersionCode(info)
    }.getOrDefault(BuildConfig.VERSION_CODE.toLong())

    fun currentVersionName(context: Context): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
            ?.takeIf { it.isNotBlank() }
    }.getOrNull() ?: BuildConfig.VERSION_NAME

    fun isNetworkAvailable(context: Context): Boolean = runCatching {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val network = manager.activeNetwork ?: return false
        val caps = manager.getNetworkCapabilities(network) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ||
                Build.VERSION.SDK_INT < Build.VERSION_CODES.P)
    }.getOrDefault(true)

    fun formatByteSize(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = bytes / 1024.0
        if (kb < 1.0) return "$bytes B"
        val mb = kb / 1024.0
        if (mb < 1.0) return String.format(Locale.US, "%.1f KB", kb)
        val gb = mb / 1024.0
        if (gb < 1.0) return String.format(Locale.US, "%.1f MB", mb)
        return String.format(Locale.US, "%.2f GB", gb)
    }

    fun formatSpeed(bytesPerSec: Long): String =
        "${formatByteSize(bytesPerSec.coerceAtLeast(0L))}/s"
}

internal object AppOrigin {
    private val appUri = BuildConfig.APP_URL.toUri()

    fun isSameOrigin(uri: Uri?): Boolean {
        if (uri == null) return false
        return uri.scheme.equals(appUri.scheme, ignoreCase = true) &&
            uri.host.equals(appUri.host, ignoreCase = true) &&
            portOf(uri) == portOf(appUri)
    }

    fun originString(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val uri = runCatching { raw.toUri() }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.lowercase() ?: return null
        val port = uri.port
        val default = (scheme == "https" && port == 443) || (scheme == "http" && port == 80)
        return if (port > 0 && !default) "$scheme://$host:$port" else "$scheme://$host"
    }

    private fun portOf(uri: Uri): Int = when {
        uri.port != -1 -> uri.port
        uri.scheme.equals("https", ignoreCase = true) -> 443
        else -> 80
    }
}
