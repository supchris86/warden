/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import com.williamsfyi.warden.ui.GeneratorScreen
import com.williamsfyi.warden.ui.Page
import com.williamsfyi.warden.ui.VaultScreens
import com.williamsfyi.warden.ui.WardenRoot
import com.williamsfyi.warden.ui.WardenTheme
import com.williamsfyi.warden.vault.Card
import com.williamsfyi.warden.vault.Folder
import com.williamsfyi.warden.vault.ItemField
import com.williamsfyi.warden.vault.ItemType
import com.williamsfyi.warden.vault.ItemUri
import com.williamsfyi.warden.vault.Login
import com.williamsfyi.warden.vault.Vault
import com.williamsfyi.warden.vault.VaultItem
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renders Warden's main screens with made-up data to PNGs (build/screens), for checking the look in CI.
 * Run with -Dwarden.screens=true; otherwise it does nothing.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-night-xxhdpi")
class ScreensTest {
    @get:Rule val compose = createComposeRule()

    private val enabled = System.getProperty("warden.screens") == "true"
    private val out = File(System.getProperty("warden.screensDir") ?: "build/screens").apply { mkdirs() }

    private fun login(id: String, name: String, user: String, site: String, fav: Boolean = false, totp: String? = null, date: String = "2026-12-20") =
        VaultItem(id, null, "f1".takeIf { id.endsWith("1") }, ItemType.LOGIN, name, null, fav, false, "${date}T10:00:00Z", "2026-01-01T00:00:00Z", false,
            login = Login(user, "correct-horse-battery", totp, listOf(ItemUri("https://$site", null)), 0, null),
            fields = if (id == "a1") listOf(ItemField("Recovery PIN", "4821", 1)) else emptyList())

    private val vault = Vault(
        items = listOf(
            login("a1", "Example Bank", "alex@example.com", "bank.example", fav = true, totp = "JBSWY3DPEHPK3PXP", date = "2026-12-26"),
            login("a2", "Home Wi-Fi", "", "router.local", fav = true, date = "2026-12-10"),
            login("a3", "Streaming", "alex@example.com", "stream.example", totp = "JBSWY3DPEHPK3PXQ", date = "2026-12-24"),
            login("a4", "Photos", "alex", "photos.example", date = "2026-12-22"),
            login("a5", "Code host", "alex-dev", "code.example", totp = "JBSWY3DPEHPK3PXR", date = "2026-12-21"),
            VaultItem("c1", null, null, ItemType.CARD, "Travel card", null, false, false, "2026-12-15T10:00:00Z", null, false,
                card = Card("Alex Doe", "Visa", "4111111111111111", "08", "2029", "123")),
            VaultItem("n1", null, null, ItemType.NOTE, "Server notes", "Backups run nightly at 2:00.\nCheck the disk monthly.", false, false, "2026-12-01T10:00:00Z", null, false),
        ),
        folders = listOf(Folder("f1", "Finance"), Folder("f2", "Home")),
        organizations = emptyList(), email = "alex@example.com", name = "Alex Doe",
    )

    private fun shot(name: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        if (!enabled) return
        compose.setContent { WardenTheme { content() } }
        compose.waitForIdle()
        val bmp = compose.onRoot().captureToImage().asAndroidBitmap()
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private val warden by lazy { (ApplicationProvider.getApplicationContext<WardenApp>()).warden }
    private val unlocked get() = Screen.Unlocked(vault, lastSync = System.currentTimeMillis() - 120_000)

    @Test fun home() = shot("1-home") { VaultScreens(warden, unlocked) }
    @Test fun list() = shot("2-list") { VaultScreens(warden, unlocked, Page.Browse("all")) }
    @Test fun codes() = shot("3-codes") { VaultScreens(warden, unlocked, Page.Browse("codes")) }
    @Test fun item() = shot("4-item") { VaultScreens(warden, unlocked, Page.Item("a1")) }
    @Test fun settings() = shot("5-settings") { VaultScreens(warden, unlocked, Page.Settings) }
    private fun genMode(m: Int) = ApplicationProvider.getApplicationContext<WardenApp>()
        .getSharedPreferences("generator", android.content.Context.MODE_PRIVATE).edit().putInt("mode", m).commit()
    @Test fun generator() { genMode(0); shot("6-generator") { GeneratorScreen(warden, onBack = {}) } }
    @Test fun generatorPassphrase() { genMode(1); shot("6b-generator-passphrase") { GeneratorScreen(warden, onBack = {}) } }
    @Test fun generatorPin() { genMode(3); shot("6c-generator-pin") { GeneratorScreen(warden, onBack = {}) } }
    @Test fun generatorUsername() { genMode(2); shot("6d-generator-username") { GeneratorScreen(warden, onBack = {}) } }
    @Test fun signIn() = shot("7-signin") { WardenRoot(warden, Screen.SignIn("https://vault.example.com", "alex@example.com")) }
    @Test fun locked() = shot("8-locked") { WardenRoot(warden, Screen.Locked("alex@example.com", "https://vault.example.com")) }
    @Test fun health() = shot("9-health") { VaultScreens(warden, unlocked, Page.Health) }
}
