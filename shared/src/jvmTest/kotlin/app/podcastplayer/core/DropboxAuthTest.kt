package app.podcastplayer.core

import app.podcastplayer.core.export.DropboxAuth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DropboxAuthTest {
    @Test fun dropbox() {
        // RFC 7636 appendix B example.
        val v = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        val expected = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
        val sha = java.security.MessageDigest.getInstance("SHA-256")
        assertEquals(expected, DropboxAuth.challenge(v) { sha.digest(it) })
        val expectedArg = "{\"path\":\"/PodcastPlayer/a \\u00e9.md\",\"mode\":\"overwrite\",\"mute\":true,\"strict_conflict\":false}"
        assertEquals(expectedArg, DropboxAuth.uploadArg("/PodcastPlayer/a \u00e9.md"))
        assertEquals("/Export/x.md", DropboxAuth.remotePath("/Export/", "x.md"))
        assertEquals("/x.md", DropboxAuth.remotePath("", "x.md"))
        assertTrue(DropboxAuth.authorizeUrl("abc", "ch").contains("token_access_type=offline"))
        assertEquals(64, DropboxAuth.verifier { 0 }.length)
    }
}
