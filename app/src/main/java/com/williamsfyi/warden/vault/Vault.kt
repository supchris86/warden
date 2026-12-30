/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.vault

import com.williamsfyi.warden.crypto.WardenCrypto
import com.williamsfyi.warden.crypto.WardenCrypto.EncString
import com.williamsfyi.warden.crypto.WardenCrypto.SymmetricKey
import org.json.JSONArray
import org.json.JSONObject

enum class ItemType(val code: Int, val label: String) {
    LOGIN(1, "Login"), NOTE(2, "Secure note"), CARD(3, "Card"), IDENTITY(4, "Identity"), SSH_KEY(5, "SSH key");
    companion object { fun of(code: Int) = entries.firstOrNull { it.code == code } }
}

data class ItemField(val name: String, val value: String, val type: Int, val linkedId: Int? = null) {
    val hidden get() = type == 1
    val boolean get() = type == 2
    val linked get() = type == 3
}
data class ItemUri(val uri: String, val match: Int?)
data class Login(val username: String?, val password: String?, val totp: String?, val uris: List<ItemUri>, val passkeys: Int, val passwordRevisionDate: String?)
data class Card(val cardholderName: String?, val brand: String?, val number: String?, val expMonth: String?, val expYear: String?, val code: String?)
data class Identity(val values: List<Pair<String, String>>, val byKey: Map<String, String> = emptyMap()) {
    val fullName: String? get() = listOf("First name", "Middle name", "Last name").mapNotNull { k -> values.firstOrNull { it.first == k }?.second }.joinToString(" ").ifBlank { null }
}
data class SshKey(val privateKey: String?, val publicKey: String?, val fingerprint: String?)
data class PasswordHistory(val password: String, val lastUsedDate: String?)
/** A file attached to an item; [key] is still encrypted (with the item's key). */
data class Attachment(val id: String, val fileName: String, val size: Long, val sizeName: String?, val key: String?)

data class VaultItem(
    val id: String,
    val organizationId: String?,
    val folderId: String?,
    val type: ItemType,
    val name: String,
    val notes: String?,
    val favorite: Boolean,
    val reprompt: Boolean,
    val revisionDate: String?,
    val creationDate: String?,
    val deleted: Boolean,
    val login: Login? = null,
    val card: Card? = null,
    val identity: Identity? = null,
    val sshKey: SshKey? = null,
    val fields: List<ItemField> = emptyList(),
    val passwordHistory: List<PasswordHistory> = emptyList(),
    val attachments: Int = 0,
    val attachmentList: List<Attachment> = emptyList(),
    /** False for an organization item this account may only view. */
    val canEdit: Boolean = true,
    val collectionIds: List<String> = emptyList(),
    /** Passkeys saved on this login (still encrypted; Warden decrypts one only to use it). */
    val passkeys: List<org.json.JSONObject> = emptyList(),
    /** Fields that couldn't be decrypted (a damaged value or a key this device doesn't have). */
    val problems: Int = 0,
    /** Archived: kept, but out of the way (not in lists, search, autofill or passkeys). Per user, like favorites. */
    val archived: Boolean = false,
    /** Changed on this phone while the server couldn't be reached: waiting to be sent. */
    val pending: Boolean = false,
) {
    /** In the trash or the archive, or neither. Only "active" items show up in everyday lists and autofill. */
    val active: Boolean get() = !deleted && !archived

    /** The second line under the name in the list. */
    val subtitle: String? get() = when (type) {
        ItemType.LOGIN -> login?.username?.takeIf { it.isNotBlank() } ?: login?.uris?.firstOrNull()?.uri?.let(::hostOf)
        ItemType.CARD -> listOfNotNull(card?.brand, card?.number?.takeLast(4)?.let { "*$it" }).joinToString(", ").ifBlank { null }
        ItemType.IDENTITY -> identity?.fullName
        ItemType.SSH_KEY -> sshKey?.fingerprint
        ItemType.NOTE -> notes?.lineSequence()?.firstOrNull()?.take(80)
    }
    val host: String? get() = login?.uris?.firstNotNullOfOrNull { hostOf(it.uri) }
}

