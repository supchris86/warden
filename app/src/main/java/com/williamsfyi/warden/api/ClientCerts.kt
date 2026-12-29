/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. GPL-3.0-or-later.
 */
package com.williamsfyi.warden.api

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.security.KeyChain
import android.util.Base64
import com.williamsfyi.warden.store.SecureStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyStore
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.text.DateFormat
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager
import kotlin.coroutines.resume

/**
 * Client certificates (mutual TLS) for self-hosted servers that ask for one, such as a Vaultwarden behind a reverse
 * proxy with client authentication turned on.
 *
 * Each server address can have one certificate, either:
 *  - a PKCS #12 file (.p12 or .pfx) imported into Warden. The file and its password are sealed with the phone's
 *    Keystore, like the vault, and never leave the phone; or
 *  - one installed in Android's own certificate store (Settings, Security, Encryption & credentials). Warden only
 *    remembers its name; Android asks you once to let Warden use it.
 *
 * Every connection Warden makes to that server (sign-in, sync, attachments, icons, live updates, sign-in approvals)
 * offers the certificate when the server asks. Other sites never see it.
 */
object ClientCerts {
    enum class Kind { FILE, SYSTEM }

    data class Choice(val host: String, val kind: Kind, val alias: String, val subject: String, val expires: Long?) {
        val label: String get() = buildString {
            append(subject)
            expires?.let { append(" · expires ").append(DateFormat.getDateInstance(DateFormat.MEDIUM).format(java.util.Date(it))) }
        }
        val where: String get() = if (kind == Kind.FILE) "Imported into Warden" else "From Android's certificate store"
    }

    class CertException(message: String) : Exception(message)

