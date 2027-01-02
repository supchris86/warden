package com.williamsfyi.warden

import com.williamsfyi.warden.autofill.UriMatch
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UriMatchTest {
    @Test fun sameSiteByDefault() {
        assertTrue(UriMatch.matches("https://accounts.google.com/signin", null, "mail.google.com"))
        assertTrue(UriMatch.matches("login.example.com", null, "www.example.com"))
        assertTrue(UriMatch.matches("example.com", 0, "example.com"))
        assertTrue(UriMatch.matches("https://www.example.co.uk", null, "shop.example.co.uk"))
        assertFalse(UriMatch.matches("example.co.uk", null, "other.co.uk"))
        assertFalse(UriMatch.matches("example.com", null, "example.org"))
        assertFalse(UriMatch.matches("evilexample.com", null, "example.com"))
        assertTrue(UriMatch.matches("http://192.168.1.10:8123", null, "192.168.1.10"))
        assertTrue(UriMatch.matches("homeassistant.local:8123", null, "homeassistant.local"))
    }

    @Test fun matchSettings() {
        assertFalse(UriMatch.matches("https://login.example.com", UriMatch.HOST, "www.example.com"))
        assertTrue(UriMatch.matches("https://login.example.com", UriMatch.HOST, "login.example.com"))
        assertTrue(UriMatch.matches("https://example.com/login", UriMatch.EXACT, "www.example.com"))
        assertTrue(UriMatch.matches("^https://(www\\.)?example\\.com/", UriMatch.REGEX, "example.com"))
        assertFalse(UriMatch.matches("example.com", UriMatch.NEVER, "example.com"))
    }
}