data class Folder(val id: String, val name: String)
data class Organization(val id: String, val name: String)
data class Collection(val id: String, val organizationId: String, val name: String)

/** A text Send: a note shared by link that deletes itself. */
data class Send(
    val id: String, val accessId: String, val name: String, val text: String?, val notes: String?, val keyMaterial: ByteArray?,
    val hidden: Boolean, val disabled: Boolean, val hasPassword: Boolean, val accessCount: Int, val maxAccessCount: Int?,
    val deletionDate: String?, val expirationDate: String?, val isFile: Boolean,
)

class Vault(
    val items: List<VaultItem>, val folders: List<Folder>, val organizations: List<Organization>, val email: String, val name: String?,
    val collections: List<Collection> = emptyList(), val sends: List<Send> = emptyList(),
    /** For the fingerprint phrase. */
    val userId: String? = null, val publicKey: ByteArray? = null,
) {
    fun item(id: String) = items.firstOrNull { it.id == id }
}

fun hostOf(uri: String): String? {
    val s = uri.trim()
    if (s.isEmpty()) return null
    val withScheme = if ("://" in s) s else "https://$s"
    return try { java.net.URI(withScheme).host?.removePrefix("www.") } catch (e: Exception) { null }
}

/** The keys a vault is decrypted with: the account's own key and one per organization. */
class Keyring(val user: SymmetricKey, val orgs: Map<String, SymmetricKey>) {
    fun wipe() { user.wipe(); orgs.values.forEach { it.wipe() } }
}

/**
 * Reads Vaultwarden's /api/sync answer. Keys are normalised to start lower case first, so both the current camelCase
 * answer and older PascalCase ones read the same.
 */
object VaultReader {
    fun normalise(v: Any?): Any? = when (v) {
        is JSONObject -> JSONObject().also { o -> v.keys().forEach { k -> o.put(k.replaceFirstChar { it.lowercase() }, normalise(v.get(k))) } }
        is JSONArray -> JSONArray().also { a -> for (i in 0 until v.length()) a.put(normalise(v.get(i))) }
        else -> v
    }

    fun parse(json: String): JSONObject = normalise(JSONObject(json)) as JSONObject

    /** The account's protected key (its user key, encrypted with the stretched master key). */
    fun protectedUserKey(sync: JSONObject): String? = sync.optJSONObject("profile")?.str("key")

