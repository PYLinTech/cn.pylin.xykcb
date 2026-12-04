package cn.pylin.xykcb

import android.webkit.WebViewClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellLogicTest {

    @Test
    fun parsesContentRangeHeaders() {
        val exact = UpdateDownloadMath.parseContentRange("bytes 1024-2047/4096")
        assertNotNull(exact)
        assertEquals(1024L, exact!!.start)
        assertEquals(2047L, exact.end)
        assertEquals(4096L, exact.total)

        val unknownTotal = UpdateDownloadMath.parseContentRange("bytes 0-511/*")
        assertNotNull(unknownTotal)
        assertNull(unknownTotal!!.total)

        assertNull(UpdateDownloadMath.parseContentRange("bytes 500-100/1000"))
        assertNull(UpdateDownloadMath.parseContentRange("bytes 0-1000/500"))
        assertNull(UpdateDownloadMath.parseContentRange("invalid"))
        assertNull(UpdateDownloadMath.parseContentRange(null))
    }

    @Test
    fun validatesResumeResponsesAndResolvesTotalBytes() {
        assertTrue(UpdateDownloadMath.isValidResumeResponse(200, 1024L, null))
        assertTrue(UpdateDownloadMath.isValidResumeResponse(206, 1024L, "bytes 1024-2047/4096"))
        assertFalse(UpdateDownloadMath.isValidResumeResponse(206, 1024L, "bytes 0-2047/4096"))
        assertFalse(UpdateDownloadMath.isValidResumeResponse(206, 1024L, null))
        assertFalse(UpdateDownloadMath.isValidResumeResponse(500, 0L, null))

        assertEquals(
            4096L,
            UpdateDownloadMath.resolveTotalBytes(206, 1024L, 1024L, "bytes 1024-2047/4096"),
        )
        assertEquals(
            2048L,
            UpdateDownloadMath.resolveTotalBytes(206, 1024L, 1024L, "bytes 1024-2047/*"),
        )
        assertEquals(
            4096L,
            UpdateDownloadMath.resolveTotalBytes(200, 0L, 4096L, null),
        )
    }

    @Test
    fun classifiesWebErrorsAndDetectsErrorUrls() {
        assertTrue(ShellErrorRules.isErrorUrl(null))
        assertTrue(ShellErrorRules.isErrorUrl("chrome-error://chromewebdata/"))
        assertTrue(ShellErrorRules.isErrorUrl("about:blank"))
        assertFalse(ShellErrorRules.isErrorUrl("https://xykcb.pylin.cn/"))

        assertTrue(ShellErrorRules.isChromeErrorUrl("chrome-error://chromewebdata/"))
        assertFalse(ShellErrorRules.isChromeErrorUrl("about:blank"))

        assertTrue(ShellErrorRules.isIgnorableErrorDescription("net::ERR_ABORTED"))
        assertFalse(ShellErrorRules.isIgnorableErrorDescription("net::ERR_NAME_NOT_RESOLVED"))

        assertEquals(
            ShellErrorKind.OFFLINE,
            ShellErrorRules.classifyWebError(-2, "net::ERR_NAME_NOT_RESOLVED", isNetworkAvailable = false),
        )
        assertEquals(
            ShellErrorKind.OFFLINE,
            ShellErrorRules.classifyWebError(-2, "net::ERR_INTERNET_DISCONNECTED", isNetworkAvailable = true),
        )
        assertEquals(
            ShellErrorKind.TIMEOUT,
            ShellErrorRules.classifyWebError(WebViewClient.ERROR_TIMEOUT, "net::ERR_TIMED_OUT", isNetworkAvailable = true),
        )
        assertEquals(
            ShellErrorKind.NETWORK,
            ShellErrorRules.classifyWebError(-2, "net::ERR_CONNECTION_REFUSED", isNetworkAvailable = true),
        )
    }

    @Test
    fun formatsByteSizesAndTransferSpeeds() {
        assertEquals("0 B", ShellStatus.formatByteSize(0L))
        assertEquals("512 B", ShellStatus.formatByteSize(512L))
        assertEquals("1.5 KB", ShellStatus.formatByteSize(1536L))
        assertEquals("2.0 MB", ShellStatus.formatByteSize(2L * 1024L * 1024L))
        assertEquals("0 B/s", ShellStatus.formatSpeed(-100L))
        assertEquals("1.5 KB/s", ShellStatus.formatSpeed(1536L))
    }

    @Test
    fun identifiesPrimaryRootsAndMimEs() {
        assertTrue(WebBackRules.isPrimaryRootUrl("https://xykcb.pylin.cn/"))
        assertTrue(WebBackRules.isPrimaryRootUrl("https://xykcb.pylin.cn/schedule"))
        assertTrue(WebBackRules.isPrimaryRootUrl("https://xykcb.pylin.cn/features"))
        assertTrue(WebBackRules.isPrimaryRootUrl("https://xykcb.pylin.cn/mine/"))
        assertTrue(WebBackRules.isPrimaryRootUrl("https://xykcb.pylin.cn/login"))
        assertFalse(WebBackRules.isPrimaryRootUrl("https://xykcb.pylin.cn/login?mode=add"))
        assertFalse(WebBackRules.isPrimaryRootUrl("https://xykcb.pylin.cn/features/duty"))
        assertFalse(WebBackRules.isPrimaryRootUrl("https://xykcb.pylin.cn/mine/about"))

        assertEquals(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            DownloadNames.mime("export.xlsx"),
        )
        assertEquals("image/png", DownloadNames.mime("qr.png", "image/png"))
        assertEquals("text/calendar", DownloadNames.mime("schedule.ics"))
    }

    @Test
    fun validatesAndBuildsQqGroupJoinLinks() {
        val key = "5qSyFS9b8D1iglO-8U4LkXLX8DtMLVSj"
        assertEquals(
            "mqqopensdkapi://bizAgent/qm/qr?url=http%3A%2F%2Fqm.qq.com%2Fcgi-bin%2Fqm%2Fqr%3Ffrom%3Dapp%26p%3Dandroid%26jump_from%3Dwebapi%26k%3D$key",
            QqGroupLinks.buildJoinUrl(" $key "),
        )
        assertNull(QqGroupLinks.buildJoinUrl(""))
        assertNull(QqGroupLinks.buildJoinUrl("short"))
        assertNull(QqGroupLinks.buildJoinUrl("bad&key=12345"))

        assertEquals("1047462477", QqGroupLinks.sanitizeGroupNumber(" 1047462477 "))
        assertNull(QqGroupLinks.sanitizeGroupNumber("abc"))
        assertNull(QqGroupLinks.sanitizeGroupNumber("123"))
    }
}
