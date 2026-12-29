package com.williamsfyi.warden

import com.williamsfyi.warden.api.VaultwardenApi
import com.williamsfyi.warden.crypto.WardenCrypto
import com.williamsfyi.warden.vault.EmailAliases
import com.williamsfyi.warden.vault.EmailAliases.Service
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Attachments, file Sends and email aliases (0.8). */
class NewFeaturesTest {
    @Test fun filesEncryptTheWayBitwardenReadsThem() {
        val key = WardenCrypto.SymmetricKey.random()
        val plain = ByteArray(100_000) { (it % 251).toByte() }
        val enc = WardenCrypto.encryptFile(plain, key)
        assertEquals(2, enc[0].toInt())
        assertArrayEquals(plain, WardenCrypto.decryptFile(enc, key))
    }

    @Test fun attachmentUploadGoesToTheV2Address() {
        val cert = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val server = MockWebServer().apply { useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory(), false); start() }
        try {
            val trust = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
            val http = OkHttpClient.Builder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).build()
            val api = VaultwardenApi("https://localhost:${server.port}", "d", "Test", "0.8.0", http)
            server.enqueue(MockResponse().setBody("""{"object":"attachment-fileUpload","attachmentId":"att1","url":"/ciphers/c1/attachment/att1","fileUploadType":0}"""))
            server.enqueue(MockResponse().setBody(""))
            val answer = api.attachmentV2("T", "c1", JSONObject().put("key", "2.k|k|k").put("fileName", "2.n|n|n").put("fileSize", 3))
            api.uploadFile("T", answer, "2.n|n|n", byteArrayOf(1, 2, 3), "Upload")
            val first = server.takeRequest()
            assertEquals("/api/ciphers/c1/attachment/v2", first.path)
            assertTrue(first.body.readUtf8().contains("\"fileSize\":3"))
            val second = server.takeRequest()
            assertEquals("/api/ciphers/c1/attachment/att1", second.path)
            assertEquals("Bearer T", second.getHeader("Authorization"))
            val body = second.body.readUtf8()
            assertTrue(body.contains("name=\"data\"")); assertTrue(body.contains("filename=\"2.n|n|n\""))

            // Bitwarden's cloud answers with an Azure upload; Warden says so instead of uploading somewhere wrong.
            assertThrows(VaultwardenApi.ApiException::class.java) {
                api.uploadFile("T", JSONObject().put("url", "https://blob").put("fileUploadType", 1), "n", byteArrayOf(1), "Upload")
            }
        } finally { server.shutdown() }
    }

    @Test fun aliasAnswersAreRead() {
        assertEquals("abc.def@simplelogin.com", EmailAliases.parse(Service.SIMPLELOGIN, """{"alias":"abc.def@simplelogin.com"}"""))
        assertEquals("x1@anonaddy.me", EmailAliases.parse(Service.ADDY, """{"data":{"email":"x1@anonaddy.me"}}"""))
        assertEquals("r2@mozmail.com", EmailAliases.parse(Service.FIREFOX_RELAY, """{"full_address":"r2@mozmail.com"}"""))
        assertEquals("quack7@duck.com", EmailAliases.parse(Service.DUCKDUCKGO, """{"address":"quack7"}"""))
        assertEquals("shop@me.example", EmailAliases.parse(Service.FORWARD_EMAIL, """{"name":"shop","domain":{"name":"me.example"}}"""))
        assertEquals("m.1@fastmail.com", EmailAliases.fastmailAddress(JSONObject(
            """{"methodResponses":[["MaskedEmail/set",{"created":{"warden":{"email":"m.1@fastmail.com"}}},"0"]]}""")))
        assertThrows(EmailAliases.AliasException::class.java) { EmailAliases.parse(Service.SIMPLELOGIN, """{"error":"x"}""") }
    }

    @Test fun aliasRequestsUseEachServicesScheme() {
        val server = MockWebServer().apply { start() }
        try {
            val base = server.url("/").toString().trimEnd('/')
            server.enqueue(MockResponse().setBody("""{"alias":"new@sl.test"}"""))
            val a = EmailAliases.create(EmailAliases.Settings(Service.SIMPLELOGIN, "KEY", server = base), "github.com", OkHttpClient())
            assertEquals("new@sl.test", a)
            val r = server.takeRequest()
            assertEquals("/api/alias/random/new?hostname=github.com", r.path)
            assertEquals("KEY", r.getHeader("Authentication"))

            server.enqueue(MockResponse().setBody("""{"data":{"email":"a@my.test"}}"""))
            EmailAliases.create(EmailAliases.Settings(Service.ADDY, "TOK", domain = "my.test", server = base), null, OkHttpClient())
            val r2 = server.takeRequest()
            assertEquals("/api/v1/aliases", r2.path); assertEquals("Bearer TOK", r2.getHeader("Authorization"))
            assertTrue(r2.body.readUtf8().contains("\"domain\":\"my.test\""))

            server.enqueue(MockResponse().setResponseCode(401))
            assertThrows(EmailAliases.AliasException::class.java) {
                EmailAliases.create(EmailAliases.Settings(Service.SIMPLELOGIN, "BAD", server = base), null, OkHttpClient())
            }
            assertThrows(EmailAliases.AliasException::class.java) { EmailAliases.create(EmailAliases.Settings(Service.ADDY, "TOK"), null, OkHttpClient()) }
        } finally { server.shutdown() }
    }
}
