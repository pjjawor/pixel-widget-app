package com.pixelwidget.ui.settings.parts

import android.app.AlertDialog
import android.widget.LinearLayout
import android.widget.TextView
import com.pixelwidget.system.AppUpdate

/** Aktualizacja aplikacji z GitHuba. */
class UpdatePart(host: SettingsHost) : SettingsPart(host) {
    private var updating = false

    fun updatePart(root: LinearLayout) {
        val cur = AppUpdate.currentSha(a)
        root.addView(note("Zainstalowana wersja: " + AppUpdate.shortSha(cur) + (if (cur == "dev") " (zbudowana lokalnie)" else "")))
        val status = note(if (AppUpdate.knownNewer(a)) "Na GitHubie jest nowsza wersja." else "")
        root.addView(button("⬆ Sprawdź i zainstaluj aktualizację") { runUpdate(status) })
        root.addView(status)
        root.addView(note(
            "Aplikacja pobiera najnowszą wersję z publicznego repozytorium ${AppUpdate.REPO} (to samo APK, które buduje GitHub po każdej zmianie) " +
                "i otwiera systemowy instalator. Android zawsze pyta „Zainstalować?” — aplikacje spoza Sklepu Play nie mogą tego pominąć. " +
                "Ustawienia i widgety zostają."
        ))
    }

    private fun runUpdate(status: TextView) {
        if (updating) return
        if (!AppUpdate.canInstall(a)) {
            AlertDialog.Builder(a).setTitle("Jedno pozwolenie")
                .setMessage("Żeby aplikacja mogła sama się aktualizować, włącz na następnym ekranie „Zezwalaj z tego źródła”. Potem wróć i dotknij przycisku jeszcze raz.")
                .setPositiveButton("Otwórz") { _, _ -> AppUpdate.askInstallPermission(a) }
                .setNegativeButton("Anuluj", null).show()
            return
        }
        updating = true
        status.text = "Sprawdzam GitHuba…"
        Thread {
            try {
                val r = AppUpdate.check(a)
                if (!AppUpdate.isNewer(a, r)) {
                    a.runOnUiThread { status.text = "Masz najnowszą wersję (${AppUpdate.shortSha(r.sha)} z ${r.date})."; updating = false }
                    return@Thread
                }
                a.runOnUiThread { status.text = "Pobieram wersję ${AppUpdate.shortSha(r.sha)} z ${r.date}…" }
                val apk = AppUpdate.download(a, r) { pct -> a.runOnUiThread { status.text = "Pobieram wersję ${AppUpdate.shortSha(r.sha)}: $pct%" } }
                a.runOnUiThread { status.text = "Otwieram instalator — dotknij „Zainstaluj” / „Aktualizuj”." }
                AppUpdate.install(a, apk)
            } catch (t: Throwable) {
                a.runOnUiThread { status.text = "Nie udało się: " + (t.message ?: t.javaClass.simpleName) }
            } finally {
                updating = false
            }
        }.start()
    }

    /** Raz na kilka godzin sprawdza w tle, czy jest nowa wersja (dla paska na ekranie ustawień). */
    fun checkUpdateQuietly() {
        if (System.currentTimeMillis() - AppUpdate.lastCheckAt(a) < 3 * 3600_000L) return
        Thread {
            try {
                AppUpdate.check(a)
                a.runOnUiThread { if (!a.isFinishing && host.kind == null && host.page == null && AppUpdate.knownNewer(a)) host.rebuild() }
            } catch (_: Throwable) {}
        }.start()
    }
}