    private lateinit var app: Context
    private lateinit var prefs: SharedPreferences
    private lateinit var store: SecureStore
    private val loaded = ConcurrentHashMap<String, Pair<PrivateKey, Array<X509Certificate>>>()

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        prefs = app.getSharedPreferences("client-certs", Context.MODE_PRIVATE)
        store = SecureStore(app, SecureStore.SHARED_PREFIX + "mtls-")
    }

    /** "https://vault.example.com:8443/x" or "vault.example.com" -> "vault.example.com". */
    fun hostOf(server: String): String? = runCatching {
        val s = if ("://" in server) server else "https://$server"
        Uri.parse(s.trim()).host?.lowercase()?.trimEnd('.')
    }.getOrNull()?.takeIf { it.isNotEmpty() }

    fun forServer(server: String?): Choice? = server?.let(::hostOf)?.let(::forHost)

    fun forHost(host: String): Choice? {
        if (!::prefs.isInitialized) return null
        val o = prefs.getString(host.lowercase(), null)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
        return Choice(host.lowercase(), if (o.optString("kind") == "system") Kind.SYSTEM else Kind.FILE, o.optString("alias"),
            o.optString("subject"), o.optLong("expires", 0).takeIf { it > 0 })
    }

    /** Reads a .p12/.pfx file, checks the password and that it holds a private key, then keeps it for [server]. */
    suspend fun importFile(server: String, bytes: ByteArray, password: CharArray): Choice = withContext(Dispatchers.IO) {
        val host = hostOf(server) ?: throw CertException("Enter the server's address first")
        val (key, chain) = readP12(bytes, password)
        store.write(fileName(host), JSONObject()
            .put("p12", Base64.encodeToString(bytes, Base64.NO_WRAP))
            .put("password", String(password)).toString().toByteArray())
        val leaf = chain.first()
        save(Choice(host, Kind.FILE, "file", subjectOf(leaf), leaf.notAfter.time))
        loaded[host] = key to chain
        forHost(host)!!
    }

    /**
     * Shows Android's certificate picker (with an "Install" button for a certificate that isn't on the phone yet)
     * and keeps the one chosen for [server]. Null if nothing was chosen.
     */
    suspend fun chooseInstalled(activity: Activity, server: String): Choice? {
        val host = hostOf(server) ?: throw CertException("Enter the server's address first")
        val alias = suspendCancellableCoroutine<String?> { cont ->
            KeyChain.choosePrivateKeyAlias(activity, { a -> if (cont.isActive) cont.resume(a) }, null, null,
                Uri.parse("https://$host"), forHost(host)?.takeIf { it.kind == Kind.SYSTEM }?.alias)
        } ?: return null
        return withContext(Dispatchers.IO) {
            val chain = KeyChain.getCertificateChain(app, alias)?.takeIf { it.isNotEmpty() }
                ?: throw CertException("Android didn't let Warden use that certificate")
            val key = KeyChain.getPrivateKey(app, alias) ?: throw CertException("Android didn't let Warden use that certificate's key")
            store.delete(fileName(host))
            save(Choice(host, Kind.SYSTEM, alias, subjectOf(chain.first()), chain.first().notAfter.time))
            loaded[host] = key to chain
            forHost(host)
        }
    }

    fun remove(server: String) {
        val host = hostOf(server) ?: return
        prefs.edit().remove(host).apply()
        store.delete(fileName(host))
        loaded.remove(host)
    }

    /** Lets [builder] answer a server's request for a client certificate. */
    fun apply(builder: OkHttpClient.Builder): OkHttpClient.Builder = builder.sslSocketFactory(context.socketFactory, trust)

    private val trust: X509TrustManager by lazy {
        TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(null as KeyStore?) }
            .trustManagers.filterIsInstance<X509TrustManager>().first()
    }

    private val context: SSLContext by lazy { SSLContext.getInstance("TLS").apply { init(arrayOf(KeyManager), arrayOf(trust), null) } }

    /** Picks the certificate kept for the server on the other end of the connection, if there is one. */
    private object KeyManager : X509ExtendedKeyManager() {
        override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?): String? =
            pick(keyType, peerHost(socket))

        override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?): String? =
            pick(keyType, engine?.peerHost)

        override fun getCertificateChain(alias: String?): Array<X509Certificate>? = alias?.let { entry(it)?.second }
        override fun getPrivateKey(alias: String?): PrivateKey? = alias?.let { entry(it)?.first }
        override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null
        override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null
        override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String? = null

        private fun peerHost(socket: Socket?): String? =
            (socket as? SSLSocket)?.handshakeSession?.peerHost ?: (socket?.remoteSocketAddress as? InetSocketAddress)?.hostString

        /** The host is the alias. A key of the wrong type (an EC key when the server only takes RSA) isn't offered. */
        private fun pick(keyType: Array<out String>?, host: String?): String? {
            val h = host?.lowercase()?.trimEnd('.') ?: return null
            val (key, _) = entry(h) ?: return null
            if (keyType != null && keyType.isNotEmpty() && keyType.none { typeMatches(it, key.algorithm) }) return null
            return h
        }
    }

    internal fun typeMatches(wanted: String, algorithm: String): Boolean {
        val w = wanted.uppercase(); val a = algorithm.uppercase()
        return w == a || (a == "EC" && (w == "ECDSA" || w.startsWith("EC_"))) || (a == "RSA" && w.startsWith("RSA"))
    }

    private fun entry(host: String): Pair<PrivateKey, Array<X509Certificate>>? {
        loaded[host]?.let { return it }
        val c = forHost(host) ?: return null
        val e = runCatching {
            when (c.kind) {
                Kind.FILE -> {
                    val o = JSONObject(String(store.read(fileName(host)) ?: return null))
                    readP12(Base64.decode(o.getString("p12"), Base64.NO_WRAP), o.getString("password").toCharArray())
                }
                // Blocking calls; TLS handshakes never run on the main thread.
                Kind.SYSTEM -> {
                    val key = KeyChain.getPrivateKey(app, c.alias) ?: return null
                    key to (KeyChain.getCertificateChain(app, c.alias) ?: return null)
                }
            }
        }.getOrNull() ?: return null
        loaded[host] = e
        return e
    }

    internal fun readP12(bytes: ByteArray, password: CharArray): Pair<PrivateKey, Array<X509Certificate>> {
        val ks = KeyStore.getInstance("PKCS12")
        try { ks.load(ByteArrayInputStream(bytes), password) } catch (e: Exception) {
            throw CertException(if (e.cause is javax.crypto.BadPaddingException || e.message?.contains("password", true) == true ||
                e is java.io.IOException && e.cause is java.security.UnrecoverableKeyException) "That password doesn't open the certificate file"
                else "That isn't a certificate file Warden can read (it needs a .p12 or .pfx file)")
        }
        val alias = ks.aliases().toList().firstOrNull { ks.isKeyEntry(it) }
            ?: throw CertException("That file has no private key in it. Export the certificate together with its key.")
        val key = runCatching { ks.getKey(alias, password) as? PrivateKey }.getOrNull()
            ?: throw CertException("That password doesn't open the certificate's key")
        val chain = ks.getCertificateChain(alias)?.filterIsInstance<X509Certificate>()?.toTypedArray()
        if (chain.isNullOrEmpty()) throw CertException("That file has a key but no certificate")
        return key to chain
    }

    internal fun subjectOf(cert: X509Certificate): String {
        val dn = cert.subjectX500Principal.name
        return Regex("(?:^|,)CN=([^,]+)").find(dn)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() } ?: dn.ifEmpty { "Certificate" }
    }

    private fun save(c: Choice) {
        prefs.edit().putString(c.host, JSONObject().put("kind", if (c.kind == Kind.SYSTEM) "system" else "file")
            .put("alias", c.alias).put("subject", c.subject).put("expires", c.expires ?: 0).toString()).apply()
    }

    private fun fileName(host: String) = host.replace(Regex("[^a-z0-9.-]"), "_")

    /** True when a failed connection looks like the server wanted a client certificate it didn't get. */
    fun looksRequired(text: String?): Boolean {
        val t = text?.lowercase() ?: return false
        return "certificate_required" in t || "certificate required" in t || "no required ssl certificate" in t ||
            "bad_certificate" in t || "bad certificate" in t || "ssl certificate error" in t
    }
}
