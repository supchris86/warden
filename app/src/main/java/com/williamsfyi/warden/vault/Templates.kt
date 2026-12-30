/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. GPL-3.0-or-later.
 */
package com.williamsfyi.warden.vault

/**
 * Ready-made item types (as in 1Password): Wi-Fi, bank account, passport and more. The server only knows logins,
 * notes, cards, identities and SSH keys, so each is one of those with the right custom fields filled in for you.
 * Nothing marks an item as made from a template: Warden recognises one by its fields, so items made elsewhere with the
 * same fields get the same icon, and editing an item never breaks it.
 */
object Templates {
    data class Template(val id: String, val label: String, val type: ItemType, val fields: List<Pair<String, Int>>) {
        fun draft(): ItemDraft = ItemDraft(type = type, name = "", fields = fields.map { (n, t) -> ItemField(n, "", t) })
    }

    private const val TEXT = 0
    private const val HIDDEN = 1

    val all = listOf(
        Template("wifi", "Wi-Fi network", ItemType.NOTE, listOf("Network name" to TEXT, "Password" to HIDDEN, "Security" to TEXT)),
        Template("bank", "Bank account", ItemType.NOTE, listOf("Bank name" to TEXT, "Account holder" to TEXT, "Account type" to TEXT,
            "Account number" to HIDDEN, "Routing number" to TEXT, "SWIFT / BIC" to TEXT, "IBAN" to HIDDEN, "PIN" to HIDDEN)),
        Template("passport", "Passport", ItemType.IDENTITY, listOf("Issuing country" to TEXT, "Nationality" to TEXT,
            "Date of birth" to TEXT, "Issued on" to TEXT, "Expires on" to TEXT)),
        Template("license", "Driver's licence", ItemType.IDENTITY, listOf("Class" to TEXT, "Issued by" to TEXT,
            "Issued on" to TEXT, "Expires on" to TEXT)),
        Template("software", "Software licence", ItemType.NOTE, listOf("Product" to TEXT, "Version" to TEXT, "Licensed to" to TEXT,
            "Email" to TEXT, "Licence key" to HIDDEN, "Order number" to TEXT, "Purchased on" to TEXT)),
        Template("server", "Server", ItemType.LOGIN, listOf("Hostname" to TEXT, "Port" to TEXT, "Admin console" to TEXT)),
        Template("crypto", "Crypto wallet", ItemType.NOTE, listOf("Wallet name" to TEXT, "Recovery phrase" to HIDDEN,
            "Wallet address" to TEXT, "Wallet password" to HIDDEN, "Network" to TEXT)),
    )

    /** The template an item looks like it came from: same item type, and at least two of its fields by name. */
    fun of(item: VaultItem): Template? {
        if (item.fields.size < 2) return null
        val names = item.fields.map { it.name.trim().lowercase() }.toSet()
        return all.filter { it.type == item.type }
            .map { t -> t to t.fields.count { (n, _) -> n.lowercase() in names } }
            .filter { (t, hits) -> hits >= minOf(2, t.fields.size) && hits * 2 >= t.fields.size }
            .maxByOrNull { it.second }?.first
    }
}
