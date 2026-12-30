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
import com.williamsfyi.warden.vault.ItemDraft
import com.williamsfyi.warden.vault.Keyring
import com.williamsfyi.warden.vault.VaultItem
import com.williamsfyi.warden.vault.VaultWriter
import com.williamsfyi.warden.vault.str
import com.williamsfyi.warden.vault.Vault
import com.williamsfyi.warden.vault.VaultReader
import com.williamsfyi.warden.vault.Outbox
import com.williamsfyi.warden.vault.Travel
import com.williamsfyi.warden.vault.BreachWatch
import com.williamsfyi.warden.backup.Backups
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
    /** [cancelTo]: adding another account; Cancel goes back to this account's id. */
    data class SignIn(val server: String, val email: String, val busy: Boolean = false, val error: String? = null, val cancelTo: String? = null) : Screen()
    data class TwoFactor(val providers: List<Int>, val emailHint: String?, val busy: Boolean = false, val error: String? = null, val codeSent: Boolean = false) : Screen()
    data class Locked(val email: String, val server: String, val busy: Boolean = false, val error: String? = null) : Screen()
    /** [pending]: changes made offline, waiting to reach the server. [travel]: travel mode is on. */
    data class Unlocked(val vault: Vault, val syncing: Boolean = false, val lastSync: Long = 0, val notice: String? = null,
                        val pending: Int = 0, val travel: Boolean = false) : Screen()
}

/** An account on this phone (Warden keeps several and opens one at a time). */
data class AccountInfo(val id: String, val email: String, val server: String, val active: Boolean)

/**
 * Warden's one source of truth: the session, the keys while unlocked, and the screen. The decrypted keys live only
 * in memory and are wiped when the vault locks (by hand, after the auto-lock time, or when signing out).
 */
class Warden(private val context: Context) {
    private val prefs = context.getSharedPreferences("warden", Context.MODE_PRIVATE)
    private val baseStore = SecureStore(context)

    // ----- accounts -----
    // Each account has its own sealed files (session, vault copy, PIN, generator history…) and biometric key. The first
    // account's files have no prefix (as before accounts existed); later ones start with "acct-<id>-".

    private var accountId: String = prefs.getString("activeAccount", "") ?: ""
    private fun prefixOf(id: String) = if (id.isEmpty()) "" else "${SecureStore.ACCOUNT_PREFIX}$id-"
    private var store = baseStore.forAccount(prefixOf(accountId))
    /** A setting that belongs to the open account. */
    private fun mine(name: String) = prefixOf(accountId) + name

    // For the features that keep their own settings and sealed files per account (backups, travel mode…).
    internal val accountStore: SecureStore get() = store
    internal val settings: android.content.SharedPreferences get() = prefs
    internal fun setting(name: String) = mine(name)
    internal val appContext: Context get() = context
    /** Seals a short text with the open account's key (pending password changes). Null while locked. */
    internal fun sealForAccount(text: String): String? = keys?.user?.let { WardenCrypto.encryptString(text, it) }
    internal fun openForAccount(sealed: String): String? = keys?.user?.let { k -> runCatching { WardenCrypto.decryptString(sealed, k) }.getOrNull() }

    // ----- travel mode -----

    /** Turns travel mode on: what [s] doesn't keep leaves this phone now (and stays off it at every sync). */
    suspend fun startTravel(s: Travel.Settings) {
        val on = s.copy(on = true)
        Travel.save(this, on)
        applyChange { Travel.apply(it, on) }
    }

