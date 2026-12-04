package com.meetily.mobile

import com.meetily.mobile.security.EndpointApproval
import com.meetily.mobile.security.EndpointOrigin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Origins (scheme, host, port) and what an API key may contain. */
class EndpointOriginTest {

    private fun key(url: String): String? = EndpointOrigin.parse(url)?.key

    @Test
    fun anOriginIsSchemeHostAndPortLowerCased() {
        assertEquals("http://nas.lan:11434", key("HTTP://NAS.lan:11434/v1"))
        assertEquals("http://192.168.1.50:80", key("http://192.168.1.50/v1"))
        assertEquals("https://api.example.com:443", key(" https://api.example.com/v1 "))
        assertEquals("https://api.example.com:8443", key("https://api.example.com:8443"))
        assertEquals("http://[::1]:11434", key("http://[::1]:11434/v1"))
    }

    @Test
    fun pathQueryAndUserInfoAreNotPartOfIt() {
        assertEquals(key("http://Host:11434/v1"), key("http://host:11434/api?x=1"))
        assertEquals("http://host:11434", key("http://user:secret@host:11434/v1"))
        assertNotEquals(key("http://host:11434/v1"), key("http://host:11435/v1"))
        assertNotEquals(key("http://host:11434/v1"), key("https://host:11434/v1"))
    }

    @Test
    fun anAddressWithoutAUsableHostHasNoOrigin() {
        assertNull(key(""))
        assertNull(key("   "))
        assertNull(key("ftp://host/v1"))
        assertNull(key("http://"))
        assertNull(key("http://my_nas:11434/v1"))
        assertNull(key("192.168.1.50:11434/v1"))
        assertNull(key("not a url at all"))
    }

    @Test
    fun labelsNameHostsUnlessOnlyThePortOrSchemeDiffers() {
        val cloud = EndpointOrigin.parse("https://api.example.com/v1")!!
        val lan = EndpointOrigin.parse("http://192.168.1.50:11434/v1")!!
        assertEquals("api.example.com" to "192.168.1.50", EndpointOrigin.labels(cloud, lan))
        val other = EndpointOrigin.parse("http://192.168.1.50:8080/v1")!!
        assertEquals(
            "http://192.168.1.50:11434" to "http://192.168.1.50:8080",
            EndpointOrigin.labels(lan, other)
        )
    }

    @Test
    fun aKeyIsPrintableAsciiWithoutSpaces() {
        assertTrue(EndpointApproval.isValidKey(""))
        assertTrue(EndpointApproval.isValidKey("sk-ABCdef_0123456789.~!"))
        assertFalse(EndpointApproval.isValidKey("sk-abc def"))
        assertFalse(EndpointApproval.isValidKey("sk-abc\tdef"))
        assertFalse(EndpointApproval.isValidKey("sk-abc\ndef"))
        assertFalse(EndpointApproval.isValidKey("sk-abc\u007Fdef"))
        assertFalse(EndpointApproval.isValidKey("sk-abcédef"))
    }
}
