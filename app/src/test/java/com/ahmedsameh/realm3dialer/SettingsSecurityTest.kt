package com.ahmedsameh.realm3dialer

import java.io.File
import kotlin.io.path.createTempDirectory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSecurityTest {

    @Test
    fun safeExternalUrl_acceptsExpectedHttpsUrls() {
        assertTrue(SettingsUi.isSafeExternalUrl(SettingsUi.GITHUB_REPO_URL))
        assertTrue(SettingsUi.isSafeExternalUrl(SettingsUi.GITHUB_RELEASES_URL))
        assertTrue(SettingsUi.isSafeExternalUrl("HTTPS://github.com/0i-aui/Realme3-Dialer?tab=readme"))
    }

    @Test
    fun safeExternalUrl_rejectsUnsafeOrMalformedUrls() {
        assertFalse(SettingsUi.isSafeExternalUrl("http://github.com/0i-aui/Realme3-Dialer"))
        assertFalse(SettingsUi.isSafeExternalUrl("javascript:alert(1)"))
        assertFalse(SettingsUi.isSafeExternalUrl("file:///etc/passwd"))
        assertFalse(SettingsUi.isSafeExternalUrl("content://com.android.contacts/contacts"))
        assertFalse(SettingsUi.isSafeExternalUrl("https://"))
        assertFalse(SettingsUi.isSafeExternalUrl("https://localhost"))
        assertFalse(SettingsUi.isSafeExternalUrl("https://github.com evil.com"))
        assertFalse(SettingsUi.isSafeExternalUrl("https://github.com@evil.example/path"))
        assertFalse(SettingsUi.isSafeExternalUrl("https://.example.com"))
        assertFalse(SettingsUi.isSafeExternalUrl("https://example.com\\path"))
    }

    @Test
    fun confinedChildFile_allowsDirectChildOnly() {
        val tempRoot = createTempDirectory("nidaa_confine_test").toFile()
        try {
            val child = File(tempRoot, "call_001.wav")
            val traversal = File(tempRoot, "../escape.wav")
            val deepTraversal = File(tempRoot, "../../etc/passwd")
            val nested = File(File(tempRoot, "sub"), "call_002.wav")

            assertTrue(SettingsUi.isConfinedChildFile(tempRoot, child))
            assertFalse(SettingsUi.isConfinedChildFile(tempRoot, traversal))
            assertFalse(SettingsUi.isConfinedChildFile(tempRoot, deepTraversal))
            assertFalse(SettingsUi.isConfinedChildFile(tempRoot, nested))
            assertFalse(SettingsUi.isConfinedChildFile(tempRoot, tempRoot))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun settingsBackup_rejectsOversizedContent() {
        val oversized = buildString {
            append("NIDAA_BACKUP_V1\n")
            repeat(SettingsBackup.MAX_BACKUP_BYTES + 16) { append('a') }
        }
        assertNull(SettingsBackup.parse(oversized))
    }

    @Test
    fun settingsBackup_capsKeyCountAndDropsOversizedTokens() {
        val payload = buildString {
            append("NIDAA_BACKUP_V1\n")
            for (i in 1..80) {
                append("key_").append(i).append('=').append("val_").append(i).append('\n')
            }
            append("k_long_val=").append("x".repeat(200)).append('\n')
            append("k".repeat(200)).append("=short\n")
        }
        val parsed = SettingsBackup.parse(payload)
        assertNotNull(parsed)
        assertEquals(64, parsed!!.size)

        val oversizedTokenPayload = buildString {
            append("NIDAA_BACKUP_V1\n")
            append("ok=1\n")
            append("bad_val=").append("x".repeat(129)).append('\n')
            append("k".repeat(129)).append("=v\n")
            append("valid=true\n")
        }
        val tokenParsed = SettingsBackup.parse(oversizedTokenPayload)
        assertNotNull(tokenParsed)
        assertEquals(mapOf("ok" to "1", "valid" to "true"), tokenParsed)
    }

    @Test
    fun settingsBackup_acceptsLegacyHeaderAndRejectsUnknownHeader() {
        assertEquals(
            mapOf("dial_theme" to "analog"),
            SettingsBackup.parse("MUTASIL_BACKUP_V1\ndial_theme=analog\n")
        )
        assertNull(SettingsBackup.parse("UNKNOWN_V1\ndial_theme=analog\n"))
        assertNull(SettingsBackup.parse(""))
    }
}