    fun keyring(sync: JSONObject, user: SymmetricKey): Keyring {
        val profile = sync.optJSONObject("profile") ?: return Keyring(user, emptyMap())
        val orgs = HashMap<String, SymmetricKey>()
        val priv = profile.str("privateKey")?.let { runCatching { WardenCrypto.decrypt(EncString.parse(it), user) }.getOrNull() }
        val list = profile.optJSONArray("organizations")
        if (priv != null && list != null) for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            val id = o.str("id") ?: continue
            val k = o.str("key") ?: continue
            runCatching { orgs[id] = SymmetricKey.of(WardenCrypto.decryptRsa(EncString.parse(k), priv)) }
        }
        priv?.fill(0)
        return Keyring(user, orgs)
    }

    fun vault(sync: JSONObject, keys: Keyring): Vault {
        val profile = sync.optJSONObject("profile")
        val orgs = buildList {
            val a = profile?.optJSONArray("organizations")
            if (a != null) for (i in 0 until a.length()) a.optJSONObject(i)?.let { o -> o.str("id")?.let { add(Organization(it, o.str("name") ?: "Organization")) } }
        }
        val folders = buildList {
            val a = sync.optJSONArray("folders")
            if (a != null) for (i in 0 until a.length()) {
                val f = a.optJSONObject(i) ?: continue
                val id = f.str("id") ?: continue
                add(Folder(id, f.str("name")?.let { runCatching { WardenCrypto.decryptString(it, keys.user) }.getOrNull() } ?: "Folder"))
            }
        }.sortedBy { it.name.lowercase() }
        val items = buildList {
            val a = sync.optJSONArray("ciphers")
            if (a != null) for (i in 0 until a.length()) a.optJSONObject(i)?.let { c -> item(c, keys)?.let(::add) }
        }.sortedWith(compareBy({ it.name.lowercase() }, { it.id }))
        val collections = buildList {
            val a = sync.optJSONArray("collections")
            if (a != null) for (i in 0 until a.length()) {
                val c = a.optJSONObject(i) ?: continue
                val id = c.str("id") ?: continue
                val org = c.str("organizationId") ?: continue
                val k = keys.orgs[org] ?: continue
                add(Collection(id, org, c.str("name")?.let { runCatching { WardenCrypto.decryptString(it, k) }.getOrNull() } ?: "Collection"))
            }
        }.sortedBy { it.name.lowercase() }
        val sends = buildList {
            val a = sync.optJSONArray("sends")
            if (a != null) for (i in 0 until a.length()) a.optJSONObject(i)?.let { o -> send(o, keys.user)?.let(::add) }
        }.sortedBy { it.name.lowercase() }
        val publicKey = runCatching {
            val der = WardenCrypto.decrypt(EncString.parse(profile!!.str("privateKey")!!), keys.user)
            val priv = java.security.KeyFactory.getInstance("RSA").generatePrivate(java.security.spec.PKCS8EncodedKeySpec(der)) as java.security.interfaces.RSAPrivateCrtKey
            der.fill(0)
            java.security.KeyFactory.getInstance("RSA").generatePublic(java.security.spec.RSAPublicKeySpec(priv.modulus, priv.publicExponent)).encoded
        }.getOrNull()
        return Vault(items, folders, orgs, profile?.str("email") ?: "", profile?.str("name"), collections, sends, profile?.str("id"), publicKey)
    }

    fun send(o: JSONObject, user: SymmetricKey): Send? {
        val id = o.str("id") ?: return null
        val material = o.str("key")?.let { runCatching { WardenCrypto.decrypt(EncString.parse(it), user) }.getOrNull() }
        val key = material?.let { WardenCrypto.sendKey(it) }
        fun d(s: String?) = if (s == null || key == null) null else runCatching { WardenCrypto.decryptString(s, key) }.getOrNull()
        val text = o.optJSONObject("text")
        return Send(id, o.str("accessId") ?: "", d(o.str("name")) ?: "(Send)", d(text?.str("text")), d(o.str("notes")), material,
            text?.optBoolean("hidden", false) ?: false, o.optBoolean("disabled", false), o.str("password") != null,
            o.optInt("accessCount", 0), if (o.isNull("maxAccessCount")) null else o.optInt("maxAccessCount"),
            o.str("deletionDate"), o.str("expirationDate"), o.optInt("type", 0) == 1).also { key?.wipe() }
    }

    fun item(c: JSONObject, keys: Keyring): VaultItem? {
        val id = c.str("id") ?: return null
        val type = ItemType.of(c.optInt("type", 0)) ?: return null
        val orgId = c.str("organizationId")
        var problems = 0
        val outer = if (orgId != null) keys.orgs[orgId] else keys.user
        if (outer == null) return VaultItem(id, orgId, c.str("folderId"), type, "Organization item (no key)", null, false, false,
            c.str("revisionDate"), c.str("creationDate"), c.str("deletedDate") != null, problems = 1)
        // Newer items have their own key, encrypted with the account's or organization's key.
        val key = c.str("key")?.let { k -> runCatching { SymmetricKey.of(WardenCrypto.decrypt(EncString.parse(k), outer)) }.getOrNull() ?: return VaultItem(
            id, orgId, c.str("folderId"), type, "Item (can't decrypt its key)", null, false, false, c.str("revisionDate"), c.str("creationDate"),
            c.str("deletedDate") != null, problems = 1) } ?: outer
        fun d(s: String?): String? {
            if (s == null) return null
            return try { WardenCrypto.decryptString(s, key) } catch (e: Exception) { problems++; null }
        }
        val login = c.optJSONObject("login")?.let { l ->
            val uris = buildList {
                val a = l.optJSONArray("uris")
                if (a != null) for (i in 0 until a.length()) a.optJSONObject(i)?.let { u -> d(u.str("uri"))?.let { add(ItemUri(it, if (u.isNull("match")) null else u.optInt("match"))) } }
            }
            Login(d(l.str("username")), d(l.str("password")), d(l.str("totp")), uris,
                l.optJSONArray("fido2Credentials")?.length() ?: 0, l.str("passwordRevisionDate"))
        }
        val card = c.optJSONObject("card")?.let { k -> Card(d(k.str("cardholderName")), d(k.str("brand")), d(k.str("number")), d(k.str("expMonth")), d(k.str("expYear")), d(k.str("code"))) }
        val identity = c.optJSONObject("identity")?.let { o ->
            val byKey = IDENTITY_FIELDS.mapNotNull { (k, _) -> d(o.str(k))?.takeIf { it.isNotBlank() }?.let { k to it } }.toMap()
            Identity(IDENTITY_FIELDS.mapNotNull { (k, label) -> byKey[k]?.let { label to it } }, byKey)
        }
        val ssh = c.optJSONObject("sshKey")?.let { s -> SshKey(d(s.str("privateKey")), d(s.str("publicKey")), d(s.str("keyFingerprint"))) }
        val fields = buildList {
            val a = c.optJSONArray("fields")
            if (a != null) for (i in 0 until a.length()) a.optJSONObject(i)?.let { f ->
                add(ItemField(d(f.str("name")) ?: "", d(f.str("value")) ?: "", f.optInt("type", 0), if (f.isNull("linkedId")) null else f.optInt("linkedId")))
            }
        }
        val history = buildList {
            val a = c.optJSONArray("passwordHistory")
            if (a != null) for (i in 0 until a.length()) a.optJSONObject(i)?.let { h -> d(h.str("password"))?.let { add(PasswordHistory(it, h.str("lastUsedDate"))) } }
        }
        return VaultItem(
            id = id, organizationId = orgId, folderId = c.str("folderId"), type = type,
            name = d(c.str("name")) ?: "(no name)", notes = d(c.str("notes")),
            favorite = c.optBoolean("favorite", false), reprompt = c.optInt("reprompt", 0) == 1,
            revisionDate = c.str("revisionDate"), creationDate = c.str("creationDate"), deleted = c.str("deletedDate") != null, archived = c.str("archivedDate") != null, pending = c.optBoolean(Outbox.LOCAL_FLAG),
            login = login, card = card, identity = identity, sshKey = ssh, fields = fields, passwordHistory = history,
            attachments = c.optJSONArray("attachments")?.length() ?: 0, problems = problems,
            attachmentList = c.optJSONArray("attachments")?.let { a -> (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { o ->
                o.str("id")?.let { aid -> Attachment(aid, d(o.str("fileName")) ?: "file", o.optString("size").toLongOrNull() ?: 0, o.str("sizeName"), o.str("key")) } } } } ?: emptyList(),
            canEdit = c.optBoolean("edit", true),
            collectionIds = c.optJSONArray("collectionIds")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList(),
            passkeys = c.optJSONObject("login")?.optJSONArray("fido2Credentials")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList(),
        ).also { if (key !== outer) key.wipe() }
    }

    val IDENTITY_FIELDS = listOf(
        "title" to "Title", "firstName" to "First name", "middleName" to "Middle name", "lastName" to "Last name",
        "username" to "Username", "company" to "Company", "email" to "Email", "phone" to "Phone",
        "address1" to "Address", "address2" to "Address 2", "address3" to "Address 3", "city" to "City",
        "state" to "State / province", "postalCode" to "Postal code", "country" to "Country",
        "ssn" to "Social Security number", "passportNumber" to "Passport number", "licenseNumber" to "License number",
    )
}

/** A string value, or null when it's missing or JSON null. */
fun JSONObject.str(name: String): String? = if (!has(name) || isNull(name)) null else optString(name).takeIf { it.isNotEmpty() }
