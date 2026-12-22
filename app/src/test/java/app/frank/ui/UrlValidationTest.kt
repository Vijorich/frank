package app.frank.ui

import org.junit.Assert.assertFalse
import app.frank.providers.isProviderUrlValid
import app.frank.providers.isLoopbackHttpUrl
import app.frank.providers.isHttpsUrl
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlValidationTest {

    @Test
    fun `cleartext http is rejected`() {
        assertFalse("http://api.test/v1".isHttpsUrl())
        assertFalse("http://localhost:8080".isHttpsUrl())
    }

    @Test
    fun `https is accepted`() {
        assertTrue("https://api.test/v1".isHttpsUrl())
    }

    @Test
    fun `scheme check is case-insensitive`() {
        assertTrue("HTTPS://api.test".isHttpsUrl())
        assertTrue("HtTpS://api.test".isHttpsUrl())
    }

    @Test
    fun `garbage is rejected`() {
        assertFalse("".isHttpsUrl())
        assertFalse("api.test".isHttpsUrl())
        assertFalse("ftp://api.test".isHttpsUrl())
        assertFalse("not a url".isHttpsUrl())
    }

    @Test
    fun `callers validate the trimmed string`() {
        // A pasted leading space must not block a valid URL once the caller trims -
        // the saved value is trimmed too.
        assertFalse(" https://api.test/v1".isHttpsUrl())
        assertTrue(" https://api.test/v1".trim().isHttpsUrl())
    }

    @Test
    fun `https endpoints are valid provider urls`() {
        assertTrue("https://api.test/v1".isProviderUrlValid())
        assertFalse("https://api.test/v1".isLoopbackHttpUrl())
    }

    @Test
    fun `loopback http endpoints are valid and keyless`() {
        listOf(
            "http://localhost:8080/v1",
            "http://127.0.0.1:11434/v1",
            "http://[::1]:1234/v1",
        ).forEach { url ->
            assertTrue("$url should be valid", url.isProviderUrlValid())
            assertTrue("$url should be loopback", url.isLoopbackHttpUrl())
        }
    }

    @Test
    fun `loopback checks tolerate scheme case and surrounding whitespace`() {
        assertTrue(" HTTP://LOCALHOST:8080 ".trim().isLoopbackHttpUrl())
        assertTrue(" HtTp://127.0.0.1:8080/v1 ".trim().isProviderUrlValid())
        assertTrue("http://[::1]:1234/".isLoopbackHttpUrl())
    }

    @Test
    fun `remote cleartext http is not a valid provider url`() {
        assertFalse("http://api.test/v1".isProviderUrlValid())
        assertFalse("http://api.test/v1".isLoopbackHttpUrl())
        assertFalse("http://127.0.0.1.evil.test:8080/v1".isProviderUrlValid())
    }
}
