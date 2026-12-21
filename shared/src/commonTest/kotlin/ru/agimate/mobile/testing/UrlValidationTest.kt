package ru.agimate.mobile.testing

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import ru.agimate.mobile.core.platform.isSafeHttpsUrl

class UrlValidationTest {

    @Test
    fun acceptsHttpsWithHost() {
        assertTrue(isSafeHttpsUrl("https://example.com"))
        assertTrue(isSafeHttpsUrl("https://example.com/path?query=1#frag"))
    }

    @Test
    fun acceptsHttpsWithPortUserInfoAndUppercaseScheme() {
        assertTrue(isSafeHttpsUrl("HTTPS://Example.com:8443/path"))
        assertTrue(isSafeHttpsUrl("https://user@example.com/path"))
    }

    @Test
    fun rejectsOtherSchemes() {
        assertFalse(isSafeHttpsUrl("http://example.com"))
        assertFalse(isSafeHttpsUrl("javascript:alert(1)"))
        assertFalse(isSafeHttpsUrl("intent://example.com"))
        assertFalse(isSafeHttpsUrl("file:///etc/passwd"))
        assertFalse(isSafeHttpsUrl("agimate://auth"))
    }

    @Test
    fun rejectsHttpsWithoutHost() {
        assertFalse(isSafeHttpsUrl("https://"))
        assertFalse(isSafeHttpsUrl("https:///path"))
    }

    @Test
    fun rejectsBlankOrRelativeUrls() {
        assertFalse(isSafeHttpsUrl(""))
        assertFalse(isSafeHttpsUrl("   "))
        assertFalse(isSafeHttpsUrl("example.com"))
        assertFalse(isSafeHttpsUrl("//example.com"))
    }
}
