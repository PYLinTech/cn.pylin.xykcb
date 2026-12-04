package cn.pylin.xykcb

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.StringRes
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import cn.pylin.xykcb.ui.components.AppToastTone
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data class Available(
        val config: UpdateConfig,
        val hasPartial: Boolean,
    ) : UpdateUiState

    data class Downloading(
        val config: UpdateConfig,
        val progress: Int,
        val indeterminate: Boolean,
    ) : UpdateUiState

    data class Paused(
        val config: UpdateConfig,
        val progress: Int,
    ) : UpdateUiState

    data class Verifying(val config: UpdateConfig) : UpdateUiState

    data class ReadyToInstall(
        val config: UpdateConfig,
        val apkPath: String,
    ) : UpdateUiState

    data class Error(
        val config: UpdateConfig,
        @param:StringRes val messageRes: Int,
        val canResume: Boolean,
    ) : UpdateUiState
}

class UpdateManager(
    private val activity: Activity,
    private val onMessage: (String, AppToastTone) -> Unit = { _, _ -> },
) {

    private class PauseDownload : IOException()
    private class ChecksumMismatch : IOException()
    private class InvalidPackage : IOException()

    private val handler = Handler(Looper.getMainLooper())
    private val _uiState = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val uiState: StateFlow<UpdateUiState> = _uiState.asStateFlow()

    private var checking = false
    private var downloading = false
    private var downloadThread: Thread? = null

    @Volatile private var pauseRequested = false
    @Volatile private var dismissedByUser = false
    @Volatile private var released = false
    @Volatile private var activeConnection: HttpURLConnection? = null

    fun checkForUpdates(manual: Boolean) {
        if (!canUseUi()) return
        if (checking || downloading) {
            if (manual) emitMessage(R.string.update_checking, AppToastTone.INFO)
            return
        }
        val currentState = _uiState.value
        if (currentState !is UpdateUiState.Idle && currentState !is UpdateUiState.Checking) {
            return
        }
        if (ACTIVE_DOWNLOAD.get()) {
            if (manual) emitMessage(R.string.update_downloading, AppToastTone.INFO)
            return
        }
        if (manual) {
            ShellPrefs.clearIgnoredVersionCode(activity)
            _uiState.value = UpdateUiState.Checking
        }
        checking = true
        Thread {
            val language = ShellPrefs.currentLanguage(activity)
            val result = runCatching {
                val config = fetchConfig(language)
                val currentCode = ShellStatus.currentVersionCode(activity)
                var hasPartial = false
                if (config.versionCode > currentCode) {
                    cleanupStaleVersionFiles(config.versionCode)
                    hasPartial = partFile(config).length() > 0L
                }
                Pair(config, hasPartial)
            }
            handler.post {
                checking = false
                if (!canUseUi()) return@post
                result.onSuccess { (config, hasPartial) ->
                    handleConfig(config, manual, hasPartial)
                }.onFailure {
                    if (_uiState.value is UpdateUiState.Checking) {
                        _uiState.value = UpdateUiState.Idle
                    }
                    if (manual) emitMessage(R.string.update_check_failed, AppToastTone.ERROR)
                }
            }
        }.start()
    }

    fun startOrResumeDownload(config: UpdateConfig) {
        if (downloading || !canUseUi()) return
        if (!ACTIVE_DOWNLOAD.compareAndSet(false, true)) {
            emitMessage(R.string.update_downloading, AppToastTone.INFO)
            return
        }
        downloading = true
        pauseRequested = false
        dismissedByUser = false
        _uiState.value = UpdateUiState.Downloading(
            config = config,
            progress = 0,
            indeterminate = true,
        )
        downloadThread = Thread { downloadApk(config) }.also { it.start() }
    }

    fun pauseDownload() {
        pauseRequested = true
        disconnectActiveConnection()
    }

    fun dismissDialog() {
        val state = _uiState.value
        val force = when (state) {
            is UpdateUiState.Available -> state.config.force
            is UpdateUiState.Downloading -> state.config.force
            is UpdateUiState.Paused -> state.config.force
            is UpdateUiState.Verifying -> state.config.force
            is UpdateUiState.ReadyToInstall -> state.config.force
            is UpdateUiState.Error -> state.config.force
            UpdateUiState.Idle, UpdateUiState.Checking -> false
        }
        if (force) return
        dismissedByUser = true
        if (downloading) {
            pauseRequested = true
            disconnectActiveConnection()
        }
        _uiState.value = UpdateUiState.Idle
    }

    fun ignoreVersion(config: UpdateConfig) {
        if (config.force) return
        ShellPrefs.setIgnoredVersionCode(activity, config.versionCode)
        _uiState.value = UpdateUiState.Idle
    }

    fun installVerifiedApk(config: UpdateConfig, apkPath: String) {
        if (!canUseUi()) return
        val file = File(apkPath)
        if (!file.isFile) {
            _uiState.value = UpdateUiState.Error(config, R.string.update_invalid_apk, canResume = false)
            return
        }
        try {
            val uri = FileProvider.getUriForFile(
                activity,
                "${activity.packageName}.fileprovider",
                file,
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(intent)
            if (!config.force) {
                _uiState.value = UpdateUiState.Idle
            }
        } catch (_: Exception) {
            _uiState.value = UpdateUiState.Error(config, R.string.update_install_failed, canResume = false)
        }
    }

    fun release() {
        released = true
        pauseRequested = true
        handler.removeCallbacksAndMessages(null)
        disconnectActiveConnection()
        downloadThread?.interrupt()
        downloadThread = null
    }

    private fun disconnectActiveConnection() {
        val conn = activeConnection ?: return
        activeConnection = null
        ShellExecutors.io.execute { runCatching { conn.disconnect() } }
    }

    private fun fetchConfig(language: String): UpdateConfig {
        val connection = openUrl(BuildConfig.UPDATE_API_URL, 0L)
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("HTTP ${connection.responseCode}")
            }
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            return UpdateConfigParser.parse(body, language)
                ?: throw IOException("Invalid update config")
        } finally {
            if (activeConnection === connection) activeConnection = null
            connection.disconnect()
        }
    }

    private fun handleConfig(
        config: UpdateConfig,
        manual: Boolean,
        hasPartial: Boolean,
    ) {
        if (!canUseUi()) return
        val currentCode = ShellStatus.currentVersionCode(activity)
        if (config.versionCode <= currentCode) {
            _uiState.value = UpdateUiState.Idle
            cleanupOldFiles()
            if (manual) emitMessage(R.string.update_up_to_date, AppToastTone.SUCCESS)
            return
        }
        if (!config.force && !manual && ShellPrefs.ignoredVersionCode(activity) == config.versionCode) {
            _uiState.value = UpdateUiState.Idle
            return
        }
        _uiState.value = UpdateUiState.Available(
            config = config,
            hasPartial = hasPartial,
        )
    }

    private fun downloadApk(config: UpdateConfig) {
        var lastPercent = 0
        var lastWritten = 0L
        var lastTotal = -1L
        try {
            updatesDir().mkdirs()
            cleanupStaleVersionFiles(config.versionCode)
            val finalFile = finalApkFile(config)
            val part = partFile(config)

            if (finalFile.isFile) {
                handler.post {
                    if (!released && downloading) {
                        _uiState.value = UpdateUiState.Verifying(config)
                    }
                }
                if (isPackageValid(config, finalFile)) {
                    finishVerifiedDownload(config, finalFile)
                    return
                }
                finalFile.delete()
            }

            var startAt = if (part.isFile) part.length() else 0L
            lastWritten = startAt
            var retriedRangeReset = false
            while (true) {
                if (released || pauseRequested || activity.isFinishing) throw PauseDownload()
                val connection = openUrl(config.downloadUrl, startAt)
                try {
                    val code = connection.responseCode
                    val contentRange = connection.getHeaderField("Content-Range")
                    if (code == 416 && startAt > 0L && !retriedRangeReset) {
                        part.delete()
                        startAt = 0L
                        lastWritten = 0L
                        retriedRangeReset = true
                        continue
                    }
                    if (!UpdateDownloadMath.isValidResumeResponse(code, startAt, contentRange)) {
                        if (startAt > 0L && !retriedRangeReset) {
                            part.delete()
                            startAt = 0L
                            lastWritten = 0L
                            retriedRangeReset = true
                            continue
                        }
                        throw IOException("HTTP $code")
                    }
                    if (code == HttpURLConnection.HTTP_OK) {
                        startAt = 0L
                        lastWritten = 0L
                    }

                    val length = connection.contentLengthLong
                    val total = UpdateDownloadMath.resolveTotalBytes(
                        statusCode = code,
                        startAt = startAt,
                        contentLength = length,
                        contentRangeHeader = contentRange,
                    )
                    lastTotal = total
                    val initialPercent = if (total > 0L) {
                        ((startAt * 100L) / total).toInt().coerceIn(0, 100)
                    } else {
                        0
                    }
                    lastPercent = initialPercent
                    handler.post {
                        if (!released && downloading) {
                            _uiState.value = UpdateUiState.Downloading(
                                config = config,
                                progress = initialPercent,
                                indeterminate = total <= 0L,
                            )
                        }
                    }

                    RandomAccessFile(part, "rw").use { file ->
                        if (startAt == 0L) file.setLength(0L)
                        file.seek(startAt)
                        var written = startAt
                        connection.inputStream.use { input ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                if (released || pauseRequested || activity.isFinishing) throw PauseDownload()
                                val read = input.read(buffer)
                                if (read < 0) break
                                file.write(buffer, 0, read)
                                written += read
                                lastWritten = written
                                if (total > 0L) {
                                    val percent = ((written * 100L) / total).toInt().coerceIn(0, 100)
                                    if (percent != lastPercent) {
                                        lastPercent = percent
                                        handler.post {
                                            if (!released && downloading) {
                                                _uiState.value = UpdateUiState.Downloading(
                                                    config = config,
                                                    progress = percent,
                                                    indeterminate = false,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                } finally {
                    if (activeConnection === connection) activeConnection = null
                    connection.disconnect()
                }
                break
            }

            if (lastTotal > 0L && lastWritten < lastTotal) {
                throw IOException("Truncated download")
            }

            handler.post {
                if (!released && downloading) {
                    _uiState.value = UpdateUiState.Verifying(config)
                }
            }

            if (config.checksum != null && sha256(part) != config.checksum) {
                part.delete()
                throw ChecksumMismatch()
            }
            runCatching { verifyPackage(part, config.versionCode) }.getOrElse {
                part.delete()
                throw InvalidPackage()
            }

            if (finalFile.exists()) finalFile.delete()
            if (!part.renameTo(finalFile)) {
                part.copyTo(finalFile, overwrite = true)
                part.delete()
            }
            finishVerifiedDownload(config, finalFile)
        } catch (_: PauseDownload) {
            postPausedState(config, lastPercent)
        } catch (_: ChecksumMismatch) {
            handler.post {
                downloading = false
                if (canUseUi()) {
                    _uiState.value = UpdateUiState.Error(config, R.string.update_checksum_failed, canResume = false)
                }
            }
        } catch (_: InvalidPackage) {
            handler.post {
                downloading = false
                if (canUseUi()) {
                    _uiState.value = UpdateUiState.Error(config, R.string.update_invalid_apk, canResume = false)
                }
            }
        } catch (_: Exception) {
            if (released || pauseRequested || activity.isFinishing) {
                postPausedState(config, lastPercent)
            } else {
                handler.post {
                    downloading = false
                    if (canUseUi()) {
                        val canResume = partFile(config).length() > 0L
                        _uiState.value = UpdateUiState.Error(config, R.string.update_download_failed, canResume)
                    }
                }
            }
        } finally {
            activeConnection = null
            ACTIVE_DOWNLOAD.set(false)
        }
    }

    private fun postPausedState(
        config: UpdateConfig,
        lastPercent: Int,
    ) {
        handler.post {
            downloading = false
            if (!released) {
                _uiState.value = if (dismissedByUser) {
                    UpdateUiState.Idle
                } else {
                    UpdateUiState.Paused(
                        config = config,
                        progress = lastPercent,
                    )
                }
            }
        }
    }

    private fun finishVerifiedDownload(config: UpdateConfig, apkFile: File) {
        handler.post {
            downloading = false
            if (!canUseUi()) return@post
            _uiState.value = UpdateUiState.ReadyToInstall(
                config = config,
                apkPath = apkFile.absolutePath,
            )
            installVerifiedApk(config, apkFile.absolutePath)
        }
    }

    private fun isPackageValid(config: UpdateConfig, file: File): Boolean {
        val checksumOk = config.checksum == null || runCatching {
            sha256(file) == config.checksum
        }.getOrDefault(false)
        if (!checksumOk) return false
        return runCatching { verifyPackage(file, config.versionCode) }.isSuccess
    }

    private fun verifyPackage(file: File, minVersionCode: Long) {
        val info = getArchivePackageInfo(file) ?: throw InvalidPackage()
        if (info.packageName != activity.packageName) throw InvalidPackage()
        val versionCode = PackageInfoCompat.getLongVersionCode(info)
        if (versionCode <= ShellStatus.currentVersionCode(activity) || versionCode < minVersionCode) {
            throw InvalidPackage()
        }
        val installedInfo = getInstalledPackageInfo() ?: throw InvalidPackage()
        val expectedDigests = extractSigningDigests(installedInfo)
        val archiveDigests = extractSigningDigests(info)
        if (expectedDigests.isEmpty() || expectedDigests != archiveDigests) {
            throw InvalidPackage()
        }
    }

    private fun getArchivePackageInfo(file: File): PackageInfo? {
        val flagBits = signingPackageFlag()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            activity.packageManager.getPackageArchiveInfo(
                file.absolutePath,
                PackageManager.PackageInfoFlags.of(flagBits.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            activity.packageManager.getPackageArchiveInfo(file.absolutePath, flagBits)
        }
    }

    private fun getInstalledPackageInfo(): PackageInfo? {
        val flagBits = signingPackageFlag()
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                activity.packageManager.getPackageInfo(
                    activity.packageName,
                    PackageManager.PackageInfoFlags.of(flagBits.toLong()),
                )
            } else {
                @Suppress("DEPRECATION")
                activity.packageManager.getPackageInfo(activity.packageName, flagBits)
            }
        }.getOrNull()
    }

    private fun signingPackageFlag(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }

    private fun extractSigningDigests(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return emptySet()
            if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo.signingCertificateHistory
            }
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        } ?: return emptySet()
        val digest = MessageDigest.getInstance("SHA-256")
        return signatures.mapTo(HashSet()) { sig ->
            digest.reset()
            bytesToHex(digest.digest(sig.toByteArray()))
        }
    }

    private fun updatesDir(): File = File(activity.filesDir, UPDATES_DIR)

    private fun finalApkFile(config: UpdateConfig): File =
        File(updatesDir(), "xykcb-${config.versionCode}.apk")

    private fun partFile(config: UpdateConfig): File {
        val checksumPrefix = config.checksum?.take(12) ?: "nochecksum"
        return File(
            updatesDir(),
            "xykcb-${config.versionCode}-$checksumPrefix.part",
        )
    }

    private fun cleanupStaleVersionFiles(keepVersionCode: Long) {
        val dir = updatesDir()
        val keepPrefix = "xykcb-$keepVersionCode"
        dir.listFiles()?.forEach { file ->
            val name = file.name
            if (!name.startsWith("$keepPrefix.") && !name.startsWith("$keepPrefix-")) {
                file.deleteRecursively()
            }
        }
    }

    private fun cleanupOldFiles() {
        if (cleanedOldFiles || ACTIVE_DOWNLOAD.get()) return
        cleanedOldFiles = true
        val dir = updatesDir()
        ShellExecutors.io.execute {
            if (ACTIVE_DOWNLOAD.get()) {
                cleanedOldFiles = false
                return@execute
            }
            dir.listFiles()?.forEach { file -> file.deleteRecursively() }
        }
    }

    private fun openUrl(urlText: String, startAt: Long): HttpURLConnection {
        var currentUrl = URL(urlText)
        var redirects = 0
        while (true) {
            if (!currentUrl.protocol.equals("https", ignoreCase = true)) {
                throw IOException("Insecure URL protocol")
            }
            val connection = currentUrl.openConnection() as HttpURLConnection
            activeConnection = connection
            try {
                connection.connectTimeout = 15_000
                connection.readTimeout = 30_000
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.setRequestProperty(
                    "User-Agent",
                    "XYKCB/${ShellStatus.currentVersionName(activity)}",
                )
                if (startAt > 0L) connection.setRequestProperty("Range", "bytes=$startAt-")
                connection.connect()
                val code = connection.responseCode
                val location = connection.getHeaderField("Location")
                if (code in REDIRECT_CODES && !location.isNullOrBlank()) {
                    activeConnection = null
                    connection.disconnect()
                    if (++redirects > 5) throw IOException("Too many redirects")
                    currentUrl = URL(currentUrl, location)
                    if (!currentUrl.protocol.equals("https", ignoreCase = true)) {
                        throw IOException("Insecure redirect")
                    }
                    continue
                }
                return connection
            } catch (error: Exception) {
                activeConnection = null
                connection.disconnect()
                throw error
            }
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return bytesToHex(digest.digest())
    }

    private fun bytesToHex(bytes: ByteArray): String {
        val hex = CharArray(bytes.size * 2)
        bytes.forEachIndexed { index, byte ->
            val value = byte.toInt() and 0xFF
            hex[index * 2] = HEX_DIGITS[value ushr 4]
            hex[index * 2 + 1] = HEX_DIGITS[value and 0x0F]
        }
        return String(hex)
    }

    private fun canUseUi(): Boolean =
        !released && !activity.isFinishing && !activity.isDestroyed

    private fun emitMessage(@StringRes resId: Int, tone: AppToastTone) {
        if (!canUseUi()) return
        val text = ShellPrefs.localizedContext(activity).getString(resId)
        onMessage(text, tone)
    }

    private companion object {
        const val UPDATES_DIR = "updates"
        val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        val HEX_DIGITS = "0123456789abcdef".toCharArray()
        val ACTIVE_DOWNLOAD = AtomicBoolean(false)
        @Volatile
        var cleanedOldFiles = false
    }
}
