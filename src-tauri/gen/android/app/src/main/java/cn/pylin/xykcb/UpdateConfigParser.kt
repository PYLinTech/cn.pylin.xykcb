package cn.pylin.xykcb

import org.json.JSONObject
import java.net.URI

data class UpdateConfig(
    val versionCode: Long,
    val versionName: String,
    val notes: String,
    val downloadUrl: String,
    val checksum: String?,
    val force: Boolean,
)

object UpdateConfigParser {
    private val CHECKSUM_RE = Regex("^[0-9a-f]{64}$")

    fun parse(rawJson: String, language: String): UpdateConfig? {
        val json = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val versionCode = when {
            json.has("latestVersionCode") -> json.optLong("latestVersionCode", -1L)
            json.has("versionCode") -> json.optLong("versionCode", -1L)
            else -> -1L
        }
        if (versionCode <= 0L) return null

        val downloadUrl = firstNonBlank(
            json.optString("directlink", ""),
            json.optString("downloadUrl", ""),
        )
        if (!isValidHttpsUrl(downloadUrl)) return null

        val versionName = firstNonBlank(
            json.optString("latestVersionName", ""),
            json.optString("versionName", ""),
        )

        val notes = resolveLocalizedNotes(json, language)

        val rawChecksum = firstNonBlank(
            json.optString("checksum", ""),
            json.optString("sha256", ""),
        ).lowercase()
        val checksum = if (rawChecksum.isNotEmpty()) {
            if (!CHECKSUM_RE.matches(rawChecksum)) return null
            rawChecksum
        } else {
            null
        }

        val force = json.optBoolean("force", false)
        return UpdateConfig(
            versionCode = versionCode,
            versionName = versionName,
            notes = notes,
            downloadUrl = downloadUrl,
            checksum = checksum,
            force = force,
        )
    }

    private fun resolveLocalizedNotes(json: JSONObject, rawLanguage: String): String {
        val normalized = ShellPrefs.normalizeLanguage(rawLanguage)
        if (normalized == ShellPrefs.LANG_ZH_CN) {
            return firstNonBlank(
                json.optString("updateDescriptionZhCn", ""),
                json.optString("updateDescriptionZh", ""),
                json.optString("notesZh", ""),
                optNestedLocaleString(json, ShellPrefs.LANG_ZH_CN),
                optNestedLocaleString(json, "zh"),
                json.optString("updateDescription", ""),
                json.optString("notes", ""),
            )
        }

        val tag = normalized
        val titleCase = tag.replaceFirstChar { it.uppercaseChar() }
        val upper = tag.uppercase()
        val candidates = ArrayList<String>(12)
        candidates.add(json.optString("updateDescription$titleCase", ""))
        candidates.add(json.optString("updateDescription$upper", ""))
        candidates.add(json.optString("updateDescription_$tag", ""))
        candidates.add(json.optString("notes$titleCase", ""))
        candidates.add(json.optString("notes_$tag", ""))
        candidates.add(optNestedLocaleString(json, tag))
        if (normalized != ShellPrefs.LANG_EN) {
            candidates.add(json.optString("updateDescriptionEn", ""))
            candidates.add(json.optString("updateDescriptionEN", ""))
            candidates.add(json.optString("notesEn", ""))
            candidates.add(optNestedLocaleString(json, ShellPrefs.LANG_EN))
        }
        candidates.add(json.optString("updateDescription", ""))
        candidates.add(json.optString("notes", ""))
        return firstNonBlank(*candidates.toTypedArray())
    }

    private fun optNestedLocaleString(json: JSONObject, localeKey: String): String {
        for (containerKey in arrayOf("updateDescriptions", "notesByLocale")) {
            val obj = json.optJSONObject(containerKey) ?: continue
            val direct = obj.optString(localeKey, "").trim()
            if (direct.isNotEmpty() && !direct.equals("null", ignoreCase = true)) {
                return direct
            }
        }
        return ""
    }

    fun isValidHttpsUrl(raw: String): Boolean {
        if (raw.isBlank()) return false
        val uri = runCatching { URI(raw.trim()) }.getOrNull() ?: return false
        return uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()
    }

    private fun firstNonBlank(vararg candidates: String): String {
        for (item in candidates) {
            val trimmed = item.trim()
            if (trimmed.isNotEmpty() && !trimmed.equals("null", ignoreCase = true)) {
                return trimmed
            }
        }
        return ""
    }
}

data class ContentRange(
    val start: Long,
    val end: Long,
    val total: Long?,
)

object UpdateDownloadMath {
    private val CONTENT_RANGE_RE =
        Regex("""^\s*bytes\s+(\d+)-(\d+)/(\d+|\*)\s*$""", RegexOption.IGNORE_CASE)

    fun parseContentRange(header: String?): ContentRange? {
        val text = header?.trim().orEmpty()
        val match = CONTENT_RANGE_RE.matchEntire(text) ?: return null
        val start = match.groupValues[1].toLongOrNull() ?: return null
        val end = match.groupValues[2].toLongOrNull() ?: return null
        if (start < 0L || end < start) return null
        val totalPart = match.groupValues[3]
        val total = if (totalPart == "*") {
            null
        } else {
            val parsed = totalPart.toLongOrNull() ?: return null
            if (parsed <= end) return null
            parsed
        }
        return ContentRange(start = start, end = end, total = total)
    }

    fun isValidResumeResponse(
        statusCode: Int,
        expectedStart: Long,
        contentRangeHeader: String?,
    ): Boolean {
        if (statusCode == 200) return true
        if (statusCode != 206) return false
        if (expectedStart <= 0L) return true
        val parsed = parseContentRange(contentRangeHeader) ?: return false
        return parsed.start == expectedStart
    }

    fun resolveTotalBytes(
        statusCode: Int,
        startAt: Long,
        contentLength: Long,
        contentRangeHeader: String?,
    ): Long {
        if (statusCode == 206) {
            parseContentRange(contentRangeHeader)?.total?.let { return it }
            return if (contentLength > 0L) startAt + contentLength else -1L
        }
        return if (contentLength > 0L) contentLength else -1L
    }
}
