/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.williamsfyi.warden.api.VaultwardenApi
import com.williamsfyi.warden.api.VaultwardenApi.TokenResult
import com.williamsfyi.warden.crypto.WardenCrypto
import com.williamsfyi.warden.store.SecureStore
import com.williamsfyi.warden.store.Session
import com.williamsfyi.warden.vault.Keyring
import com.williamsfyi.warden.vault.Vault
import com.williamsfyi.warden.vault.VaultReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

/** What the app shows. */
sealed class Screen {
    data object Loading : Screen()
    data class SignIn(val server: String, val email: String, val busy: Boolean = false, val error: String? = null) : Screen()
    data class TwoFactor(val providers: List<Int>, val emailHint: String?, val busy: Boolean = false, val error: String? = null, val codeSent: Boolean = false) : Screen()
    data class Locked(val email: String, val server: String, val busy: Boolean = false, val error: String? = null) : Screen()
    data class Unlocked(val vault: Vault, val syncing: Boolean = false, val lastSync: Long = 0, val notice: String? = null) : Screen()
}

/**
 * Warden's one source of truth: the session, the keys while unlocked, and the screen. The decrypted keys live only
 * in memory and are wiped when the vault locks (by hand, after the auto-lock time, or when signing out).
 */
class Warden(private val context: Context) {
    private val store = SecureStore(context)
    private val prefs = context.getSharedPreferences("warden", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val main = Handler(Looper.getMainLooper())

    private val _screen = MutableStateFlow<Screen>(Screen.Loading)
    val screen: StateFlow<Screen> = _screen

    private var session: Session? = null
    private var keys: Keyring? = null
    private var syncJob: Job? = null

    // Kept only between the password step and the 2-step step of a sign-in.
    private var pending: Pending? = null
    private class Pending(val server: String, val email: String, val kdf: WardenCrypto.KdfParams, val masterKey: ByteArray, val hash: String)

    val appVersion: String = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "0"

    /** Minutes in the background before the vault locks; 0 = straight away, -1 = only when Warden closes. */
    var lockMinutes: Int
        get() = prefs.getInt("lockMinutes", 5)
        set(v) { prefs.edit().putInt("lockMinutes", v).apply() }

    var clearClipboardSeconds: Int
        get() = prefs.getInt("clipSeconds", 60)
        set(v) { prefs.edit().putInt("clipSeconds", v).apply() }

    init {
        session = store.read(SESSION)?.let { runCatching { Session.fromJson(JSONObject(String(it))) }.getOrNull() }
        _screen.value = session?.let { s ->
            if (s.protectedUserKey != null) Screen.Locked(s.email, s.serverUrl) else Screen.SignIn(s.serverUrl, s.email)
        } ?: Screen.SignIn(prefs.getString("lastServer", "") ?: "", prefs.getString("lastEmail", "") ?: "")
    }

    private fun api(server: String, deviceId: String) =
        VaultwardenApi(server, deviceId, "Warden on ${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}", appVersion)

    private fun deviceId(): String = prefs.getString("deviceId", null) ?: UUID.randomUUID().toString().also { prefs.edit().putString("deviceId", it).apply() }

    // ----- signing in -----

    fun signIn(server: String, email: String, password: String) {
        val cur = _screen.value as? Screen.SignIn ?: return
        if (cur.busy) return
        val url = try { VaultwardenApi.normaliseServer(server) } catch (e: IllegalArgumentException) {
            _screen.value = cur.copy(server = server, email = email, error = e.message); return
        }
        if (email.isBlank() || password.isEmpty()) { _screen.value = cur.copy(server = server, email = email, error = "Enter your email and master password"); return }
        _screen.value = cur.copy(server = url, email = email.trim(), busy = true, error = null)
        prefs.edit().putString("lastServer", url).putString("lastEmail", email.trim()).apply()
        scope.launch {
            try {
                val api = api(url, deviceId())
                val kdf = withContext(Dispatchers.IO) { api.prelogin(email) }
                val masterKey = withContext(Dispatchers.Default) { WardenCrypto.masterKey(password, email, kdf) }
                val hash = WardenCrypto.masterPasswordHash(masterKey, password)
                pending = Pending(url, email.trim().lowercase(), kdf, masterKey, hash)
                // A device remembered at the last 2-step sign-in skips the code.
                val remember = session?.takeIf { it.serverUrl == url && it.email == email.trim().lowercase() }?.rememberToken
                val result = withContext(Dispatchers.IO) {
                    if (remember != null) api.login(email, hash, 5, remember).let { if (it is TokenResult.Failure) api.login(email, hash) else it }
                    else api.login(email, hash)
                }
                handleToken(result)
            } catch (e: Exception) {
                pending?.masterKey?.fill(0); pending = null
                _screen.value = Screen.SignIn(url, email.trim(), error = friendly(e))
            }
        }
    }

    fun sendEmailCode() {
        val p = pending ?: return
        val cur = _screen.value as? Screen.TwoFactor ?: return
        _screen.value = cur.copy(busy = true, error = null)
        scope.launch {
            try {
                withContext(Dispatchers.IO) { api(p.server, deviceId()).sendEmailCode(p.email, p.hash) }
                _screen.value = cur.copy(busy = false, codeSent = true)
            } catch (e: Exception) { _screen.value = cur.copy(busy = false, error = friendly(e)) }
        }
    }

    fun submitTwoFactor(provider: Int, code: String, remember: Boolean) {
        val p = pending ?: return
        val cur = _screen.value as? Screen.TwoFactor ?: return
        val clean = code.replace(" ", "").trim()
        if (clean.isEmpty()) { _screen.value = cur.copy(error = "Enter the code"); return }
        _screen.value = cur.copy(busy = true, error = null)
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { api(p.server, deviceId()).login(p.email, p.hash, provider, clean, remember) }
                if (result is TokenResult.Failure) { _screen.value = cur.copy(busy = false, error = result.message); return@launch }
                handleToken(result)
            } catch (e: Exception) { _screen.value = cur.copy(busy = false, error = friendly(e)) }
        }
    }

    fun cancelSignIn() {
        val p = pending
        pending?.masterKey?.fill(0); pending = null
        _screen.value = Screen.SignIn(p?.server ?: prefs.getString("lastServer", "") ?: "", p?.email ?: prefs.getString("lastEmail", "") ?: "")
    }

    private suspend fun handleToken(result: TokenResult) {
        val p = pending ?: return
        when (result) {
            is TokenResult.TwoFactor -> _screen.value = Screen.TwoFactor(result.providers, result.emailHint)
            is TokenResult.Failure -> { p.masterKey.fill(0); pending = null; _screen.value = Screen.SignIn(p.server, p.email, error = result.message) }
            is TokenResult.Success -> {
                val api = api(p.server, deviceId())
                val syncText = withContext(Dispatchers.IO) { api.sync(result.accessToken) }
                val sync = VaultReader.parse(syncText)
                val protected = result.protectedUserKey ?: VaultReader.protectedUserKey(sync)
                    ?: throw IllegalStateException("The server didn't send this account's key")
                val userKey = withContext(Dispatchers.Default) {
                    val stretched = WardenCrypto.stretch(p.masterKey)
                    try { WardenCrypto.SymmetricKey.of(WardenCrypto.decrypt(WardenCrypto.EncString.parse(protected), stretched)) } finally { stretched.wipe() }
                }
                val s = Session(p.server, p.email, deviceId(), result.accessToken, result.refreshToken,
                    System.currentTimeMillis() + result.expiresIn * 1000, result.kdf ?: p.kdf, protected,
                    result.rememberToken ?: session?.takeIf { it.email == p.email && it.serverUrl == p.server }?.rememberToken)
                saveSession(s)
                store.write(SYNC, syncText.toByteArray())
                p.masterKey.fill(0); pending = null
                openVault(userKey, sync, System.currentTimeMillis())
            }
        }
    }

    // ----- unlocking -----

    fun unlock(password: String) {
        val s = session ?: return
        val cur = _screen.value as? Screen.Locked ?: return
        if (cur.busy || password.isEmpty()) return
        _screen.value = cur.copy(busy = true, error = null)
        scope.launch {
            val userKey = withContext(Dispatchers.Default) {
                runCatching {
                    val mk = WardenCrypto.masterKey(password, s.email, s.kdf)
                    val stretched = WardenCrypto.stretch(mk); mk.fill(0)
                    try { WardenCrypto.SymmetricKey.of(WardenCrypto.decrypt(WardenCrypto.EncString.parse(s.protectedUserKey!!), stretched)) } finally { stretched.wipe() }
                }.getOrNull()
            }
            if (userKey == null) { _screen.value = cur.copy(busy = false, error = "Wrong master password"); return@launch }
            val cached = store.read(SYNC)?.let { runCatching { VaultReader.parse(String(it)) }.getOrNull() }
            if (cached != null) openVault(userKey, cached, prefs.getLong("lastSync", 0)) else openVault(userKey, JSONObject(), 0)
            sync()
        }
    }

    private suspend fun openVault(userKey: WardenCrypto.SymmetricKey, sync: JSONObject, syncedAt: Long) {
        val vault = withContext(Dispatchers.Default) {
            val k = VaultReader.keyring(sync, userKey)
            keys?.takeIf { it !== k }?.wipe()
            keys = k
            VaultReader.vault(sync, k)
        }
        if (syncedAt > 0) prefs.edit().putLong("lastSync", syncedAt).apply()
        _screen.value = Screen.Unlocked(vault, lastSync = syncedAt)
    }

    /** Fetches the vault again (pull to refresh, after unlocking, and from Settings). */
    fun sync() {
        val s = session ?: return
        val cur = _screen.value as? Screen.Unlocked ?: return
        if (syncJob?.isActive == true) return
        _screen.value = cur.copy(syncing = true, notice = null)
        syncJob = scope.launch {
            try {
                val token = withContext(Dispatchers.IO) { accessToken(s) }
                if (token == null) { signOutToSignIn("Your sign-in expired. Sign in again."); return@launch }
                val text = withContext(Dispatchers.IO) { api(s.serverUrl, s.deviceId).sync(token) }
                val sync = VaultReader.parse(text)
                val k = keys ?: return@launch
                val newProtected = VaultReader.protectedUserKey(sync)
                if (newProtected != null && newProtected != session?.protectedUserKey) {
                    // The account key changed (a new master password elsewhere): this one can't open it any more.
                    val ok = runCatching { WardenCrypto.decrypt(WardenCrypto.EncString.parse(newProtected), k.user) }.isSuccess
                    if (!ok) { signOutToSignIn("Your master password changed. Sign in again."); return@launch }
                }
                store.write(SYNC, text.toByteArray())
                openVault(k.user, sync, System.currentTimeMillis())
            } catch (e: Exception) {
                (_screen.value as? Screen.Unlocked)?.let { _screen.value = it.copy(syncing = false, notice = "Offline: showing your saved copy (${friendly(e)})") }
            }
        }
    }

    /** A valid access token, refreshing it when it's about to expire; null when the sign-in has ended. */
    private fun accessToken(s: Session): String? {
        if (s.accessToken != null && s.accessExpiresAt - 60_000 > System.currentTimeMillis()) return s.accessToken
        val rt = s.refreshToken ?: return null
        return when (val r = api(s.serverUrl, s.deviceId).refresh(rt)) {
            is TokenResult.Success -> {
                saveSession(s.copy(accessToken = r.accessToken, refreshToken = r.refreshToken ?: rt, accessExpiresAt = System.currentTimeMillis() + r.expiresIn * 1000))
                r.accessToken
            }
            is TokenResult.Failure -> if (r.status in 400..401) null else throw VaultwardenApi.ApiException(r.message, r.status)
            else -> null
        }
    }

    /** Checks the master password again (items marked "ask for master password"). */
    suspend fun checkPassword(password: String): Boolean {
        val s = session ?: return false
        if (password.isEmpty()) return false
        return withContext(Dispatchers.Default) {
            runCatching {
                val mk = WardenCrypto.masterKey(password, s.email, s.kdf)
                val stretched = WardenCrypto.stretch(mk); mk.fill(0)
                try { WardenCrypto.decrypt(WardenCrypto.EncString.parse(s.protectedUserKey!!), stretched).fill(0) } finally { stretched.wipe() }
            }.isSuccess
        }
    }

    val account: Pair<String, String>? get() = session?.let { it.email to it.serverUrl }

    // ----- locking and signing out -----

    fun lock() {
        val s = session ?: return
        if (_screen.value !is Screen.Unlocked) return
        syncJob?.cancel()
        keys?.wipe(); keys = null
        _screen.value = Screen.Locked(s.email, s.serverUrl)
    }

    fun signOut() {
        syncJob?.cancel()
        keys?.wipe(); keys = null
        val s = session
        store.clear()
        session = null
        _screen.value = Screen.SignIn(s?.serverUrl ?: "", s?.email ?: "")
    }

    private fun signOutToSignIn(message: String) {
        val s = session
        keys?.wipe(); keys = null
        store.delete(SYNC)
        session = s?.copy(accessToken = null, refreshToken = null, protectedUserKey = null)?.also(::saveSession)
        _screen.value = Screen.SignIn(s?.serverUrl ?: "", s?.email ?: "", error = message)
    }

    private fun saveSession(s: Session) {
        session = s
        store.write(SESSION, s.toJson().toString().toByteArray())
    }

    // ----- auto-lock -----

    private val lockRunnable = Runnable { lock() }

    fun onBackground() {
        val m = lockMinutes
        when {
            m == 0 -> lock()
            m > 0 -> main.postDelayed(lockRunnable, m * 60_000L)
        }
    }

    fun onForeground() { main.removeCallbacks(lockRunnable) }

    private fun friendly(e: Exception): String = when (e) {
        is VaultwardenApi.ApiException -> e.message ?: "The server couldn't be reached"
        is WardenCrypto.CryptoException -> "Couldn't decrypt your vault: ${e.message}"
        is IllegalArgumentException -> e.message ?: "Something isn't right"
        else -> e.message ?: e.javaClass.simpleName
    }

    companion object {
        private const val SESSION = "session"
        private const val SYNC = "vault"
    }
}
