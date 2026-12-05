package com.pixelwidget

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Nowa / edytowana notatka. Zapis: zawsze w telefonie, a do tego (zależnie od ustawień)
 * w Google Tasks (lista „Notatki”) i/lub w Google Keep (Keep otwiera się z gotową notatką).
 */
class NoteActivity : Activity() {
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val index = intent.getIntExtra(EXTRA_INDEX, -1)
        val existing = if (index >= 0) TaskRepo.localNotes(this).getOrNull(index) else null
        // id ustalone przy otwarciu — zmiany z arkusza w międzyczasie nie przesuną nas na inną notatkę
        val noteId = if (index >= 0) SheetSync.list(this, "note").getOrNull(index)?.id else null
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(16))
            setBackgroundColor(Color.parseColor("#1B1424"))
        }
        root.addView(TextView(this).apply { text = if (existing == null) "Nowa notatka" else "Notatka"; textSize = 22f; setTextColor(Color.WHITE) })
        val keep = TaskRepo.notesKeep(this)
        val google = TaskRepo.notesGoogle(this) && TaskRepo.signedIn(this)
        root.addView(TextView(this).apply {
            text = "Zapis: telefon" + (if (google) " + Google Tasks" else "") + (if (keep) " + Google Keep" else "")
            textSize = 13f; setTextColor(Color.parseColor("#B8A9CC")); setPadding(0, dp(4), 0, dp(10))
        })
        val title = EditText(this).apply { hint = "Tytuł"; setText(existing?.title ?: ""); setTextColor(Color.WHITE); setHintTextColor(Color.GRAY); setSingleLine() }
        val body = EditText(this).apply {
            hint = "Treść"; setText(existing?.notes ?: ""); setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
            minLines = 6; gravity = Gravity.TOP
        }
        root.addView(title)
        root.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        if (existing != null) row.addView(Button(this).apply {
            text = "Usuń"; isAllCaps = false
            setOnClickListener { noteId?.let { SheetSync.deleteNote(this@NoteActivity, it) }; Updater.updateAll(this@NoteActivity); finish() }
        })
        if (keep) row.addView(Button(this).apply {
            text = "Do Keep"; isAllCaps = false
            setOnClickListener {
                val t = title.text.toString().trim()
                val b = body.text.toString().trim()
                if (t.isEmpty() && b.isEmpty()) return@setOnClickListener
                startActivity(TaskRepo.keepIntent(this@NoteActivity, t, b))
            }
        })
        row.addView(Button(this).apply {
            text = "Zapisz"; isAllCaps = false
            setOnClickListener {
                var t = title.text.toString().trim()
                val b = body.text.toString().trim()
                if (t.isEmpty() && b.isEmpty()) { finish(); return@setOnClickListener }
                if (t.isEmpty()) t = b.lineSequence().first().take(40)
                SheetSync.saveNote(this@NoteActivity, noteId, t, b, origTitle = existing?.title, origBody = existing?.notes)
                if (google && existing == null) TaskRepo.pushNoteToGoogle(applicationContext, t, b)
                Updater.updateAll(this@NoteActivity)
                if (keep && existing == null) {
                    Toast.makeText(this@NoteActivity, "Zapisano. Otwieram Keep…", Toast.LENGTH_SHORT).show()
                    startActivity(TaskRepo.keepIntent(this@NoteActivity, t, b))
                }
                finish()
            }
        })
        root.addView(row)
        setContentView(ScrollView(this).apply { addView(root) })
        title.requestFocus()
    }

    companion object {
        const val EXTRA_INDEX = "com.pixelwidget.NOTE_INDEX"
    }
}
