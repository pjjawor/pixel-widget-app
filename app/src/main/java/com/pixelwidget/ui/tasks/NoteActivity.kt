package com.pixelwidget.ui.tasks

import android.app.Activity
import android.os.Bundle
import android.widget.EditText
import com.pixelwidget.core.Toaster
import com.pixelwidget.data.tasks.SheetSync
import com.pixelwidget.data.tasks.TaskRepo
import com.pixelwidget.nav.Extra
import com.pixelwidget.ui.kit.Ui
import com.pixelwidget.widget.Updater

/**
 * Nowa / edytowana notatka. Zapis: zawsze w telefonie, a do tego (zależnie od ustawień)
 * w Google Tasks (lista „Notatki”) i/lub w Google Keep (Keep otwiera się z gotową notatką).
 */
class NoteActivity : Activity() {
    private lateinit var title: EditText
    private lateinit var body: EditText
    private var noteId: String? = null
    private var existing: TaskRepo.T? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val index = intent.getIntExtra(Extra.NOTE_INDEX, -1)
        existing = if (index >= 0) TaskRepo.localNotes(this).getOrNull(index) else null
        // id ustalone przy otwarciu — zmiany z arkusza w międzyczasie nie przesuną nas na inną notatkę
        noteId = if (index >= 0) SheetSync.list(this, "note").getOrNull(index)?.id else null
        val keep = TaskRepo.notesKeep(this)
        val ui = Ui(this)
        title = ui.field("Tytuł", existing?.title ?: "")
        body = ui.field("Treść", existing?.notes ?: "", lines = 8)
        setContentView(ui.screen {
            addView(ui.title(if (existing == null) "Nowa notatka" else "Notatka"))
            addView(ui.hint("Zapis: telefon" + (if (toGoogle()) " + Google Tasks" else "") + (if (keep) " + Google Keep" else "")))
            addView(title, ui.lp(12))
            addView(body, ui.lp(8))
            addView(ui.button("Zapisz", primary = true) { save() }, ui.lp(14))
            if (keep) addView(ui.button("Otwórz w Keep") { if (texts().any { it.isNotEmpty() }) openKeep() }, ui.lp(8))
            if (existing != null) addView(ui.button("Usuń") { delete() }, ui.lp(8))
        })
        title.requestFocus()
    }

    private fun toGoogle() = TaskRepo.notesGoogle(this) && TaskRepo.signedIn(this)

    /** Tytuł i treść; pusty tytuł = pierwszy wiersz treści. */
    private fun texts(): List<String> {
        val b = body.text.toString().trim()
        return listOf(title.text.toString().trim().ifEmpty { b.lineSequence().first().take(40) }, b)
    }

    private fun openKeep() { val (t, b) = texts(); startActivity(TaskRepo.keepIntent(this, t, b)) }

    private fun save() {
        val (t, b) = texts()
        if (t.isEmpty() && b.isEmpty()) { finish(); return }
        SheetSync.saveNote(this, noteId, t, b, origTitle = existing?.title, origBody = existing?.notes)
        if (existing == null) {
            if (toGoogle()) TaskRepo.pushNoteToGoogle(applicationContext, t, b)
            if (TaskRepo.notesKeep(this)) { Toaster.show(this, "Zapisano. Otwieram Keep…"); openKeep() }
        }
        Updater.updateAll(this)
        finish()
    }

    private fun delete() {
        noteId?.let { SheetSync.deleteNote(this, it) }
        Updater.updateAll(this)
        finish()
    }
}
