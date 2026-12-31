package app.fonte

import app.fonte.net.Http
import app.fonte.net.Http.Hop
import org.junit.Test
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Where a redirect may go, and where the token may go with it. */
class RedirectTest {
    private val api = "api.github.com"

    @Test fun anotherHostDropsTheToken() {
        val cdn = "https://release-assets.example.com/a.apk?sig=1"
        assertEquals(Hop.Restart(cdn), Http.nextHop(api, cdn, credentials = true))
        // With no token, the request follows the redirect as it is.
        assertEquals(Hop.Follow, Http.nextHop(api, cdn, credentials = false))
    }

    @Test fun sameHostKeepsTheToken() {
        assertEquals(Hop.Follow, Http.nextHop(api, "https://api.github.com/repositories/1/releases", credentials = true))
        assertEquals(Hop.Follow, Http.nextHop(api, "https://API.GitHub.com/x", credentials = true))
    }

    @Test fun refusesInsecureOrBrokenAddresses() {
        for (credentials in listOf(true, false)) {
            assertEquals(Hop.Refuse, Http.nextHop(api, "http://api.github.com/x", credentials))
            assertEquals(Hop.Refuse, Http.nextHop(api, "http://example.com/a.apk", credentials))
            assertEquals(Hop.Refuse, Http.nextHop(api, "ftp://example.com/a.apk", credentials))
            assertEquals(Hop.Refuse, Http.nextHop(api, "https:///no-host", credentials))
            assertEquals(Hop.Refuse, Http.nextHop(api, "https://exa mple.com/", credentials))
            assertEquals(Hop.Refuse, Http.nextHop(api, "/relative", credentials))
        }
    }

    /** The first address of each request, before the engine sees it. */
    @Test fun onlyHttpsAddressesWithAHostAreAllowed() {
        Http.requireHttps("https://example.org/a.apk")
        for (url in listOf("http://example.org/a.apk", "ftp://example.org/a.apk", "https:///a.apk", "example.org", "https://a b/")) {
            assertFailsWith<IOException>(url) { Http.requireHttps(url) }
        }
    }

    /** The user reads only the name of an error of the engine, not its log text. */
    @Test fun engineErrorsAreShort() {
        assertEquals("Connection lost", Http.other("Exception in CronetUrlRequest: net::ERR_CONNECTION_ABORTED, ErrorCode=11, InternalErrorCode=-103, Retryable=false"))
        assertEquals("Network error (ERR_CERT_DATE_INVALID)", Http.other("Exception in CronetUrlRequest: net::ERR_CERT_DATE_INVALID, ErrorCode=11"))
        assertEquals("Android blocks Fonte on the local network", Http.other("net::ERR_LOCAL_NETWORK_PERMISSION_MISSING"))
        for (text in listOf(null, "", "Something else")) assertEquals("Network error", Http.other(text))
    }

    @Test fun restartSendsNoAuthorizationInAnyCase() {
        val headers = mapOf("authorization" to "Bearer t", "AUTHORIZATION" to "Bearer t", "Accept" to "application/octet-stream")
        assertEquals(mapOf("Accept" to "application/octet-stream"), Http.withoutAuth(headers))
        assertEquals(mapOf("Accept" to "x"), Http.withoutAuth(mapOf("Accept" to "x")))
    }
}
