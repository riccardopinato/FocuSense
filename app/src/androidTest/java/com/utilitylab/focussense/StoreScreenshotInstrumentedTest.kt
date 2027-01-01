package com.utilitylab.focussense

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class StoreScreenshotInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val app = inst.targetContext
    private fun show(label: String, scroll: Boolean = false) {
        rule.waitUntil(20_000L) { rule.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        val node = rule.onNodeWithText(label)
        if (scroll) node.performScrollTo()
        node.assertIsDisplayed()
    }
    private fun tap(label: String, scroll: Boolean = false) {
        rule.waitUntil(20_000L) { rule.onAllNodes(hasText(label) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        val node = rule.onNode(hasText(label) and hasClickAction())
        if (scroll) node.performScrollTo()
        node.assertIsDisplayed().assertIsEnabled().performClick()
    }
    private fun capture(file: String) {
        rule.waitForIdle()
        inst.waitForIdleSync()
        val state = android.os.ParcelFileDescriptor.AutoCloseInputStream(
            inst.uiAutomation.executeShellCommand("settings get global airplane_mode_on; settings get global wifi_on; cmd wifi status")
        ).bufferedReader().use { it.readText().lineSequence().map { line -> line.trim() }.toList() }
        check(state.getOrNull(0) == "1" && state.getOrNull(1) in setOf("0", "3") && "Wifi is disabled" in state) { "Emulator offline state changed" }
        val root = requireNotNull(inst.uiAutomation.rootInActiveWindow)
        check(root.packageName?.toString() == app.packageName) { "Unexpected foreground window" }
        val nodes = java.util.ArrayDeque<android.view.accessibility.AccessibilityNodeInfo>()
        nodes.add(root)
        val forbidden = Regex("^(Imposta PIN|Conferma PIN|Autorizza notifiche|Salvataggio non confermato|Sessione non avviata|Test Ad|Test ad|AdChoices|Privacy choices|Consent required|Manage your privacy preferences|Le tue scelte sulla privacy|Lettura dello storico…|Lettura dello storico in corso…)$", RegexOption.IGNORE_CASE)
        val emailPattern = Regex("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")
        var count = 0
        while (nodes.isNotEmpty()) {
            check(++count <= 2048) { "Accessibility tree too large" }
            val node = nodes.removeFirst()
            val label = node.text?.toString().orEmpty().trim()
            val desc = node.contentDescription?.toString().orEmpty().trim()
            check(!node.isPassword && node.className?.toString() != "android.webkit.WebView") { "Unexpected secure or web overlay" }
            check(!forbidden.matches(label) && !forbidden.matches(desc)) { "Unexpected dialog or ad state" }
            check(!emailPattern.containsMatchIn(label) && !emailPattern.containsMatchIn(desc)) { "Unexpected address" }
            check(!label.startsWith("Storico non disponibile") && !label.startsWith("Storico non aggiornato") && !label.startsWith("Aggiornamento storico")) { "History not current" }
            for (i in 0 until node.childCount) node.getChild(i)?.let { nodes.add(it) }
        }
        val bitmap = requireNotNull(inst.uiAutomation.takeScreenshot())
        try {
            check(bitmap.width == 1080 && bitmap.height == 1920)
            val dir = File(app.filesDir, "store-screens")
            check(dir.exists() || dir.mkdirs())
            File(dir, "$file.png").outputStream().use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
            }
        } finally { bitmap.recycle() }
    }
    private fun emulatorOnly() {
        check(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish"))
        check(!File(app.filesDir, "store-screens").exists())
    }

    @Test fun captureActualScreens() {
        emulatorOnly()
        ActivityScenario.launch(MainActivity::class.java).use {
            show("Proteggi il tuo focus")
            capture("01-onboarding")
            tap("Continua")
            show("Impara le condizioni migliori")
            tap("Continua")
            show("Costruisci il tuo Sanctuary")
            capture("02-sanctuary-intro")
            tap("Inizia con FocuSense")
            show("Avvia Focus Core")
            tap("Storico")
            show("Nessuna sessione salvata.")
            show("0 sessioni salvate")
            tap("Home")
            show("Avvia Focus Core")
            capture("03-home")
            tap("Analisi")
            show("Ambiente, disciplina e focus percepito restano separati")
            capture("04-analytics")
            tap("Sanctuary")
            show("Il tuo archivio permanente di concentrazione")
            capture("05-sanctuary")
            tap("Storico")
            show("Nessuna sessione salvata.")
            show("0 sessioni salvate")
            capture("06-history")
        }
    }
}
