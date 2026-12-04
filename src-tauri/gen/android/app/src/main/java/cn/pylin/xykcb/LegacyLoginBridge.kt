package cn.pylin.xykcb

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal object LegacyLoginParser {
    fun mapV3School(schoolCode: String?): String = when (schoolCode?.trim()?.uppercase()) {
        "HNIT-B" -> "hnit_b"
        "HYNU" -> "hynu"
        "USC" -> "usc"
        else -> "hnit_a"
    }

    fun extractV4LoginUser(mirrorSnapshotJson: String?): String? {
        val loginObj = parseV4LoginObject(mirrorSnapshotJson) ?: return null
        if (loginObj.optBoolean("isLoggedIn", true) == false) return null
        val school = loginObj.optString("school", "").trim()
        val account = loginObj.optString("account", "").trim()
        val password = loginObj.optString("password", "")
        if (school.isEmpty() || account.isEmpty() || password.isEmpty()) return null
        return encodeLoginUser(school, account, password)
    }

    fun isV4ExplicitlyLoggedOut(mirrorSnapshotJson: String?): Boolean {
        val loginObj = parseV4LoginObject(mirrorSnapshotJson) ?: return false
        return !loginObj.optBoolean("isLoggedIn", true)
    }

    fun buildV3LoginUser(account: String?, password: String?, schoolCode: String?): String? {
        val trimmedAccount = account?.trim().orEmpty()
        val rawPassword = password.orEmpty()
        if (trimmedAccount.isEmpty() || rawPassword.isEmpty()) return null
        return encodeLoginUser(mapV3School(schoolCode), trimmedAccount, rawPassword)
    }

    fun extractV3MultiAccountFallback(accountListJson: String?): String? {
        val trimmed = accountListJson?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val array = runCatching { JSONArray(trimmed) }.getOrNull() ?: return null
        var bestAccount = ""
        var bestPassword = ""
        var bestSchool: String? = null
        var bestTimestamp = Long.MIN_VALUE

        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val username = item.optString("username", "").trim()
            val password = item.optString("password", "")
            if (username.isEmpty() || password.isEmpty()) continue
            val ts = item.optLong("timestamp", 0L)
            if (ts >= bestTimestamp) {
                bestTimestamp = ts
                bestAccount = username
                bestPassword = password
                bestSchool = item.optString("schoolCode", "")
            }
        }
        return if (bestAccount.isNotEmpty()) {
            buildV3LoginUser(bestAccount, bestPassword, bestSchool)
        } else {
            null
        }
    }

    fun resolvePrimaryLegacyLogin(
        v4SnapshotJson: String?,
        v3Account: String?,
        v3Password: String?,
        v3SchoolCode: String?,
        v3MultiAccountJson: String?,
    ): String? {
        extractV4LoginUser(v4SnapshotJson)?.let { return it }
        if (isV4ExplicitlyLoggedOut(v4SnapshotJson)) return null
        buildV3LoginUser(v3Account, v3Password, v3SchoolCode)?.let { return it }
        return extractV3MultiAccountFallback(v3MultiAccountJson)
    }

    private fun parseV4LoginObject(mirrorSnapshotJson: String?): JSONObject? {
        val rawSnapshot = mirrorSnapshotJson?.trim().orEmpty()
        if (rawSnapshot.isEmpty()) return null
        val snapshot = runCatching { JSONObject(rawSnapshot) }.getOrNull() ?: return null
        val rawLoginUser = snapshot.opt("login_user") ?: return null
        return when (rawLoginUser) {
            is JSONObject -> rawLoginUser
            is String -> rawLoginUser.trim()
                .takeIf { it.isNotEmpty() }
                ?.let { runCatching { JSONObject(it) }.getOrNull() }
            else -> null
        }
    }

    private fun encodeLoginUser(school: String, account: String, password: String): String =
        JSONObject()
            .put("school", school)
            .put("account", account)
            .put("password", password)
            .put("isLoggedIn", true)
            .toString()
}

internal object LegacyLoginBridge {
    private const val PREFS_V4_MIRROR = "WebStorageMirror"
    private const val KEY_V4_SNAPSHOT = "snapshot"

    private const val PREFS_V3_LOGIN = "LoginInfo"
    private const val KEY_V3_ACCOUNT = "username"
    private const val KEY_V3_PASSWORD = "password"
    private const val KEY_V3_SCHOOL = "schoolCode"

    private const val PREFS_V3_MULTI = "MultiAccountInfo"
    private const val KEY_V3_ACCOUNT_LIST = "account_list"

    private fun prefsExists(appContext: Context, name: String): Boolean {
        val dataDir = appContext.applicationInfo?.dataDir ?: return false
        return File(File(dataDir, "shared_prefs"), "$name.xml").isFile
    }

    fun readLegacyLoginUserJson(context: Context): String? {
        val appContext = context.applicationContext
        val hasV4Mirror = prefsExists(appContext, PREFS_V4_MIRROR)
        val hasV3Login = prefsExists(appContext, PREFS_V3_LOGIN)
        val hasV3Multi = prefsExists(appContext, PREFS_V3_MULTI)
        if (!hasV4Mirror && !hasV3Login && !hasV3Multi) return null

        val v4Snapshot = if (hasV4Mirror) {
            appContext.getSharedPreferences(PREFS_V4_MIRROR, Context.MODE_PRIVATE)
                .getString(KEY_V4_SNAPSHOT, null)
        } else {
            null
        }

        var v3Account: String? = null
        var v3Password: String? = null
        var v3SchoolCode: String? = null
        if (hasV3Login) {
            val loginPrefs = appContext.getSharedPreferences(PREFS_V3_LOGIN, Context.MODE_PRIVATE)
            v3Account = loginPrefs.getString(KEY_V3_ACCOUNT, null)
            v3Password = loginPrefs.getString(KEY_V3_PASSWORD, null)
            v3SchoolCode = loginPrefs.getString(KEY_V3_SCHOOL, null)
        }

        val v3MultiAccountJson = if (hasV3Multi) {
            appContext.getSharedPreferences(PREFS_V3_MULTI, Context.MODE_PRIVATE)
                .getString(KEY_V3_ACCOUNT_LIST, null)
        } else {
            null
        }

        val resolved = LegacyLoginParser.resolvePrimaryLegacyLogin(
            v4SnapshotJson = v4Snapshot,
            v3Account = v3Account,
            v3Password = v3Password,
            v3SchoolCode = v3SchoolCode,
            v3MultiAccountJson = v3MultiAccountJson,
        )
        if (resolved == null) {
            clearLegacyCredentials(appContext)
        }
        return resolved
    }

    fun clearLegacyCredentials(context: Context) {
        val appContext = context.applicationContext
        for (name in arrayOf(PREFS_V4_MIRROR, PREFS_V3_LOGIN, PREFS_V3_MULTI)) {
            if (prefsExists(appContext, name)) {
                runCatching { appContext.deleteSharedPreferences(name) }
            }
        }
    }
}
