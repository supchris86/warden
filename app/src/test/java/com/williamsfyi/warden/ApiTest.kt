package com.williamsfyi.warden

import com.williamsfyi.warden.api.VaultwardenApi
import com.williamsfyi.warden.api.VaultwardenApi.TokenResult
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The API client against a fake HTTPS Vaultwarden. */
class ApiTest {
    private lateinit var server: MockWebServer
    private lateinit var api: VaultwardenApi

    @Before fun setUp() {
        val cert = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        server = MockWebServer().apply {
            useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory(), false)
            start()
        }
        val client = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        val http = OkHttpClient.Builder().sslSocketFactory(client.sslSocketFactory(), client.trustManager).build()
        api = VaultwardenApi("https://localhost:${server.port}", "device-1", "Test phone", "0.1.0", http)
    }

    @After fun tearDown() { server.shutdown() }

    @Test fun preloginReadsArgon2() {
        server.enqueue(MockResponse().setBody("""{"kdf":1,"kdfIterations":3,"kdfMemory":64,"kdfParallelism":4}"""))
        val k = api.prelogin("Me@Example.com")
        assertEquals(1, k.type); assertEquals(64, k.memoryMiB)
        val req = server.takeRequest()
        assertEquals("/identity/accounts/prelogin", req.path)
        assertTrue(req.body.readUtf8().contains("\"me@example.com\""))
        assertEquals("0", req.getHeader("Device-Type"))
    }

    @Test fun twoFactorThenSuccess() {
        server.enqueue(MockResponse().setResponseCode(400).setBody(
            """{"error":"invalid_grant","error_description":"Two factor required.","TwoFactorProviders":["0","1"],"TwoFactorProviders2":{"0":null,"1":{"Email":"c***@example.com"}}}"""))
        val tf = api.login("me@example.com", "hash") as TokenResult.TwoFactor
        assertEquals(listOf(0, 1), tf.providers)
        assertEquals("c***@example.com", tf.emailHint)
        val first = server.takeRequest().body.readUtf8()
        assertTrue(first.contains("grant_type=password")); assertTrue(first.contains("client_id=mobile"))

        server.enqueue(MockResponse().setBody(
            """{"access_token":"AT","expires_in":7200,"refresh_token":"RT","Key":"2.a|b|c","Kdf":0,"KdfIterations":600000,"TwoFactorToken":"REMEMBER"}"""))
        val ok = api.login("me@example.com", "hash", 0, "123456", remember = true) as TokenResult.Success
        assertEquals("AT", ok.accessToken); assertEquals("RT", ok.refreshToken); assertEquals("2.a|b|c", ok.protectedUserKey)
        assertEquals("REMEMBER", ok.rememberToken); assertEquals(600000, ok.kdf!!.iterations)
        val second = server.takeRequest().body.readUtf8()
        assertTrue(second.contains("twoFactorToken=123456")); assertTrue(second.contains("twoFactorRemember=1"))
    }

    @Test fun wrongPasswordMessage() {
        server.enqueue(MockResponse().setResponseCode(400).setBody(
            """{"error":"invalid_grant","error_description":"invalid_username_or_password","ErrorModel":{"Message":"Username or password is incorrect. Try again","Object":"error"}}"""))
        val f = api.login("me@example.com", "hash") as TokenResult.Failure
        assertEquals("Username or password is incorrect. Try again", f.message)
    }

    @Test fun syncSendsBearer() {
        server.enqueue(MockResponse().setBody("""{"profile":{},"ciphers":[]}"""))
        api.sync("AT")
        val r = server.takeRequest()
        assertEquals("Bearer AT", r.getHeader("Authorization")); assertEquals("/api/sync?excludeDomains=true", r.path)
    }
}
