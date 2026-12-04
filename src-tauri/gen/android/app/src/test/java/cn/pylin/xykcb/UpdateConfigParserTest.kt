package cn.pylin.xykcb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateConfigParserTest {

    @Test
    fun parsesLegacyXykcbConfigWithLocalizedNotes() {
        val raw = """
            {
              "latestVersionCode": 26120201,
              "latestVersionName": "5.1.0",
              "directlink": "https://cdn.pylin.cn/xykcb-5.1.0.apk",
              "updateDescription": "中文更新说明",
              "updateDescriptionEn": "English release notes"
            }
        """.trimIndent()

        val zh = UpdateConfigParser.parse(raw, "zh-cn")
        assertNotNull(zh)
        assertEquals(26120201L, zh!!.versionCode)
        assertEquals("5.1.0", zh.versionName)
        assertEquals("https://cdn.pylin.cn/xykcb-5.1.0.apk", zh.downloadUrl)
        assertEquals("中文更新说明", zh.notes)
        assertNull(zh.checksum)
        assertFalse(zh.force)

        val en = UpdateConfigParser.parse(raw, "en")
        assertNotNull(en)
        assertEquals("English release notes", en!!.notes)
    }

    @Test
    fun parsesNewStyleFieldsWithChecksumAndForce() {
        val sha = "a".repeat(64)
        val raw = """
            {
              "versionCode": 26120300,
              "versionName": "5.2.0",
              "downloadUrl": "https://api.pylin.cn/releases/xykcb.apk",
              "notes": "Security update",
              "checksum": "${sha.uppercase()}",
              "force": true
            }
        """.trimIndent()

        val parsed = UpdateConfigParser.parse(raw, "zh-cn")
        assertNotNull(parsed)
        assertEquals(26120300L, parsed!!.versionCode)
        assertEquals(sha, parsed.checksum)
        assertTrue(parsed.force)
    }

    @Test
    fun rejectsInsecureDownloadUrl() {
        val raw = """
            {
              "latestVersionCode": 26120201,
              "directlink": "http://cdn.pylin.cn/xykcb.apk",
              "updateDescription": "Insecure"
            }
        """.trimIndent()

        assertNull(UpdateConfigParser.parse(raw, "zh-cn"))
    }

    @Test
    fun rejectsMalformedChecksum() {
        val raw = """
            {
              "latestVersionCode": 26120201,
              "directlink": "https://cdn.pylin.cn/xykcb.apk",
              "checksum": "not-a-sha256"
            }
        """.trimIndent()

        assertNull(UpdateConfigParser.parse(raw, "zh-cn"))
    }

    @Test
    fun resolvesLocalizedNotesAcrossAllSixLocalesWithFallbackChain() {
        val raw = """
            {
              "latestVersionCode": 26120301,
              "directlink": "https://cdn.pylin.cn/xykcb.apk",
              "updateDescription": "中文默认说明",
              "updateDescriptionEn": "English notes",
              "updateDescriptionFr": "Notes en français",
              "notesRu": "Заметки на русском",
              "updateDescriptions": {
                "es": "Notas en español",
                "ar": "ملاحظات بالعربية"
              }
            }
        """.trimIndent()

        assertEquals("中文默认说明", UpdateConfigParser.parse(raw, "zh-cn")!!.notes)
        assertEquals("English notes", UpdateConfigParser.parse(raw, "en-US")!!.notes)
        assertEquals("Notes en français", UpdateConfigParser.parse(raw, "fr")!!.notes)
        assertEquals("Заметки на русском", UpdateConfigParser.parse(raw, "ru")!!.notes)
        assertEquals("Notas en español", UpdateConfigParser.parse(raw, "es")!!.notes)
        assertEquals("ملاحظات بالعربية", UpdateConfigParser.parse(raw, "ar")!!.notes)

        val fallbackRaw = """
            {
              "latestVersionCode": 26120301,
              "directlink": "https://cdn.pylin.cn/xykcb.apk",
              "updateDescription": "中文默认说明",
              "updateDescriptionEn": "English fallback"
            }
        """.trimIndent()

        assertEquals("English fallback", UpdateConfigParser.parse(fallbackRaw, "fr")!!.notes)
        assertEquals("中文默认说明", UpdateConfigParser.parse(fallbackRaw, "zh-CN")!!.notes)
    }
}
