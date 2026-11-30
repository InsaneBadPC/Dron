// language: Kotlin, file: AppUpdateManagerTest.kt, target: JVM Unit Test
package cz.wolfie.drone.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateManagerTest {

    @Test
    fun `parses release version json metadata accurately`() {
        val sampleJson = """
            {
              "versionCode": 12,
              "versionName": "1.0.12",
              "apkUrl": "https://github.com/InsaneBadPC/Dron/releases/download/v1.0.12/Dron-latest.apk",
              "sha256": "E3B0C44298FC1C149AFBF4C8996FB92427AE41E4649B934CA495991B7852B855",
              "builtAt": "2026-11-30T13:45:00Z",
              "commit": "a473fd2",
              "notes": "Automatický build #12"
            }
        """.trimIndent()

        val info = AppUpdateManager.parseVersionJson(sampleJson)
        assertNotNull(info)
        assertEquals(12, info!!.versionCode)
        assertEquals("1.0.12", info.versionName)
        assertEquals(
            "https://github.com/InsaneBadPC/Dron/releases/download/v1.0.12/Dron-latest.apk",
            info.apkUrl
        )
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            info.sha256
        )
        assertEquals("a473fd2", info.commit)
    }

    @Test
    fun `rejects malformed or non-http apkUrl`() {
        val badJson = """{"versionCode": 5, "versionName": "1.0.5", "apkUrl": "ftp://bad/file.apk"}"""
        assertNull(AppUpdateManager.parseVersionJson(badJson))
    }

    @Test
    fun `version comparison triggers update strictly on higher versionCode`() {
        assertTrue(AppUpdateManager.isNewerVersion(remoteVersionCode = 3, localVersionCode = 2))
        assertFalse(AppUpdateManager.isNewerVersion(remoteVersionCode = 2, localVersionCode = 2))
        assertFalse(AppUpdateManager.isNewerVersion(remoteVersionCode = 1, localVersionCode = 2))
    }

    @Test
    fun `computes exact SHA-256 hex for empty byte array`() {
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            AppUpdateManager.computeSha256Hex(ByteArray(0))
        )
    }
}
