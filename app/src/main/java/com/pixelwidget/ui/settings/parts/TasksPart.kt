package com.pixelwidget.ui.settings.parts

import android.app.AlertDialog
import android.widget.EditText
import android.widget.LinearLayout
import com.pixelwidget.data.tasks.SheetSync
import com.pixelwidget.data.tasks.TaskRepo
import com.pixelwidget.nav.Screen
import com.pixelwidget.widget.Updater

/** Zadania i notatki: Google Tasks, Keep, Arkusz. */
class TasksPart(host: SettingsHost) : SettingsPart(host) {
    fun tasksSection(root: LinearLayout) {
        if (host.kind?.blocks == true) root.addView(header("Zadania i notatki"))
        root.addView(switchRow("Zadania z Google Tasks (inaczej: lista w telefonie)", TaskRepo.googleTasks(a)) {
            TaskRepo.setGoogleTasks(a, it); Thread { TaskRepo.sync(a.applicationContext); Updater.updateAll(a.applicationContext) }.start(); apply()
        })
        root.addView(switchRow("Notatki: zapisuj w Google Keep", TaskRepo.notesKeep(a)) { TaskRepo.setNotesKeep(a, it); apply() })
        root.addView(switchRow("Notatki: synchronizuj przez Google Tasks (lista „Notatki”)", TaskRepo.notesGoogle(a)) {
            TaskRepo.setNotesGoogle(a, it); Thread { TaskRepo.sync(a.applicationContext); Updater.updateAll(a.applicationContext) }.start(); apply()
        })
        root.addView(note("Keep nie udostępnia notatek innym aplikacjom (dla kont prywatnych), więc widget je tam zapisuje, ale pokazuje notatki z telefonu lub z Google Tasks."))
        if (TaskRepo.usesGoogle(a)) {
            if (TaskRepo.signedIn(a)) {
                root.addView(note("Połączono z Google." + TaskRepo.lastError(a).let { if (it.isNotEmpty()) " Ostatni błąd: $it" else "" }))
                root.addView(button("Synchronizuj teraz") {
                    Thread { TaskRepo.sync(a.applicationContext); Updater.updateAll(a.applicationContext); a.runOnUiThread { apply() } }.start()
                })
                root.addView(button("Odłącz konto Google") { TaskRepo.signOut(a); apply() })
            } else {
                root.addView(button("Połącz z Google (Tasks)") {
                    TaskRepo.signIn(a) { ok, msg ->
                        toast(if (ok) "Połączono z Google" else "Nie udało się: $msg")
                        apply()
                    }
                })
                if (TaskRepo.lastError(a).isNotEmpty()) root.addView(note("Błąd: ${TaskRepo.lastError(a)}"))
                root.addView(note(
                    "Jednorazowa konfiguracja (aplikacja nie jest w Sklepie Play, więc potrzebuje własnego identyfikatora Google):\n" +
                        "1. console.cloud.google.com → nowy projekt.\n" +
                        "2. Interfejsy API → włącz „Google Tasks API”.\n" +
                        "3. Ekran zgody OAuth → Zewnętrzny → dodaj swój adres Gmail jako użytkownika testowego.\n" +
                        "4. Dane logowania → Utwórz identyfikator klienta OAuth → Android: pakiet com.pixelwidget, " +
                        "SHA-1 88:DC:19:44:FA:84:1B:67:18:2E:A2:E0:28:EE:62:E1:12:89:82:98.\n" +
                        "5. Wróć tutaj i dotknij „Połącz z Google”."
                ))
            }
        }
        root.addView(button("Edytuj zadania") { a.startActivity(Screen.TODO.intent(a)) })
        root.addView(button("Nowa notatka") { a.startActivity(Screen.NOTE.intent(a)) })
        sheetSection(root)
    }