    /** Turns travel mode off (the master password, never the PIN or a fingerprint), then syncs everything back. */
    suspend fun endTravel(password: String): Boolean {
        if (!checkPassword(password)) return false
        Travel.save(this, Travel.read(this).copy(on = false))
        (_screen.value as? Screen.Unlocked)?.let { _screen.value = it.copy(travel = false) }
        sync()
        return true
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val main = Handler(Looper.getMainLooper())

    private val _screen = MutableStateFlow<Screen>(Screen.Loading)
    val screen: StateFlow<Screen> = _screen

    private var session: Session? = null
    private var keys: Keyring? = null
    /** The sync answer (still encrypted) the open vault was read from; edits start from its items. */
    private var rawSync: JSONObject? = null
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

    /** The server's Tailscale IP typed in under Advanced (for phones whose DNS can't find a *.ts.net name). */
    var serverIp: String
        get() = prefs.getString("serverIp", "") ?: ""
        set(v) {
            // "100.67.210.83:8443" or "http://100.67.210.83/" still means the IP.
            var ip = v.trim().substringAfter("://").substringBefore('/')
            if (ip.count { it == ':' } == 1) ip = ip.substringBefore(':')
            ip = ip.removePrefix("[").substringBefore("]")
            prefs.edit().putString("serverIp", ip).apply(); applyServerIp()
        }

    private fun applyServerIp() {
        val ip = serverIp
        val host = runCatching { java.net.URI(prefs.getString("lastServer", "") ?: "").host }.getOrNull()
        com.williamsfyi.warden.api.TailscaleDns.overrides =
            if (ip.isNotEmpty() && !host.isNullOrEmpty() && ip.matches(Regex("[0-9a-fA-F:.]+"))) mapOf(host.lowercase() to ip) else emptyMap()
    }

    init {
        applyServerIp()
        Biometric.slot = prefixOf(accountId)
        session = readSession()
        // Warden before accounts: list the one that's signed in.
        if (readAccounts().isEmpty()) session?.let { writeAccounts(listOf(AccountInfo(accountId, it.email, it.serverUrl, true))) }
        _screen.value = screenForSession()
        refreshExchange()
    }

    /** Keeps Android's list of Warden accounts other apps can import from up to date (Credential Exchange). */
    private fun refreshExchange() { scope.launch { runCatching { com.williamsfyi.warden.exchange.Exchange.register(context, this@Warden) } } }

    private fun readSession() = store.read(SESSION)?.let { runCatching { Session.fromJson(JSONObject(String(it))) }.getOrNull() }

    private fun screenForSession(cancelTo: String? = null): Screen = session?.let { s ->
        if (s.protectedUserKey != null) Screen.Locked(s.email, s.serverUrl) else Screen.SignIn(s.serverUrl, s.email)
    } ?: Screen.SignIn(if (cancelTo != null) "" else prefs.getString("lastServer", "") ?: "", if (cancelTo != null) "" else prefs.getString("lastEmail", "") ?: "", cancelTo = cancelTo)

    private fun readAccounts(): List<AccountInfo> = runCatching {
        val a = org.json.JSONArray(prefs.getString("accounts", "[]"))
        (0 until a.length()).map { a.getJSONObject(it).let { o -> AccountInfo(o.getString("id"), o.getString("email"), o.getString("server"), o.getString("id") == accountId) } }
    }.getOrDefault(emptyList())

    private fun writeAccounts(list: List<AccountInfo>) {
        prefs.edit().putString("accounts", org.json.JSONArray().also { a -> list.forEach { a.put(JSONObject().put("id", it.id).put("email", it.email).put("server", it.server)) } }.toString()).apply()
    }

    /** The accounts on this phone, the open one marked. */
    fun accounts(): List<AccountInfo> = readAccounts().map { it.copy(active = it.id == accountId) }

    private fun activate(id: String) {
        accountId = id
        prefs.edit().putString("activeAccount", id).apply()
        store = baseStore.forAccount(prefixOf(id))
        pin = PinUnlock(store)
        Biometric.slot = prefixOf(id)
        session = readSession()
    }

    /** Closes the open vault without changing the screen (switching accounts). */
    private fun closeVault() {
        syncJob?.cancel()
        keys?.wipe(); keys = null; rawSync = null
        clearAttachments()
        pending?.masterKey?.fill(0); pending = null
    }

    /** Opens another account on this phone: its vault is locked until you unlock it. */
    fun switchAccount(id: String) {
        if (id == accountId || readAccounts().none { it.id == id }) return
        closeVault()
        activate(id)
        _screen.value = screenForSession()
    }

    /** Starts signing in to another account; the open one is locked and stays on the phone. */
    fun addAccount() {
        val from = accountId
        closeVault()
        activate(UUID.randomUUID().toString().replace("-", "").take(8))
        _screen.value = screenForSession(cancelTo = from)
    }

    /** Back from adding an account, to the one that was open. */
    fun cancelAddAccount() {
        val to = (_screen.value as? Screen.SignIn)?.cancelTo ?: return
        store.clear()
        activate(to)
        _screen.value = screenForSession()
    }

    private fun rememberAccount(s: Session) {
        val others = readAccounts().filter { it.id != accountId }
        writeAccounts(others + AccountInfo(accountId, s.email, s.serverUrl, true))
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
        readAccounts().find { it.id != accountId && it.server == url && it.email.equals(email.trim(), ignoreCase = true) }?.let {
            _screen.value = cur.copy(server = server, email = email, error = "This account is already on Warden. Switch to it from the account menu."); return
        }
        _screen.value = cur.copy(server = url, email = email.trim(), busy = true, error = null)
        prefs.edit().putString("lastServer", url).putString("lastEmail", email.trim()).apply()
        applyServerIp()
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
                _screen.value = Screen.SignIn(url, email.trim(), error = friendly(e), cancelTo = cur.cancelTo)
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
        val back = readAccounts().filter { it.id != accountId }.firstOrNull()?.id?.takeIf { session == null }
        _screen.value = Screen.SignIn(p?.server ?: prefs.getString("lastServer", "") ?: "", p?.email ?: prefs.getString("lastEmail", "") ?: "", cancelTo = back)
    }

    private suspend fun handleToken(result: TokenResult) {
        val p = pending ?: return
        when (result) {
            is TokenResult.TwoFactor -> _screen.value = Screen.TwoFactor(result.providers, result.emailHint)
            is TokenResult.Failure -> {
                p.masterKey.fill(0); pending = null
                val back = readAccounts().filter { it.id != accountId }.firstOrNull()?.id?.takeIf { session == null }
                _screen.value = Screen.SignIn(p.server, p.email, error = result.message, cancelTo = back)
            }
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
                rememberAccount(s)
                refreshExchange()
                Travel.filter(this, sync)
                store.write(SYNC, sync.toString().toByteArray())
                p.masterKey.fill(0); pending = null
                openVault(userKey, sync, System.currentTimeMillis())
                afterSync()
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
            lastUnlockMethod = "password"
            if (cached != null) openVault(userKey, cached, prefs.getLong(mine("lastSync"), 0)) else openVault(userKey, JSONObject(), 0)
            sync()
        }
    }

    private suspend fun openVault(userKey: WardenCrypto.SymmetricKey, sync: JSONObject, syncedAt: Long) {
        val vault = withContext(Dispatchers.Default) {
            val k = VaultReader.keyring(sync, userKey)
            // The old keyring shares the account key with the new one: wipe only what isn't carried over.
            keys?.takeIf { it !== k }?.let { old -> old.orgs.values.forEach { it.wipe() }; if (old.user !== k.user) old.user.wipe() }
            keys = k
            rawSync = sync
            VaultReader.vault(sync, k)
        }
        if (syncedAt > 0) prefs.edit().putLong(mine("lastSync"), syncedAt).apply()
        _screen.value = Screen.Unlocked(vault, lastSync = syncedAt, pending = readOutbox().size, travel = Travel.isOn(this))
        // Keep the copy that answers sign-in requests while locked up to date (the key changes if you rotate it).
        if (approveWhileLocked) keys?.user?.let { k -> val b = k.toBytes(); store.write(APPROVAL_KEY, b); b.fill(0) }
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
                // Changes made offline go first, in order; the fresh copy below then already has them.
                val flushed = flushOutbox(s, token)
                if (!flushed) {
                    (_screen.value as? Screen.Unlocked)?.let { _screen.value = it.copy(syncing = false, pending = readOutbox().size,
                        notice = "Offline: your changes are saved on this phone and go to the server when it's back") }
                    return@launch
                }
                val text = withContext(Dispatchers.IO) { api(s.serverUrl, s.deviceId).sync(token) }
                val sync = VaultReader.parse(text)
                val k = keys ?: return@launch
                val newProtected = VaultReader.protectedUserKey(sync)
                if (newProtected != null && newProtected != session?.protectedUserKey) {
                    // The account key changed (a new master password elsewhere): this one can't open it any more.
                    val ok = runCatching { WardenCrypto.decrypt(WardenCrypto.EncString.parse(newProtected), k.user) }.isSuccess
                    if (!ok) { signOutToSignIn("Your master password changed. Sign in again."); return@launch }
                }
                Travel.filter(this@Warden, sync)
                store.write(SYNC, sync.toString().toByteArray())
                openVault(k.user, sync, System.currentTimeMillis())
                outboxProblems?.let { msg -> (_screen.value as? Screen.Unlocked)?.let { _screen.value = it.copy(notice = msg) }; outboxProblems = null }
                afterSync()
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

    // ----- adding, editing and deleting -----

    /** True while the vault is open (the autofill and passkey services check this). */
    val isUnlocked: Boolean get() = keys != null && _screen.value is Screen.Unlocked

    /** The open vault, or null when locked. */
    val vault: Vault? get() = (_screen.value as? Screen.Unlocked)?.vault

    private suspend fun <T> online(block: (VaultwardenApi, String) -> T): T {
        val s = session ?: throw IllegalStateException("Not signed in")
        return withContext(Dispatchers.IO) {
            val token = accessToken(s) ?: throw VaultwardenApi.ApiException("Your sign-in expired. Lock Warden and sign in again.", 401)
            block(api(s.serverUrl, s.deviceId), token)
        }
    }

    private fun rawCipher(id: String): JSONObject? {
        val a = rawSync?.optJSONArray("ciphers") ?: return null
        for (i in 0 until a.length()) a.optJSONObject(i)?.let { if (it.optString("id") == id) return it }
        return null
    }

    /** Saves the editor's draft (a new item, or changes to one) and returns the item's id. */
    suspend fun saveItem(draft: ItemDraft): String = saveRequest(draft.id) { raw, key, previous -> VaultWriter.request(draft, raw, key, previous) }

    /** Saves a request built from the item as the server sent it (used by the editor and by passkeys). */
    suspend fun saveRequest(id: String?, build: (JSONObject?, WardenCrypto.SymmetricKey, VaultItem?) -> JSONObject): String {
        val k = keys ?: throw IllegalStateException("Warden is locked")
        val raw = id?.let { rawCipher(it) ?: throw IllegalStateException("That item isn't in this vault any more") }
        val key = VaultWriter.keyFor(raw, k) ?: throw IllegalStateException("This phone doesn't have the key for that item")
        val previous = id?.let { vault?.item(it) }
        val request = withContext(Dispatchers.Default) { try { build(raw, key, previous) } finally { if (key !== k.user && !k.orgs.values.any { it === key }) key.wipe() } }
        val queued = { localId: String ->
            val isNew = id == null || Outbox.isLocal(id)
            Outbox.Op.Save(localId, isNew, request) to { s: JSONObject -> VaultWriter.replaceCipher(s, Outbox.localCipher(localId, request, raw)) }
        }
        // Something already waiting (or an item that only exists here): this joins the queue, so changes keep their order.
        if (mustQueue(id)) { val (op, local) = queued(id ?: Outbox.newLocalId()); queue(op, local); return op.id }
        val saved = try { VaultReader.parse(online { api, token -> api.saveCipher(token, id, request) }) } catch (e: Exception) {
            if (!isOffline(e)) throw e
            val (op, local) = queued(id ?: Outbox.newLocalId()); queue(op, local); return op.id
        }
        applyChange { VaultWriter.replaceCipher(it, saved) }
        return saved.optString("id")
    }

    // ----- changes made offline (Outbox) -----

    private fun readOutbox(): List<Outbox.Op> = Outbox.read(store.read(OUTBOX)?.let { String(it) })
    private fun writeOutbox(ops: List<Outbox.Op>) { if (ops.isEmpty()) store.delete(OUTBOX) else store.write(OUTBOX, Outbox.write(ops).toByteArray()) }
    /** No answer from the server at all (not "the server said no"). */
    private fun isOffline(e: Throwable) = e is VaultwardenApi.ApiException && e.status == 0
    private fun mustQueue(id: String?) = readOutbox().isNotEmpty() || (id != null && Outbox.isLocal(id))
    private var outboxProblems: String? = null

    private suspend fun queue(op: Outbox.Op, local: (JSONObject) -> JSONObject) {
        withContext(Dispatchers.IO) { writeOutbox(Outbox.add(readOutbox(), op)) }
        applyChange(local)
        // Maybe the server is back already: try straight away (quietly; it stays queued if not).
        main.postDelayed({ sync() }, 1500)
    }

    /**
     * Sends what was saved offline, oldest first. False when the server still can't be reached (the rest stays queued).
     * An edit the server turns down (the item changed elsewhere meanwhile, or was deleted) isn't lost: it's saved as
     * a new item, "… (changed offline)", next to the server's version.
     */
    private suspend fun flushOutbox(s: Session, token: String): Boolean {
        var ops = readOutbox()
        if (ops.isEmpty()) return true
        val api = api(s.serverUrl, s.deviceId)
        val ids = HashMap<String, String>()
        val problems = ArrayList<String>()
        while (ops.isNotEmpty()) {
            val op = ops.first()
            val id = ids[op.id] ?: op.id
            try {
                withContext(Dispatchers.IO) {
                    when (op) {
                        is Outbox.Op.Save -> if (op.isNew || Outbox.isLocal(id)) {
                            ids[op.id] = VaultReader.parse(api.saveCipher(token, null, op.request)).optString("id")
                        } else api.saveCipher(token, id, op.request)
                        is Outbox.Op.Trash -> if (!Outbox.isLocal(id)) api.trashCipher(token, id)
                        is Outbox.Op.Archive -> if (!Outbox.isLocal(id)) api.archiveCipher(token, id, op.archive)
                    }
                }
            } catch (e: Exception) {
                if (isOffline(e)) { writeOutbox(ops); return false }
                val name = vault?.item(op.id)?.name ?: "An item"
                if (op is Outbox.Op.Save) {
                    val copy = runCatching { conflictCopy(op) }.getOrNull()
                    if (copy != null) runCatching { withContext(Dispatchers.IO) { api.saveCipher(token, null, copy) } }
                        .onSuccess { problems.add("“$name” changed on the server meanwhile: your offline version is saved as “$name (changed offline)”.") }
                        .onFailure { problems.add("Couldn't save your offline change to “$name”: ${friendly(it as? Exception ?: Exception(it))}") }
                    else problems.add("Couldn't save your offline change to “$name”.")
                } else problems.add("Couldn't ${if (op is Outbox.Op.Trash) "delete" else "archive"} “$name”: ${friendly(e)}")
            }
            ops = ops.drop(1)
            withContext(Dispatchers.IO) { writeOutbox(ops) }
        }
        outboxProblems = problems.takeIf { it.isNotEmpty() }?.joinToString(" ")
        return true
    }

    /** The offline edit as a new item, renamed so it's easy to tell apart (and to compare and tidy up). */
    private fun conflictCopy(op: Outbox.Op.Save): JSONObject? {
        val k = keys ?: return null
        val raw = rawCipher(op.id) ?: return null
        val item = vault?.item(op.id) ?: return null
        val key = VaultWriter.keyFor(raw, k) ?: return null
        val r = JSONObject(op.request.toString())
        r.remove("lastKnownRevisionDate")
        r.put("name", WardenCrypto.encryptString(item.name + " (changed offline)", key))
        return r
    }

    /** After a sync that reached the server: the breach check and the backup, when they're due. */
    private fun afterSync() {
        scope.launch { runCatching { BreachWatch.maybeCheck(this@Warden) } }
        scope.launch { runCatching { Backups.maybeRun(this@Warden) } }
    }

    init {
        // Back on a network with changes waiting: send them.
        runCatching {
            val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
            cm?.registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: android.net.Network) {
                    main.postDelayed({ if ((_screen.value as? Screen.Unlocked)?.pending ?: 0 > 0) sync() }, 3000)
                }
            })
        }
    }

    /**
     * Brings items from another password manager into the personal vault in one request (Vaultwarden's import), then
     * syncs. Folders are matched by name, so items land in a folder that already has that name.
     */
    suspend fun importItems(items: List<com.williamsfyi.warden.vault.ImportedItem>): Int {
        val k = keys ?: throw IllegalStateException("Warden is locked")
        if (items.isEmpty()) return 0
        val existing = vault?.folders.orEmpty().associate { it.name to it.id }
        val body = withContext(Dispatchers.Default) {
            val names = items.mapNotNull { it.folder }.distinct()
            val folders = org.json.JSONArray()
            names.forEach { n -> folders.put(JSONObject().put("name", WardenCrypto.encryptString(n, k.user)).also { o -> existing[n]?.let { o.put("id", it) } }) }
            val ciphers = org.json.JSONArray()
            val relations = org.json.JSONArray()
            val now = java.time.Instant.now().toString()
            items.forEachIndexed { i, item ->
                val r = VaultWriter.request(item.draft, null, k.user, null)
                if (item.passkeys.isNotEmpty()) r.optJSONObject("login")?.put("fido2Credentials", org.json.JSONArray().also { a ->
                    item.passkeys.forEach { p -> a.put(com.williamsfyi.warden.passkey.WebAuthn.stored(p, k.user, now)) }
                })
                if (item.passwordHistory.isNotEmpty()) r.put("passwordHistory", org.json.JSONArray().also { a ->
                    item.passwordHistory.forEach { a.put(JSONObject().put("password", WardenCrypto.encryptString(it, k.user)).put("lastUsedDate", now)) }
                })
                ciphers.put(r)
                item.folder?.let { relations.put(JSONObject().put("key", i).put("value", names.indexOf(it))) }
            }
            JSONObject().put("ciphers", ciphers).put("folders", folders).put("folderRelationships", relations)
        }
        online { api, token -> api.importCiphers(token, body) }
        sync()
        return items.size
    }

    /** Moves an item to the trash. */
    suspend fun trashItem(id: String) {
        val op = Outbox.Op.Trash(id)
        if (mustQueue(id)) { queue(op) { VaultWriter.removeCipher(it, id) }; return }
        try { online { api, token -> api.trashCipher(token, id) } } catch (e: Exception) {
            if (!isOffline(e)) throw e
            queue(op) { VaultWriter.removeCipher(it, id) }; return
        }
        applyChange { VaultWriter.removeCipher(it, id) }
    }

    suspend fun createFolder(name: String): String {
        val k = keys ?: throw IllegalStateException("Warden is locked")
        val folder = VaultReader.parse(online { api, token -> api.createFolder(token, WardenCrypto.encryptString(name.trim(), k.user)) })
        applyChange { VaultWriter.addFolder(it, folder) }
        return folder.optString("id")
    }

    private suspend fun applyChange(change: (JSONObject) -> JSONObject) {
        val k = keys ?: return
        val sync = change(rawSync ?: JSONObject())
        withContext(Dispatchers.IO) { store.write(SYNC, sync.toString().toByteArray()) }
        val cur = _screen.value as? Screen.Unlocked
        openVault(k.user, sync, prefs.getLong(mine("lastSync"), 0))
        (_screen.value as? Screen.Unlocked)?.let { if (cur != null) _screen.value = it.copy(lastSync = cur.lastSync) }
    }

    suspend fun restoreItem(id: String) {
        val restored = VaultReader.parse(online { api, token -> api.restoreCipher(token, id) })
        if (restored.has("id")) applyChange { VaultWriter.replaceCipher(it, restored) } else sync()
    }

    /** Archives an item, or takes it out of the archive. */
    suspend fun setArchived(id: String, archive: Boolean) {
        val offline: suspend () -> Unit = {
            val raw = rawCipher(id) ?: throw IllegalStateException("That item isn't in this vault any more")
            queue(Outbox.Op.Archive(id, archive)) { VaultWriter.replaceCipher(it, Outbox.locallyArchived(raw, archive)) }
        }
        if (mustQueue(id)) { offline(); return }
        val answer = runCatching { VaultReader.parse(online { api, token -> api.archiveCipher(token, id, archive) }) }
        answer.exceptionOrNull()?.let { e ->
            if (isOffline(e)) { offline(); return }
            if (e is VaultwardenApi.ApiException && e.status == 404) throw VaultwardenApi.ApiException("Your server doesn't support the archive yet. Vaultwarden 1.37 or later does.", 404)
            throw e
        }
        val cipher = answer.getOrThrow()
        if (cipher.has("id")) applyChange { VaultWriter.replaceCipher(it, cipher) } else refreshItem(id)
    }

    suspend fun deleteForever(id: String) {
        online { api, token -> api.deleteCipher(token, id) }
        applyChange { VaultWriter.removeCipher(it, id) }
    }

    /** A copy of an item, saved as a new personal item ("Name - Clone"). */
    suspend fun cloneItem(item: VaultItem): String =
        saveItem(ItemDraft.of(item).copy(id = null, name = "${item.name} - Clone"))

    suspend fun renameFolder(id: String, name: String) {
        val k = keys ?: throw IllegalStateException("Warden is locked")
        val folder = VaultReader.parse(online { api, token -> api.renameFolder(token, id, WardenCrypto.encryptString(name.trim(), k.user)) })
        applyChange { sync -> sync.optJSONArray("folders")?.let { a -> for (i in 0 until a.length()) if (a.optJSONObject(i)?.optString("id") == id) a.put(i, folder) }; sync }
    }

    suspend fun deleteFolder(id: String) {
        online { api, token -> api.deleteFolder(token, id) }
        applyChange { sync ->
            sync.optJSONArray("folders")?.let { a -> val next = org.json.JSONArray(); for (i in 0 until a.length()) a.optJSONObject(i)?.let { if (it.optString("id") != id) next.put(it) }; sync.put("folders", next) }
            // Items in it now have no folder.
            sync.optJSONArray("ciphers")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { if (it.optString("folderId") == id) it.put("folderId", JSONObject.NULL) } }
            sync
        }
    }

    /** Makes a text Send and returns its share link. */
    suspend fun createSend(name: String, text: String, notes: String, days: Int, maxViews: Int?, hidden: Boolean, password: String?): String {
        val k = keys ?: throw IllegalStateException("Warden is locked")
        val material = WardenCrypto.randomBytes(16)
        val key = WardenCrypto.sendKey(material)
        val now = java.time.Instant.now()
        val body = JSONObject().put("type", 0)
            .put("name", WardenCrypto.encryptString(name.ifBlank { "Send" }, key))
            .put("notes", notes.takeIf { it.isNotBlank() }?.let { WardenCrypto.encryptString(it, key) } ?: JSONObject.NULL)
            .put("key", WardenCrypto.encrypt(material, k.user).toString())
            .put("text", JSONObject().put("text", WardenCrypto.encryptString(text, key)).put("hidden", hidden))
            .put("file", JSONObject.NULL)
            .put("maxAccessCount", maxViews ?: JSONObject.NULL)
            .put("deletionDate", now.plusSeconds(days * 86_400L).toString())
            .put("expirationDate", JSONObject.NULL)
            .put("disabled", false).put("hideEmail", false)
            // Bitwarden sends the password as PBKDF2-SHA256(password, key material, 100,000) so the server never sees it.
            .put("password", password?.takeIf { it.isNotEmpty() }?.let { WardenCrypto.b64(WardenCrypto.pbkdf2(it.toByteArray(), material, 100_000, 32)) } ?: JSONObject.NULL)
        key.wipe()
        val saved = VaultReader.parse(online { api, token -> api.createSend(token, body) })
        applyChange { sync -> (sync.optJSONArray("sends") ?: org.json.JSONArray().also { sync.put("sends", it) }).put(saved); sync }
        return sendLink(saved.optString("accessId"), material)
    }

    /**
     * Makes a file Send and returns its share link. The file and its name are encrypted with the Send's key, which is
     * only in the link; the recipient opens it in the web vault.
     */
    suspend fun createFileSend(name: String, fileName: String, bytes: ByteArray, notes: String, days: Int, maxViews: Int?, password: String?): String {
        val k = keys ?: throw IllegalStateException("Warden is locked")
        val material = WardenCrypto.randomBytes(16)
        val key = WardenCrypto.sendKey(material)
        val now = java.time.Instant.now()
        val encName: String; val enc: ByteArray; val body: JSONObject
        try {
            encName = WardenCrypto.encryptString(fileName, key)
            enc = withContext(Dispatchers.Default) { WardenCrypto.encryptFile(bytes, key) }
            body = JSONObject().put("type", 1)
                .put("name", WardenCrypto.encryptString(name.ifBlank { fileName }, key))
                .put("notes", notes.takeIf { it.isNotBlank() }?.let { WardenCrypto.encryptString(it, key) } ?: JSONObject.NULL)
                .put("key", WardenCrypto.encrypt(material, k.user).toString())
                .put("text", JSONObject.NULL)
                .put("file", JSONObject().put("fileName", encName))
                .put("fileLength", enc.size.toLong())
                .put("maxAccessCount", maxViews ?: JSONObject.NULL)
                .put("deletionDate", now.plusSeconds(days * 86_400L).toString())
                .put("expirationDate", JSONObject.NULL)
                .put("disabled", false).put("hideEmail", false)
                .put("password", password?.takeIf { it.isNotEmpty() }?.let { WardenCrypto.b64(WardenCrypto.pbkdf2(it.toByteArray(), material, 100_000, 32)) } ?: JSONObject.NULL)
        } finally { key.wipe() }
        val saved = online { api, t ->
            val answer = api.sendFileV2(t, body)
            val send = answer.optJSONObject("sendResponse") ?: throw VaultwardenApi.ApiException("The server didn't make the Send")
            try { api.uploadFile(t, answer, encName, enc, "Couldn't upload the file") }
            catch (e: Exception) { send.optString("id").takeIf { it.isNotEmpty() }?.let { runCatching { api.deleteSend(t, it) } }; throw e }
            send
        }
        applyChange { sync -> (sync.optJSONArray("sends") ?: org.json.JSONArray().also { sync.put("sends", it) }).put(saved); sync }
        return sendLink(saved.optString("accessId"), material)
    }

    suspend fun deleteSend(id: String) {
        online { api, token -> api.deleteSend(token, id) }
        applyChange { sync -> sync.optJSONArray("sends")?.let { a -> val next = org.json.JSONArray(); for (i in 0 until a.length()) a.optJSONObject(i)?.let { if (it.optString("id") != id) next.put(it) }; sync.put("sends", next) }; sync }
    }

    fun sendLink(accessId: String, material: ByteArray): String =
        "${session?.serverUrl ?: ""}/#/send/$accessId/${WardenCrypto.b64url(material)}"

    val serverUrl: String? get() = session?.serverUrl

    /** Website icons from the server's icon service (Vaultwarden's /icons). */
    var showIcons: Boolean
        get() = prefs.getBoolean("icons", true)
        set(v) { prefs.edit().putBoolean("icons", v).apply() }

    /** Lets screenshots and screen sharing see Warden (off by default). */
    var allowScreenshots: Boolean
        get() = prefs.getBoolean("screenshots", false)
        set(v) { prefs.edit().putBoolean("screenshots", v).apply() }

    /** Passwords the generator made, newest first (kept sealed on this phone). */
    fun generatorHistory(): List<Pair<String, Long>> = store.read(HISTORY)?.let { b ->
        runCatching { org.json.JSONArray(String(b)).let { a -> (0 until a.length()).map { a.getJSONObject(it).let { o -> o.getString("v") to o.getLong("t") } } } }.getOrNull()
    } ?: emptyList()

    fun addToHistory(value: String) {
        val list = (listOf(value to System.currentTimeMillis()) + generatorHistory().filter { it.first != value }).take(30)
        store.write(HISTORY, org.json.JSONArray().also { a -> list.forEach { a.put(JSONObject().put("v", it.first).put("t", it.second)) } }.toString().toByteArray())
    }

    fun clearHistory() = store.delete(HISTORY)

    /** The email alias service and its API key for the username generator (sealed on this phone, per account). */
    var aliasSettings: com.williamsfyi.warden.vault.EmailAliases.Settings
        get() = com.williamsfyi.warden.vault.EmailAliases.Settings.fromJson(store.read(ALIASES)?.let { runCatching { JSONObject(String(it)) }.getOrNull() })
        set(v) = store.write(ALIASES, v.toJson().toString().toByteArray())

    /** Makes a new email alias with the chosen service. */
    suspend fun createAlias(website: String?): String =
        withContext(Dispatchers.IO) { com.williamsfyi.warden.vault.EmailAliases.create(aliasSettings, website) }

    /** Items opened lately, newest first (only their ids are kept). */
    val recentIds: List<String> get() = (prefs.getString(mine("recent"), "") ?: "").split(',').filter { it.isNotEmpty() }

    fun markUsed(id: String) {
        prefs.edit().putString(mine("recent"), (listOf(id) + recentIds.filter { it != id }).take(12).joinToString(",")).apply()
    }

    /** This account's items in the Credential Exchange Format, for another app on the phone (passkeys included). */
    fun exportCxf(types: Set<String>): String {
        val k = keys ?: throw IllegalStateException("Warden is locked")
        val v = vault ?: throw IllegalStateException("Warden is locked")
        return com.williamsfyi.warden.vault.Cxf.export(v, v.userId, session?.email ?: v.email, { item ->
            val key = VaultWriter.keyFor(rawCipher(item.id), k) ?: return@export emptyList()
            try { item.passkeys.mapNotNull { com.williamsfyi.warden.passkey.WebAuthn.decrypt(it, key) } }
            finally { if (key !== k.user && !k.orgs.values.any { it === key }) key.wipe() }
        }, types)
    }

    /** The encrypted export locked to this account (Settings, Export). */
    fun exportAccountEncrypted(): String {
        val k = keys ?: throw IllegalStateException("Warden is locked")
        return com.williamsfyi.warden.vault.Export.accountEncrypted(rawSync ?: JSONObject(), k.user)
    }

    /** Downloads and decrypts an attachment into Warden's private cache; the file is removed when Warden locks. */
    suspend fun openAttachment(item: VaultItem, att: com.williamsfyi.warden.vault.Attachment): java.io.File {
        val k = keys ?: throw IllegalStateException("Warden is locked")
        val itemKey = VaultWriter.keyFor(rawCipher(item.id), k) ?: throw IllegalStateException("This phone doesn't have the key for that item")
        val info = online { api, token -> api.attachmentInfo(token, item.id, att.id) }
        val url = info.optString("url").ifEmpty { throw IllegalStateException("The server didn't say where the file is") }
        val enc = online { api, token -> api.download(url, token) }
        return withContext(Dispatchers.Default) {
            val fileKey = (info.str("key") ?: att.key)?.let { WardenCrypto.SymmetricKey.of(WardenCrypto.decrypt(WardenCrypto.EncString.parse(it), itemKey)) } ?: itemKey
            val plain = WardenCrypto.decryptFile(enc, fileKey)
            val dir = java.io.File(context.cacheDir, "attachments").apply { mkdirs() }
            val f = java.io.File(dir, att.fileName.replace(Regex("[/\\\\:*?\"<>|]"), "_").ifEmpty { "file" })
            f.writeBytes(plain); plain.fill(0)
            f
        }
    }

    /** Largest file Warden encrypts in memory to attach or send. */
    val maxFileBytes = 100L * 1024 * 1024

    /**
     * Encrypts a file on the phone and attaches it to an item: a new key for the file, sealed with the item's key,
     * and the file's name encrypted too. The server only ever gets the encrypted file.
     */
    suspend fun addAttachment(itemId: String, fileName: String, bytes: ByteArray) {
        val k = keys ?: throw IllegalStateException("Warden is locked")
        val raw = rawCipher(itemId) ?: throw IllegalStateException("That item isn't in this vault any more")
        val itemKey = VaultWriter.keyFor(raw, k) ?: throw IllegalStateException("This phone doesn't have the key for that item")
        val (body, encName, enc) = withContext(Dispatchers.Default) {
            val fileKey = WardenCrypto.SymmetricKey.random()
            try {
                val encName = WardenCrypto.encryptString(fileName, itemKey)
                val enc = WardenCrypto.encryptFile(bytes, fileKey)
                val body = JSONObject().put("key", WardenCrypto.encrypt(fileKey.toBytes(), itemKey).toString())
                    .put("fileName", encName).put("fileSize", enc.size.toLong()).put("adminRequest", false)
                Triple(body, encName, enc)
            } finally {
                fileKey.wipe()
                if (itemKey !== k.user && !k.orgs.values.any { it === itemKey }) itemKey.wipe()
            }
        }
        online { api, t ->
            val answer = api.attachmentV2(t, itemId, body)
            try { api.uploadFile(t, answer, encName, enc, "Couldn't upload the file") }
            catch (e: Exception) {
                // Don't leave an empty attachment behind.
                answer.optString("attachmentId").takeIf { it.isNotEmpty() }?.let { runCatching { api.deleteAttachment(t, itemId, it) } }
                throw e
            }
        }
        refreshItem(itemId)
    }

    suspend fun deleteAttachment(itemId: String, attachmentId: String) {
        online { api, t -> api.deleteAttachment(t, itemId, attachmentId) }
        refreshItem(itemId)
    }

    private suspend fun refreshItem(id: String) {
        val updated = runCatching { VaultReader.parse(online { api, t -> api.getCipher(t, id) }) }.getOrNull()
        if (updated != null && updated.has("id")) applyChange { VaultWriter.replaceCipher(it, updated) } else sync()
    }

    private fun clearAttachments() { java.io.File(context.cacheDir, "attachments").deleteRecursively() }

    /** Runs [block] with the open keyring (passkeys decrypt their private keys with it). */
    fun <T> withKeys(block: (Keyring) -> T): T? = keys?.let(block)

    fun rawItem(id: String): JSONObject? = rawCipher(id)

    // ----- PIN unlock -----

    private var pin = PinUnlock(store)
    val pinEnabled: Boolean get() = pin.isEnabled

    suspend fun enablePin(code: String) {
        val k = keys ?: throw IllegalStateException("Warden is locked")
        val bytes = k.user.toBytes()
        withContext(Dispatchers.Default) { try { pin.enable(code, bytes) } finally { bytes.fill(0) } }
    }

    fun disablePin() = pin.disable()

    fun unlockWithPin(code: String) {
        val cur = _screen.value as? Screen.Locked ?: return
        if (cur.busy || code.isEmpty()) return
        _screen.value = cur.copy(busy = true, error = null)
        scope.launch {
            val (bytes, left) = withContext(Dispatchers.Default) { pin.open(code) }
            if (bytes == null) {
                _screen.value = cur.copy(busy = false, error = if (left == 0) "Too many wrong PINs. Unlock with your master password; you can set a PIN again in Settings."
                    else "Wrong PIN. $left ${if (left == 1) "try" else "tries"} left.")
                return@launch
            }
            val userKey = WardenCrypto.SymmetricKey.of(bytes); bytes.fill(0)
            val cached = store.read(SYNC)?.let { runCatching { VaultReader.parse(String(it)) }.getOrNull() }
            val priv = cached?.optJSONObject("profile")?.str("privateKey")
            if (priv != null && runCatching { WardenCrypto.decrypt(WardenCrypto.EncString.parse(priv), userKey).fill(0) }.isFailure) {
                userKey.wipe(); pin.disable()
                _screen.value = cur.copy(busy = false, error = "Your account key changed. Unlock with your master password.")
                return@launch
            }
            lastUnlockMethod = "pin"; openVault(userKey, cached ?: JSONObject(), if (cached != null) prefs.getLong(mine("lastSync"), 0) else 0)
            sync()
        }
    }

    // ----- biometric unlock -----

    val biometricEnabled: Boolean get() = Biometric.isEnabled(context)

    /** How this account was last unlocked: "biometric", "pin" or "password" (null before the first time). */
    var lastUnlockMethod: String?
        get() = prefs.getString(mine("last-unlock"), null)
        set(v) { prefs.edit().putString(mine("last-unlock"), v).apply() }

    var browserTipDismissed: Boolean
        get() = prefs.getBoolean("browser-tip-dismissed", false)
        set(v) { prefs.edit().putBoolean("browser-tip-dismissed", v).apply() }

    /** Settings → Filling in: after autofill, copy the login's 2-step code too. */
    var copyCodeAfterFill: Boolean
        get() = prefs.getBoolean("copy-code-after-fill", true)
        set(v) { prefs.edit().putBoolean("copy-code-after-fill", v).apply() }

    /** Settings → Security: open the fingerprint prompt by itself when the fingerprint was used last time. */
    var autoBiometric: Boolean
        get() = prefs.getBoolean("auto-biometric", true)
        set(v) { prefs.edit().putBoolean("auto-biometric", v).apply() }

    /** The lock screen opens straight to the fingerprint (or face) prompt. */
    val opensWithBiometric: Boolean get() = autoBiometric && biometricEnabled && (lastUnlockMethod ?: "biometric") == "biometric"

    /** Wraps the open account key with the biometric key, after the person confirms with a fingerprint or face. */
    fun enableBiometric(cipher: javax.crypto.Cipher): Boolean {
        val k = keys ?: return false
        return runCatching { Biometric.save(context, cipher, k.user.toBytes()) }.isSuccess
    }

    fun disableBiometric() = Biometric.forget(context)

    /** Opens the vault with the account key the biometric cipher unwrapped. */
    fun unlockWithBiometric(cipher: javax.crypto.Cipher) {
        val cur = _screen.value as? Screen.Locked ?: return
        val bytes = runCatching { Biometric.open(context, cipher) }.getOrNull()
        if (bytes == null) { _screen.value = cur.copy(error = "Couldn't unlock with biometrics. Use your master password."); return }
        val userKey = WardenCrypto.SymmetricKey.of(bytes); bytes.fill(0)
        scope.launch {
            val cached = store.read(SYNC)?.let { runCatching { VaultReader.parse(String(it)) }.getOrNull() }
            // The saved key must still open this account's private key; it doesn't after a master password change.
            val priv = cached?.optJSONObject("profile")?.let { it.str("privateKey") }
            if (priv != null && runCatching { WardenCrypto.decrypt(WardenCrypto.EncString.parse(priv), userKey).fill(0) }.isFailure) {
                userKey.wipe(); Biometric.forget(context)
                _screen.value = cur.copy(error = "Your account key changed. Unlock with your master password.")
                return@launch
            }
            lastUnlockMethod = "biometric"; openVault(userKey, cached ?: JSONObject(), if (cached != null) prefs.getLong(mine("lastSync"), 0) else 0)
            sync()
        }
    }

    val account: Pair<String, String>? get() = session?.let { it.email to it.serverUrl }

    // ----- sign-in approvals ("Log in with device") -----

    /** Warden watches for "Log in with device" requests and asks you in a notification (which a watch can mirror). */
    var approvalsOn: Boolean
        get() = prefs.getBoolean("approvals", false)
        set(v) { prefs.edit().putBoolean("approvals", v).apply() }

    /**
     * Answer requests even while the vault is locked. That needs the account key without your master password, so a
     * copy of it is kept sealed by the Android Keystore (like the rest of Warden's files) until you turn this off.
     */
    var approveWhileLocked: Boolean
        get() = prefs.getBoolean("approveLocked", false)
        set(v) {
            prefs.edit().putBoolean("approveLocked", v).apply()
            if (v) keys?.user?.let { k -> val b = k.toBytes(); store.write(APPROVAL_KEY, b); b.fill(0) } else store.delete(APPROVAL_KEY)
        }

    val signedIn: Boolean get() = session?.refreshToken != null || session?.accessToken != null

    /** Whether a request could be approved right now (unlocked, or the locked-approval copy exists). */
    val canApprove: Boolean get() = keys != null || (approveWhileLocked && store.read(APPROVAL_KEY) != null)

    /** Asks the screen to show the sign-in requests (from a notification). */
    val showApprovals = MutableStateFlow(false)
    /** A breach alert was tapped: open Password health once the vault is open. */
    val showHealth = MutableStateFlow(false)
    /** Quick Access (widget, app shortcuts): "search", "new" or "generator", opened once the vault is open. */
    val quickTarget = MutableStateFlow<String?>(null)

    suspend fun authRequests(): List<com.williamsfyi.warden.vault.AuthRequest> =
        online { api, t -> com.williamsfyi.warden.vault.AuthRequest.listFromJson(VaultReader.parse(api.authRequests(t))) }.filter { it.pending }

    /** The five words for a request, to compare with what the device signing in shows. */
    fun fingerprintOf(r: com.williamsfyi.warden.vault.AuthRequest, words: List<String>): String? =
        session?.email?.let { runCatching { r.fingerprint(it, words) }.getOrNull() }

    /**
     * Approves or denies a request. Approving needs the account key: from the open vault, or the locked-approval copy.
     * Throws with a message to show if it can't be done (expired, already answered, locked).
     */
    suspend fun answerAuthRequest(id: String, approve: Boolean) {
        val s = session ?: throw IllegalStateException("Sign in to Warden first")
        val r = online { api, t -> com.williamsfyi.warden.vault.AuthRequest.fromJson(VaultReader.parse(api.authRequest(t, id))) }
            ?: throw IllegalStateException("That sign-in request is gone")
        if (r.approved != null) throw IllegalStateException(if (r.approved) "That sign-in was already approved" else "That sign-in was already denied")
        if (r.expired) throw IllegalStateException("That sign-in request expired")
        val open = keys?.user
        val sealed = if (open == null && approve && approveWhileLocked) store.read(APPROVAL_KEY)?.let { WardenCrypto.SymmetricKey.of(it) } else null
        val key = open ?: sealed
        if (approve && key == null) throw IllegalStateException("Unlock Warden to approve")
        try {
            val body = withContext(Dispatchers.Default) { com.williamsfyi.warden.vault.AuthRequest.response(r, key, s.deviceId, approve) }
            online { api, t -> api.answerAuthRequest(t, id, body) }
        } finally { sealed?.wipe() }
    }

    /** The live-updates socket address, with a fresh access token. */
    suspend fun liveUpdatesUrl(): String = online { api, t -> api.liveUpdatesUrl(t) }

    // ----- locking and signing out -----

    fun lock() {
        val s = session ?: return
        if (_screen.value !is Screen.Unlocked) return
        syncJob?.cancel()
        keys?.wipe(); keys = null; rawSync = null
        clearAttachments()
        _screen.value = Screen.Locked(s.email, s.serverUrl)
    }

    /** Signs out of the open account and removes it from this phone; another account on the phone opens (locked). */
    fun signOut() {
        closeVault()
        Biometric.forget(context); store.delete("pin")
        val s = session
        store.clear()
        session = null
        prefs.edit().remove(mine("lastSync")).remove(mine("recent")).apply()
        val others = readAccounts().filter { it.id != accountId }
        writeAccounts(others)
        refreshExchange()
        if (others.isNotEmpty()) { activate(others.first().id); _screen.value = screenForSession(); return }
        activate("")
        _screen.value = Screen.SignIn(s?.serverUrl ?: "", s?.email ?: "")
    }

    private fun signOutToSignIn(message: String) {
        val s = session
        keys?.wipe(); keys = null; rawSync = null
        Biometric.forget(context); store.delete("pin")
        store.delete(SYNC); store.delete(APPROVAL_KEY)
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
        private const val OUTBOX = "outbox"
        private const val HISTORY = "generator-history"
        private const val APPROVAL_KEY = "approval-key"
        private const val ALIASES = "alias-service"
    }
}
