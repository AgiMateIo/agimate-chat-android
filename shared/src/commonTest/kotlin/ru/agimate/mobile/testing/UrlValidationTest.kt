package ru.agimate.mobile.testing

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import ru.agimate.mobile.core.platform.isInsecureOrigin
import ru.agimate.mobile.core.platform.isSafeHttpsUrl
import ru.agimate.mobile.core.platform.isSafeWebUrl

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

    @Test
    fun safeWebUrlRejectsInsecureHttpByDefault() {
        assertFalse(isSafeWebUrl("http://10.0.2.2:8000"))
        assertFalse(isSafeWebUrl("http://example.com"))
        assertFalse(isSafeWebUrl("http://example.com", allowInsecure = false))
    }

    @Test
    fun safeWebUrlAllowsInsecureHttpWhenRequested() {
        assertTrue(isSafeWebUrl("http://10.0.2.2:8000", allowInsecure = true))
        assertTrue(isSafeWebUrl("http://example.com/path?query=1", allowInsecure = true))
        assertTrue(isSafeWebUrl("HTTP://Example.com:8080", allowInsecure = true))
    }

    @Test
    fun safeWebUrlAcceptsHttpsRegardlessOfInsecureFlag() {
        assertTrue(isSafeWebUrl("https://example.com"))
        assertTrue(isSafeWebUrl("https://example.com", allowInsecure = true))
        assertTrue(isSafeWebUrl("HTTPS://Example.com:8443/path"))
    }

    @Test
    fun safeWebUrlRequiresNonEmptyHost() {
        assertFalse(isSafeWebUrl("https://"))
        assertFalse(isSafeWebUrl("https:///path"))
        assertFalse(isSafeWebUrl("https://:8443/path"))
        assertFalse(isSafeWebUrl("http://", allowInsecure = true))
        assertFalse(isSafeWebUrl("http:///path", allowInsecure = true))
        assertFalse(isSafeWebUrl("http://:8000/path", allowInsecure = true))
    }

    @Test
    fun safeWebUrlRejectsOtherSchemes() {
        assertFalse(isSafeWebUrl("javascript:alert(1)", allowInsecure = true))
        assertFalse(isSafeWebUrl("file:///etc/passwd", allowInsecure = true))
        assertFalse(isSafeWebUrl("intent://example.com", allowInsecure = true))
        assertFalse(isSafeWebUrl("example.com", allowInsecure = true))
        assertFalse(isSafeWebUrl("//example.com", allowInsecure = true))
        assertFalse(isSafeWebUrl("", allowInsecure = true))
    }

    @Test
    fun insecureOriginDetectsHttpScheme() {
        assertTrue(isInsecureOrigin("http://10.0.2.2:8000"))
        assertTrue(isInsecureOrigin("  HTTP://Example.com  "))
        assertTrue(isInsecureOrigin("example.com"))
        assertFalse(isInsecureOrigin("https://api.agimate.io"))
        assertFalse(isInsecureOrigin("ftp://host"))
        assertFalse(isInsecureOrigin(""))
    }
}