    /** Arkusz Google (Apps Script): notatki i zadania z telefonu w arkuszu i z powrotem, także bez internetu. */
    private fun sheetSection(root: LinearLayout) {
        root.addView(header("Arkusz Google (notatki i zadania)"))
        val on = SheetSync.enabled(a)
        if (on) {
            val last = SheetSync.lastSync(a)
            val pend = SheetSync.pendingCount(a)
            val err = SheetSync.lastError(a)
            root.addView(note(
                (if (last > 0) "✓ Ostatnia synchronizacja: " + android.text.format.DateFormat.format("d.MM HH:mm", last) else "Jeszcze nie zsynchronizowano") +
                    (if (pend > 0) " · w kolejce: $pend zmian (wyślę, gdy będzie internet)" else " · wszystko wysłane") +
                    (if (err != null) "\n⚠ $err" else "")))
            root.addView(button("Synchronizuj teraz") {
                toast("Synchronizuję…")
                Thread {
                    val e = SheetSync.syncNow(a.applicationContext)
                    a.runOnUiThread { toast(e ?: "Gotowe — arkusz i telefon są zgodne"); apply() }
                }.start()
            })
            root.addView(button("Skopiuj skrypt jeszcze raz") { copyScript() })
            root.addView(button("Odłącz arkusz") {
                AlertDialog.Builder(a).setTitle("Odłączyć arkusz?").setMessage("Notatki i zadania zostaną w telefonie i w arkuszu, ale przestaną się synchronizować.")
                    .setPositiveButton("Odłącz") { _, _ -> SheetSync.setUrl(a, ""); apply() }.setNegativeButton("Anuluj", null).show()
            })
        } else {
            root.addView(note("Notatki i zadania z telefonu trafią do Twojego arkusza (karty „Zadania” i „Notatki”) i wrócą z niego — także zmiany wpisane w arkuszu. " +
                "Bez internetu wszystko działa normalnie, a zmiany wyślą się później. Szybkie zmiany na kilku urządzeniach nie nadpisują się nawzajem."))
            root.addView(note("1. Utwórz pusty arkusz w Dysku Google.\n2. Rozszerzenia → Apps Script → wklej skrypt (przycisk niżej) → Zapisz.\n" +
                "3. Wdróż → Nowe wdrożenie → Aplikacja internetowa; „Wykonuj jako: Ja”, „Kto ma dostęp: Każdy” → Wdróż → zezwól.\n4. Skopiuj adres aplikacji internetowej i wklej go tutaj."))
            root.addView(button("1) Skopiuj skrypt (z Twoim kluczem)") { copyScript() })
            root.addView(button("2) Wklej adres wdrożenia…") {
                val e = android.widget.EditText(a).apply { hint = "https://script.google.com/macros/s/…/exec"; setSingleLine() }
                val clip = (a.getSystemService(android.content.ClipboardManager::class.java))?.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                if (clip.startsWith("https://script.google.com/")) e.setText(clip)
                AlertDialog.Builder(a).setTitle("Adres aplikacji internetowej").setView(LinearLayout(a).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(e, LinearLayout.LayoutParams(-1, -2)) })
                    .setPositiveButton("Połącz") { _, _ ->
                        val u = e.text.toString().trim()
                        if (!u.startsWith("https://script.google.com/")) { toast("To nie wygląda na adres Apps Script (…/exec)"); return@setPositiveButton }
                        toast("Sprawdzam adres…")
                        Thread {
                            val err = SheetSync.test(a.applicationContext, u)
                            if (err == null) { SheetSync.setUrl(a.applicationContext, u); SheetSync.syncNow(a.applicationContext) }
                            a.runOnUiThread { toast(err ?: "Połączono z arkuszem ✓"); apply() }
                        }.start()
                    }.setNegativeButton("Anuluj", null).show()
            })
        }
    }

    private fun copyScript() {
        val s = SheetSync.script(a)
        a.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(android.content.ClipData.newPlainText("Apps Script", s))
        toast("Skrypt skopiowany — wklej go w Apps Script")
    }
}
