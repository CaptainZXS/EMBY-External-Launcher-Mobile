package com.mediaremote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EmbyUrlUtilsTest {

    @Test
    fun normalizesBareHostPortToHttp() {
        assertEquals("http://192.168.1.10:8096", EmbyUrlUtils.normalizeServerUrl("192.168.1.10:8096"))
        assertEquals("http://emby.local:8096", EmbyUrlUtils.normalizeServerUrl("  emby.local:8096/  "))
    }

    @Test
    fun keepsHttpsAndSubPathWithoutTrailingSlash() {
        assertEquals("https://media.example.com", EmbyUrlUtils.normalizeServerUrl("HTTPS://Media.Example.com/"))
        assertEquals("http://host:8096/emby", EmbyUrlUtils.normalizeServerUrl("http://host:8096/emby/"))
    }

    @Test
    fun rejectsUnsafeOrUnsupportedServerInputs() {
        assertNull(EmbyUrlUtils.normalizeServerUrl(""))
        assertNull(EmbyUrlUtils.normalizeServerUrl("ftp://host"))
        assertNull(EmbyUrlUtils.normalizeServerUrl("http://user:pass@host:8096"))
        assertNull(EmbyUrlUtils.normalizeServerUrl("http://host:8096/?api_key=secret"))
        assertNull(EmbyUrlUtils.normalizeServerUrl("http://host:8096/#frag"))
        assertNull(EmbyUrlUtils.normalizeServerUrl("http://host:8096/../etc"))
        assertNull(EmbyUrlUtils.normalizeServerUrl("http://bad host/"))
    }

    @Test
    fun normalizesReceiverHostsFromManyInputs() {
        assertEquals("192.168.0.5", EmbyUrlUtils.normalizeReceiverHost("192.168.0.5:8765"))
        assertEquals("192.168.0.5", EmbyUrlUtils.normalizeReceiverHost("http://192.168.0.5:8765/ws"))
        assertEquals("pc.local", EmbyUrlUtils.normalizeReceiverHost("ws://pc.local:8765"))
        assertEquals("fe80::1", EmbyUrlUtils.normalizeReceiverHost("[fe80::1]:8765"))
        assertEquals("my-pc", EmbyUrlUtils.normalizeReceiverHost("my-pc/"))
    }

    @Test
    fun rejectsInvalidReceiverHosts() {
        assertNull(EmbyUrlUtils.normalizeReceiverHost(""))
        assertNull(EmbyUrlUtils.normalizeReceiverHost("bad host"))
        assertNull(EmbyUrlUtils.normalizeReceiverHost("http://user@pc:8765"))
        assertNull(EmbyUrlUtils.normalizeReceiverHost("ftp://pc:8765"))
        assertNull(EmbyUrlUtils.normalizeReceiverHost("bad?host"))
    }

    @Test
    fun escapesAuthorizationHeaderValues() {
        assertEquals("a \\\"quoted\\\" name\\\\end", EmbyUrlUtils.escapeAuthValue("a \"quoted\" name\\end"))
        assertEquals("line1 line2", EmbyUrlUtils.escapeAuthValue("line1\r\nline2"))
    }
}
