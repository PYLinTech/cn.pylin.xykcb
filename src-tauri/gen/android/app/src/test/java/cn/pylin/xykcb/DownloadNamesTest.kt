package cn.pylin.xykcb

import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadNamesTest {

    @Test
    fun sanitizeStripsIllegalCharsAndFallsBack() {
        assertEquals("grades2026.xlsx", DownloadNames.sanitize("  grades:2026*.xlsx  "))
        assertEquals("download.bin", DownloadNames.sanitize("///:::**?"))
    }

    @Test
    fun uniqueAppendsNumericSuffixBeforeExtension() {
        val existing = setOf("grades.xlsx", "grades (1).xlsx")
        assertEquals("grades (2).xlsx", DownloadNames.unique("grades.xlsx", existing))
        assertEquals("schedule.png", DownloadNames.unique("schedule.png", existing))
    }
}
