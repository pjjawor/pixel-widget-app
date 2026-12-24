package com.pixelwidget

import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import java.io.File
import java.util.regex.Pattern

/** Wspólne narzędzia testów na emulatorze: zrzuty, polecenia powłoki, dziennik wyników. */
object Device {
    val ins: Instrumentation get() = InstrumentationRegistry.getInstrumentation()
    val app: Context get() = ins.targetContext.applicationContext
    val ui: UiDevice by lazy { UiDevice.getInstance(ins) }
    val out: File by lazy { File(app.getExternalFilesDir(null), "emulator").apply { mkdirs() } }

    fun arg(name: String): String? = InstrumentationRegistry.getArguments().getString(name)
    fun sh(cmd: String): String = ui.executeShellCommand(cmd)

    fun log(line: String) { android.util.Log.i("PixelTest", line); File(out, "wyniki.txt").appendText(line + "\n") }

    /** Zrzut całego ekranu telefonu (z paskiem stanu i klawiaturą). */
    fun shot(name: String) {
        ui.waitForIdle(1500)
        val b = ins.uiAutomation.takeScreenshot() ?: return
        save(b, name); b.recycle()
    }
    fun save(b: Bitmap, name: String) { File(out, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }

    fun start(i: Intent, waitMs: Long = 1500) { app.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); ui.waitForIdle(3000); Thread.sleep(waitMs) }

    fun waitFor(what: String, ms: Long = 20_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!ok()) { if (System.currentTimeMillis() > end) { shot("blad_" + what.filter { it.isLetterOrDigit() }.take(20)); throw AssertionError("Nie doczekano się: $what") }; Thread.sleep(100) }
    }
    /** Bez względu na wielkość liter: przyciski systemowych okien bywają pisane wersalikami. */
    private fun containing(text: String) = By.text(Pattern.compile(".*" + Pattern.quote(text) + ".*", Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE or Pattern.DOTALL))
    fun seen(text: String) = ui.hasObject(containing(text))
    /** Napisy i pola z ekranu, także zabezpieczonego przed zrzutem (np. okno PIN-u). */
    fun screenText(): String = java.io.ByteArrayOutputStream().also { ui.dumpWindowHierarchy(it) }.toString("UTF-8")
        .let { x -> Regex("(text|resource-id|package)=\"([^\"]+)\"").findAll(x).map { it.groupValues[2] }.filter { "systemui" !in it }.distinct().joinToString(" | ").take(600) }
    /** Dotyka pierwszego pola tekstowego na ekranie, żeby pisanie z klawiatury trafiło do niego. */
    fun focusField() { ui.wait(androidx.test.uiautomator.Until.findObject(By.clazz("android.widget.EditText")), 5000)?.click(); Thread.sleep(300) }
    fun tap(text: String) = ui.findObject(containing(text)).click()
}
