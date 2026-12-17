package com.danielthemaniel.tapdroid

import com.danielthemaniel.tapdroid.update.UpdateChecker
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class UpdateTest {
    @Test fun versions() {
        assertTrue(UpdateChecker.isNewer("0.6.1", "0.6.0"))
        assertTrue(UpdateChecker.isNewer("v0.10.0", "0.9.9"))
        assertTrue(UpdateChecker.isNewer("1.0.0", "1.0.0-beta"))
        assertFalse(UpdateChecker.isNewer("0.6.0", "0.6.0"))
        assertFalse(UpdateChecker.isNewer("0.5.9", "0.6"))
        assertFalse(UpdateChecker.isNewer("1.0.0-beta", "1.0.0"))
    }

    @Test fun parsesGithubRelease() {
        val o = Json.parseToJsonElement(
            """{"tag_name":"v0.6.1","html_url":"https://github.com/x/y/releases/tag/v0.6.1","body":"- fixes\n",
               "assets":[{"name":"TapDroid-0.6.1.apk.sha256","browser_download_url":"https://e/sha","size":90},
                         {"name":"TapDroid-0.6.1.apk","browser_download_url":"https://e/apk","size":58000000}]}"""
        ).jsonObject
        val info = UpdateChecker.parseRelease(o)!!
        assertEquals("0.6.1", info.version)
        assertEquals("https://e/apk", info.apkUrl)
        assertEquals(58000000L, info.apkSize)
        assertEquals("- fixes", info.notes)
    }
}
