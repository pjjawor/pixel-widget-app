package com.pixelwidget.ui.recording

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.ScrollView
import android.widget.TextView
import com.pixelwidget.core.Toaster
import com.pixelwidget.data.recording.Transcriber

/** Wspólne okna transkrypcji dla Dyktafonu, nagrań rozmów i nagrań ekranu. */
object TranscribeUi {
    fun show(a: Activity, name: String, tx: String) {
        val d = a.resources.displayMetrics.density
        val tv = TextView(a).apply { text = tx; textSize = 16f; setTextIsSelectable(true); setPadding((22 * d).toInt(), (12 * d).toInt(), (22 * d).toInt(), (4 * d).toInt()) }
        AlertDialog.Builder(a).setTitle(name.substringBeforeLast('.')).setView(ScrollView(a).apply { addView(tv) })
            .setPositiveButton("Kopiuj") { _, _ ->
                a.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Transkrypcja", tx)); Toaster.show(a, "Skopiowano")
            }
            .setNeutralButton("Udostępnij") { _, _ -> try { a.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, tx), "Udostępnij tekst")) } catch (_: Throwable) {} }
            .setNegativeButton("Zamknij", null).show()
    }

    /**
     * Transkrypcja z oknem postępu. [split] — plik z osobnymi kanałami Ty / rozmówca.
     * Gdy musiałby zostać użyty słabszy model na telefonie (brak internetu), najpierw pyta.
     */
    fun transcribe(a: Activity, uri: Uri, name: String, split: Boolean, done: () -> Unit = {}) {
        if (!Transcriber.supported(a)) { Toaster.show(a, "Transkrypcja wymaga Androida 13+ i usługi rozpoznawania mowy (Google)"); return }
        if (a.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            a.requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 62); Toaster.show(a, "Zezwól na mikrofon (potrzebny usłudze rozpoznawania mowy) i spróbuj ponownie"); return
        }
        if (Transcriber.willUseLocal(a)) askLocal(a, uri, name, split, false, done)
        else start(a, uri, name, split, false, done)
    }

    /** Ostrzeżenie: bez internetu — słabszy model na telefonie. */
    private fun askLocal(a: Activity, uri: Uri, name: String, split: Boolean, midway: Boolean, done: () -> Unit) {
        if (a.isFinishing) return
        val off = !Transcriber.online(a)
        val msg = (if (midway) "Połączenie z internetem przerwało się w trakcie. " else "") +
            (if (off) "Masz wyłączoną opcję „Dokładniejsza transkrypcja przez internet”, więc użyję modelu na telefonie. "
             else "Nie ma internetu, więc mogę użyć tylko modelu na telefonie. ") +
            "Jest on wyraźnie słabszy — tekst może mieć sporo błędów (przekręcone albo zmyślone słowa).\n\n" +
            "Najlepiej włącz internet i spróbuj ponownie."
        AlertDialog.Builder(a).setTitle("⚠ Gorsza jakość transkrypcji")
            .setMessage(msg)
            .setPositiveButton(if (off) "Włącz opcję i internet" else "Włącz internet") { _, _ ->
                if (off) Transcriber.setOnline(a, true)
                try { a.startActivity(Intent(android.provider.Settings.Panel.ACTION_INTERNET_CONNECTIVITY)) } catch (_: Throwable) {}
                Toaster.show(a, "Po włączeniu internetu dotknij „Zamień na tekst” jeszcze raz")
            }
            .setNeutralButton("Kontynuuj lokalnie") { _, _ -> start(a, uri, name, split, true, done) }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    private fun start(a: Activity, uri: Uri, name: String, split: Boolean, allowLocal: Boolean, done: () -> Unit) {
        val d = a.resources.displayMetrics.density
        val tv = TextView(a).apply { text = if (split) "Rozpoznaję: najpierw Ty, potem rozmówca…" else "Rozpoznaję mowę…"; textSize = 15f; setPadding((22 * d).toInt(), (12 * d).toInt(), (22 * d).toInt(), (4 * d).toInt()) }
        var job: Transcriber.Job? = null
        val dlg = AlertDialog.Builder(a).setTitle(if (allowLocal) "Zamieniam na tekst (na telefonie)" else "Zamieniam na tekst").setView(ScrollView(a).apply { addView(tv) })
            .setNegativeButton("Przerwij") { _, _ -> job?.cancel?.invoke() }.setCancelable(false).show()
        job = Transcriber.runFull(a, uri, split, allowLocal, { partial -> a.runOnUiThread { tv.text = partial } }) { text, err ->
            a.runOnUiThread {
                try { dlg.dismiss() } catch (_: Throwable) {}
                when {
                    text != null -> {
                        val t = if (allowLocal) "⚠ Rozpoznane modelem na telefonie (bez internetu) — może zawierać błędy.\n\n$text" else text
                        Transcriber.set(a, name, t); if (!a.isFinishing) show(a, name, t); done()
                    }
                    err == Transcriber.NEEDS_LOCAL -> askLocal(a, uri, name, split, true, done)
                    else -> Toaster.show(a, err ?: "Nie udało się")
                }
            }
        }
    }
}
