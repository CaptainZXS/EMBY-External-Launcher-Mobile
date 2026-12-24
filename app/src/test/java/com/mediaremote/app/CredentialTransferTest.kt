package com.mediaremote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.Base64

class CredentialTransferTest {

    private val javaBase64 = object : CredentialTransfer.Base64Codec {
        override fun encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
        override fun decode(text: String): ByteArray = Base64.getDecoder().decode(text)
    }

    @Before
    fun setUp() {
        CredentialTransfer.codec = javaBase64
    }

    private fun sampleSnapshot() = CredentialSnapshot(
        profiles = listOf(
            ExportedProfile(
                key = "profile-1",
                serverUrl = "http://192.168.0.104:8096",
                serverId = "server-id-1",
                serverName = "Home Emby",
                serverVersion = "4.10.3.0",
                userId = "user-1",
                userName = "Alex",
                accessToken = "super-secret-access-token"
            ),
            ExportedProfile(
                key = "profile-2",
                serverUrl = "https://emby.example.com:8920/emby",
                serverId = "server-id-2",
                serverName = "Remote",
                serverVersion = "4.10.3.0",
                userId = "user-2",
                userName = "Blair",
                accessToken = "another-secret-token"
            )
        ),
        remembered = RememberedCredentials(
            serverUrl = "http://192.168.0.104:8096",
            username = "Alex",
            password = "my-private-password"
        ),
        activeKey = "profile-1"
    )

    @Test
    fun exportEncryptsPayloadAndImportRestoresAllAccounts() {
        val file = CredentialTransfer.export(sampleSnapshot(), "correct-horse-battery")
        assertFalse("Plaintext token leaked", file.contains("super-secret-access-token"))
        assertFalse("Plaintext password leaked", file.contains("my-private-password"))
        assertFalse("Plaintext username leaked", file.contains("\"Alex\""))
        assertTrue(file.contains("\"kdf\":\"PBKDF2WithHmacSHA256\""))

        val restored = CredentialTransfer.import(file, "correct-horse-battery")
        assertEquals(2, restored.profiles.size)
        assertEquals("profile-1", restored.activeKey)
        assertEquals("super-secret-access-token", restored.profiles.first().accessToken)
        assertEquals("my-private-password", restored.remembered?.password)
        assertEquals("https://emby.example.com:8920/emby", restored.profiles[1].serverUrl)
    }

    @Test
    fun wrongPassphraseAndCorruptedFilesAreRejected() {
        val file = CredentialTransfer.export(sampleSnapshot(), "correct-horse-battery")
        assertNotEquals(file, CredentialTransfer.export(sampleSnapshot(), "correct-horse-battery"))
        try {
            CredentialTransfer.import(file, "wrong-passphrase")
            fail("Expected invalid credentials file error")
        } catch (e: CredentialTransfer.InvalidCredentialsFile) {
            assertTrue(e.message.orEmpty().contains("passphrase", ignoreCase = true))
        }
        try {
            CredentialTransfer.import("{\"format\":\"unknown\"}", "correct-horse-battery")
            fail("Expected invalid format error")
        } catch (e: CredentialTransfer.InvalidCredentialsFile) {
            assertTrue(e.message.orEmpty().contains("format", ignoreCase = true))
        }
        try {
            CredentialTransfer.import(file.take(file.length - 12), "correct-horse-battery")
            fail("Expected corrupted file error")
        } catch (_: CredentialTransfer.InvalidCredentialsFile) {
        }
    }

    @Test
    fun shortPassphraseIsRejected() {
        try {
            CredentialTransfer.export(sampleSnapshot(), "short")
            fail("Expected short passphrase rejection")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message.orEmpty().contains("8"))
        }
    }

    @Test
    fun urlNormalizationIsSharedAcrossAuthAndStorage() {
        assertEquals(
            EmbyUrlUtils.normalizeServerUrl("HTTP://192.168.0.104:8096/emby/"),
            EmbyAuthClient.normalizeServerUrl("HTTP://192.168.0.104:8096/emby/")
        )
        assertNull(EmbyAuthClient.normalizeServerUrl("ftp://192.168.0.104:8096"))
        assertEquals("http://192.168.0.104:8096/emby", EmbyAuthClient.normalizeServerUrl("192.168.0.104:8096/emby/"))
    }
}
