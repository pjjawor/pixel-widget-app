package com.pixelwidget.ui.tasks

import android.app.Activity
import android.graphics.Paint
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import com.pixelwidget.data.tasks.SheetSync
import com.pixelwidget.data.tasks.TaskRepo
import com.pixelwidget.data.tasks.Todo
import com.pixelwidget.ui.kit.Ui
import com.pixelwidget.widget.Updater

/** Lista zadań: w telefonie (dodawanie, odhaczanie, usuwanie, kolejność) albo z Google Tasks. */
class TodoActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var list: LinearLayout
    private lateinit var input: EditText
    private val google by lazy { TaskRepo.googleTasks(this) && TaskRepo.signedIn(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        list = ui.vbox()
        input = ui.field("Nowe zadanie").apply {
            imeOptions = EditorInfo.IME_ACTION_DONE
            setOnEditorActionListener { _, _, _ -> add(); true }
        }
        setContentView(ui.screen {
            addView(ui.title(if (google) "Google Tasks" else "Do zrobienia"))
            if (!google) addView(ui.hint("Dotknięcie zadania na widgecie też je odhacza."))
            addView(ui.hbox().apply {
                addView(input, ui.weight())
                addView(ui.button("Dodaj", primary = true) { add() }, ui.lp(0, WRAP).apply { leftMargin = ui.dp(8) })
            }, ui.lp(12))
            addView(list, ui.lp(10))
            if (google) packageManager.getLaunchIntentForPackage("com.google.android.apps.tasks")?.let { app ->
                addView(ui.button("Otwórz Google Tasks") { startActivity(app) }, ui.lp(16))
            }
        })
        rebuild()
        if (google) Thread { TaskRepo.sync(applicationContext); runOnUiThread { if (!isFinishing) rebuild() } }.start()
        else if (list.childCount == 0) input.requestFocus()
    }

    private fun add() {
        val t = input.text.toString().trim()
        if (t.isEmpty()) return
        input.setText("")
        if (google) { TaskRepo.addTask(this, t); list.postDelayed({ if (!isFinishing) rebuild() }, 1500) }
        else { Todo.add(this, t); changed() }
    }

    /** Po każdej zmianie: lista od nowa z magazynu (z ewentualnymi zmianami z arkusza). */
    private fun changed() {
        rebuild()
        Updater.updateAll(this)
    }

    private fun rebuild() {
        list.removeAllViews()
        if (google) for (t in TaskRepo.tasks(this)) row(t.title, t.done) { TaskRepo.toggle(this, t.key) }
        else localRows()
        if (list.childCount == 0) list.addView(ui.hint("Lista jest pusta. Wpisz pierwsze zadanie powyżej.", size = 15f))
    }

    private fun localRows() {
        val items = Todo.load(this)
        for ((i, t) in items.withIndex()) row(
            t.text, t.done,
            ui.link("↑", if (i == 0) Ui.LINE else Ui.ACCENT) { if (i > 0) { Todo.move(this, t.id, -1); changed() } }.apply { textSize = 18f; contentDescription = "Wyżej: ${t.text}" },
            ui.link("✕", Ui.DIM) { Todo.delete(this, t.id); changed() }.apply { textSize = 16f; contentDescription = "Usuń: ${t.text}" },
        ) { Todo.setDone(this, t.id, !t.done) }
        if (items.any { it.done }) list.addView(ui.button("Usuń zrobione") { items.filter { it.done }.forEach { Todo.delete(this, it.id) }; changed() }, ui.lp(14))
    }

    private fun row(text: String, done: Boolean, vararg actions: View, toggle: () -> Unit) {
        val box = ui.checkbox(text, done) { toggle(); changed() }
        if (done) { box.setTextColor(Ui.DIM); box.paintFlags = box.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG }
        list.addView(ui.hbox().apply {
            background = ui.rounded(Ui.CARD, 14)
            setPadding(ui.dp(10), ui.dp(3), ui.dp(4), ui.dp(3))
            addView(box, ui.weight())
            actions.forEach { addView(it) }
        }, ui.lp(8))
    }

    override fun onResume() {
        super.onResume()
        SheetSync.schedule(this, 0)   // świeże zmiany z arkusza (lista odświeży się przy następnym otwarciu)
    }

    override fun onPause() {
        Updater.updateAll(this)
        super.onPause()
    }

    private companion object { const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT }
}
