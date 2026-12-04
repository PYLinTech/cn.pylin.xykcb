package cn.pylin.xykcb

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacyLoginParserTest {

    @Test
    fun mapsV3SchoolCodesAccurately() {
        assertEquals("hnit_a", LegacyLoginParser.mapV3School("HNIT-A"))
        assertEquals("hnit_b", LegacyLoginParser.mapV3School("hnit-b"))
        assertEquals("hynu", LegacyLoginParser.mapV3School(" HYNU "))
        assertEquals("usc", LegacyLoginParser.mapV3School("USC"))
        assertEquals("hnit_a", LegacyLoginParser.mapV3School(null))
        assertEquals("hnit_a", LegacyLoginParser.mapV3School("OTHER"))
    }

    @Test
    fun extractsV4LoginUserFromStringAndRespectsLoggedOutFlag() {
        val loggedInMirror = JSONObject().put(
            "login_user",
            JSONObject()
                .put("school", "hnit_b")
                .put("account", " 2024001 ")
                .put("password", "p@ss#1")
                .put("isLoggedIn", true)
                .toString(),
        ).toString()

        val extracted = LegacyLoginParser.resolvePrimaryLegacyLogin(
            v4SnapshotJson = loggedInMirror,
            v3Account = "v3user",
            v3Password = "v3pass",
            v3SchoolCode = "USC",
            v3MultiAccountJson = null,
        )
        assertNotNull(extracted)
        val parsed = JSONObject(extracted!!)
        assertEquals("hnit_b", parsed.getString("school"))
        assertEquals("2024001", parsed.getString("account"))
        assertEquals("p@ss#1", parsed.getString("password"))
        assertTrue(parsed.getBoolean("isLoggedIn"))

        // If user explicitly logged out in v4, do not resurrect stale v3 credentials.
        val loggedOutMirror = JSONObject().put(
            "login_user",
            JSONObject()
                .put("school", "usc")
                .put("account", "2024001")
                .put("password", "secret")
                .put("isLoggedIn", false)
                .toString(),
        ).toString()

        assertNull(
            LegacyLoginParser.resolvePrimaryLegacyLogin(
                v4SnapshotJson = loggedOutMirror,
                v3Account = "v3user",
                v3Password = "v3pass",
                v3SchoolCode = "USC",
                v3MultiAccountJson = """[{"username":"m1","password":"mp1","schoolCode":"HYNU","timestamp":999}]""",
            ),
        )
    }

    @Test
    fun fallsBackToV3LoginInfoThenLatestMultiAccount() {
        val fromV3Login = LegacyLoginParser.resolvePrimaryLegacyLogin(
            v4SnapshotJson = """{"setting_theme":"dark"}""",
            v3Account = " 2023002 ",
            v3Password = "pw123",
            v3SchoolCode = "USC",
            v3MultiAccountJson = """[{"username":"older","password":"oldpw","schoolCode":"HYNU","timestamp":999999}]""",
        )
        assertNotNull(fromV3Login)
        val v3Obj = JSONObject(fromV3Login!!)
        assertEquals("usc", v3Obj.getString("school"))
        assertEquals("2023002", v3Obj.getString("account"))
        assertEquals("pw123", v3Obj.getString("password"))
        assertTrue(v3Obj.getBoolean("isLoggedIn"))

        val multiJson = """
            [
              {"username":"first","password":"p1","schoolCode":"HNIT-A","timestamp":1000},
              {"username":"","password":"missing","schoolCode":"USC","timestamp":9000},
              {"username":"latest","password":"p2","schoolCode":"HYNU","timestamp":5000},
              {"username":"mid","password":"p3","schoolCode":"HNIT-B","timestamp":2000}
            ]
        """.trimIndent()
        val fromMulti = LegacyLoginParser.resolvePrimaryLegacyLogin(
            v4SnapshotJson = null,
            v3Account = "",
            v3Password = "",
            v3SchoolCode = "",
            v3MultiAccountJson = multiJson,
        )
        assertNotNull(fromMulti)
        val multiObj = JSONObject(fromMulti!!)
        assertEquals("hynu", multiObj.getString("school"))
        assertEquals("latest", multiObj.getString("account"))
        assertEquals("p2", multiObj.getString("password"))
    }

    @Test
    fun handlesMalformedInputsGracefully() {
        assertNull(
            LegacyLoginParser.resolvePrimaryLegacyLogin(
                v4SnapshotJson = "{bad-json",
                v3Account = " ",
                v3Password = "",
                v3SchoolCode = null,
                v3MultiAccountJson = "[not-valid",
            ),
        )
    }
}
