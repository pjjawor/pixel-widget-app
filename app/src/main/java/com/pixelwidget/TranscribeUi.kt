package com.pixelwidget

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.ScrollView
import android.widget.TextView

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

    /** Transkrypcja z oknem postępu. [split] — plik z osobnymi kanałami Ty / rozmówca. */
    fun transcribe(a: Activity, uri: Uri, name: String, split: Boolean, done: () -> Unit = {}) {
        if (!Transcriber.supported(a)) { Toaster.show(a, "Transkrypcja wymaga Androida 13+ i usługi rozpoznawania mowy (Google)"); return }
        if (a.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            a.requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 62); Toaster.show(a, "Zezwól na mikrofon (potrzebny usłudze rozpoznawania mowy) i spróbuj ponownie"); return
        }
        val d = a.resources.displayMetrics.density
        val tv = TextView(a).apply { text = if (split) "Rozpoznaję: najpierw Ty, potem rozmówca…" else "Rozpoznaję mowę…"; textSize = 15f; setPadding((22 * d).toInt(), (12 * d).toInt(), (22 * d).toInt(), (4 * d).toInt()) }
        var job: Transcriber.Job? = null
        val dlg = AlertDialog.Builder(a).setTitle("Zamieniam na tekst").setView(ScrollView(a).apply { addView(tv) })
            .setNegativeButton("Przerwij") { _, _ -> job?.cancel?.invoke() }.setCancelable(false).show()
        job = Transcriber.runFull(a, uri, split, { partial -> a.runOnUiThread { tv.text = partial } }) { text, err ->
            a.runOnUiThread {
                try { dlg.dismiss() } catch (_: Throwable) {}
                if (text != null) { Transcriber.set(a, name, text); if (!a.isFinishing) show(a, name, text); done() }
                else Toaster.show(a, err ?: "Nie udało się")
            }
        }
    }
}
