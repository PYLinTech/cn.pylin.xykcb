package cn.pylin.xykcb

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

data class AppearanceState(
    val themeMode: String = ShellPrefs.THEME_SYSTEM,
    val brandColorHex: String = ShellPrefs.DEFAULT_BRAND_HEX,
    val language: String = ShellPrefs.LANG_ZH_CN,
)

object ShellPrefs {
    private const val PREFS_NAME = "xykcb_shell_prefs"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_BRAND_HEX = "brand_hex"
    private const val KEY_LANGUAGE = "language"
    private const val KEY_IGNORED_VERSION = "ignored_version_code"
    private const val KEY_NOTIFICATION_ASKED = "notification_asked"

    const val THEME_SYSTEM = "system"
    const val THEME_LIGHT = "light"
    const val THEME_DARK = "dark"
    const val LANG_ZH_CN = "zh-cn"
    const val LANG_EN = "en"
    const val LANG_FR = "fr"
    const val LANG_RU = "ru"
    const val LANG_ES = "es"
    const val LANG_AR = "ar"
    const val DEFAULT_BRAND_HEX = "#34C759"

    private val BRAND_HEX_RE = Regex("^#[0-9a-fA-F]{6}$")

    @Volatile
    private var initialized = false

    private val _appearance = MutableStateFlow(AppearanceState())
    val appearance: StateFlow<AppearanceState> = _appearance.asStateFlow()

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun ensureInitialized(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val p = prefs(context)
            _appearance.value = AppearanceState(
                themeMode = normalizeTheme(p.getString(KEY_THEME_MODE, THEME_SYSTEM)),
                brandColorHex = normalizeBrandHex(p.getString(KEY_BRAND_HEX, DEFAULT_BRAND_HEX)),
                language = normalizeLanguage(p.getString(KEY_LANGUAGE, LANG_ZH_CN)),
            )
            initialized = true
        }
    }

    fun updateAppearance(
        context: Context,
        themeMode: String?,
        brandColorHex: String?,
        language: String?,
    ) {
        ensureInitialized(context)
        val current = _appearance.value
        val next = AppearanceState(
            themeMode = normalizeTheme(themeMode ?: current.themeMode),
            brandColorHex = brandColorHex?.trim()?.takeIf { it.isNotEmpty() }?.let(::normalizeBrandHex)
                ?: current.brandColorHex,
            language = normalizeLanguage(language ?: current.language),
        )
        if (next == current) return
        _appearance.value = next
        prefs(context).edit {
            putString(KEY_THEME_MODE, next.themeMode)
            putString(KEY_BRAND_HEX, next.brandColorHex)
            putString(KEY_LANGUAGE, next.language)
        }
    }

    fun ignoredVersionCode(context: Context): Long {
        ensureInitialized(context)
        return prefs(context).getLong(KEY_IGNORED_VERSION, -1L)
    }

    fun setIgnoredVersionCode(context: Context, versionCode: Long) {
        ensureInitialized(context)
        prefs(context).edit { putLong(KEY_IGNORED_VERSION, versionCode) }
    }

    fun clearIgnoredVersionCode(context: Context) {
        ensureInitialized(context)
        prefs(context).edit { remove(KEY_IGNORED_VERSION) }
    }

    fun notificationAsked(context: Context): Boolean =
        prefs(context).getBoolean(KEY_NOTIFICATION_ASKED, false)

    fun markNotificationAsked(context: Context) {
        prefs(context).edit { putBoolean(KEY_NOTIFICATION_ASKED, true) }
    }

    fun currentLanguage(context: Context): String {
        ensureInitialized(context)
        return _appearance.value.language
    }

    fun isRtl(language: String): Boolean = language == LANG_AR

    fun localizedContext(context: Context): Context {
        ensureInitialized(context)
        val lang = _appearance.value.language
        val locale = when (lang) {
            LANG_EN -> Locale.ENGLISH
            LANG_FR -> Locale.FRENCH
            LANG_RU -> Locale.forLanguageTag("ru")
            LANG_ES -> Locale.forLanguageTag("es")
            LANG_AR -> Locale.forLanguageTag("ar")
            else -> Locale.SIMPLIFIED_CHINESE
        }
        val config = Configuration(context.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return context.createConfigurationContext(config)
    }

    private fun normalizeTheme(raw: String?): String = when (raw?.trim()?.lowercase()) {
        THEME_DARK -> THEME_DARK
        THEME_LIGHT -> THEME_LIGHT
        else -> THEME_SYSTEM
    }

    private fun normalizeBrandHex(raw: String?): String {
        val candidate = raw?.trim().orEmpty()
        return if (BRAND_HEX_RE.matches(candidate)) candidate.uppercase() else DEFAULT_BRAND_HEX
    }

    internal fun normalizeLanguage(raw: String?): String {
        val lower = raw?.trim()?.replace('_', '-')?.lowercase().orEmpty()
        return when {
            lower == LANG_EN || lower.startsWith("en-") -> LANG_EN
            lower == LANG_FR || lower.startsWith("fr-") -> LANG_FR
            lower == LANG_RU || lower.startsWith("ru-") -> LANG_RU
            lower == LANG_ES || lower.startsWith("es-") -> LANG_ES
            lower == LANG_AR || lower.startsWith("ar-") -> LANG_AR
            else -> LANG_ZH_CN
        }
    }
}
