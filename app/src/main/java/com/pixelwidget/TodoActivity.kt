package com.pixelwidget

import android.app.Activity
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Edycja listy zadań z panelu: dodawanie, odhaczanie, usuwanie, kolejność. */
class TodoActivity : Activity() {

    private lateinit var list: LinearLayout
    private lateinit var items: MutableList<Todo.Item>

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (TaskRepo.googleTasks(this) && TaskRepo.signedIn(this)) { googleMode(); return }
        items = Todo.load(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(24))
        }
        root.addView(TextView(this).apply {
            text = "Do zrobienia"; textSize = 24f; setTextColor(Color.WHITE)
        })
        root.addView(TextView(this).apply {
            text = "Na panelu widać 4 pierwsze zadania. Dotknięcie zadania na panelu je odhacza."
            textSize = 13f; setTextColor(Color.parseColor("#B8A9CC"))
            setPadding(0, dp(4), 0, dp(10))
        })
        val addRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val input = EditText(this).apply {
            hint = "Nowe zadanie"
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_DONE
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#8A7C9C"))
        }
        val add = Button(this).apply { text = "Dodaj"; isAllCaps = false }
        fun doAdd() {
            val t = input.text.toString().trim()
            if (t.isEmpty()) return
            Todo.add(this, t)
            input.setText("")
            changed()
        }
        add.setOnClickListener { doAdd() }
        input.setOnEditorActionListener { _, _, _ -> doAdd(); true }
        addRow.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addRow.addView(add)
        root.addView(addRow)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(list)
        root.addView(Button(this).apply {
            text = "Usuń zrobione"; isAllCaps = false
            setOnClickListener { for (it in items.filter { x -> x.done }) Todo.delete(this@TodoActivity, it.id); changed() }
        })
        root.addView(Button(this).apply {
            text = "Gotowe"; isAllCaps = false
            setOnClickListener { finish() }
        })
        setContentView(ScrollView(this).apply { addView(root) })
        rebuild()
        if (items.isEmpty()) input.requestFocus()
    }

    /** Zadania z Google Tasks: odhaczanie i dodawanie (pełna edycja w aplikacji Google Tasks). */
    private fun googleMode() {
        items = mutableListOf()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(20), dp(16), dp(24)) }
        root.addView(TextView(this).apply { text = "Google Tasks"; textSize = 24f; setTextColor(Color.WHITE) })
        val input = EditText(this).apply { hint = "Nowe zadanie"; setSingleLine(); setTextColor(Color.WHITE); setHintTextColor(Color.GRAY) }
        val listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun fill() {
            listBox.removeAllViews()
            for (t in TaskRepo.tasks(this)) listBox.addView(CheckBox(this).apply {
                text = t.title; isChecked = t.done; setTextColor(if (t.done) Color.GRAY else Color.WHITE)
                setOnClickListener { TaskRepo.toggle(this@TodoActivity, t.key); Updater.updateAll(this@TodoActivity) }
            })
        }
        root.addView(input)
        root.addView(Button(this).apply {
            text = "Dodaj"; isAllCaps = false
            setOnClickListener {
                val t = input.text.toString().trim()
                if (t.isNotEmpty()) { TaskRepo.addTask(this@TodoActivity, t); input.setText(""); listBox.postDelayed({ fill() }, 1500) }
            }
        })
        root.addView(listBox)
        packageManager.getLaunchIntentForPackage("com.google.android.apps.tasks")?.let { li ->
            root.addView(Button(this).apply { text = "Otwórz Google Tasks"; isAllCaps = false; setOnClickListener { startActivity(li) } })
        }
        root.addView(Button(this).apply { text = "Gotowe"; isAllCaps = false; setOnClickListener { finish() } })
        fill()
        setContentView(ScrollView(this).apply { addView(root) })
        Thread { TaskRepo.sync(applicationContext); runOnUiThread { if (!isFinishing) fill() } }.start()
    }

    /** Po każdej zmianie: lista od nowa z magazynu (z ewentualnymi zmianami z arkusza). */
    private fun changed() {
        items = Todo.load(this)
        rebuild()
        Updater.updateAll(this)
    }

    private fun rebuild() {
        list.removeAllViews()
        for ((i, it) in items.withIndex()) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, dp(4))
            }
            val cb = CheckBox(this).apply {
                isChecked = it.done
                text = it.text
                setTextColor(if (it.done) Color.parseColor("#8A7C9C") else Color.WHITE)
                paintFlags = if (it.done) paintFlags or Paint.STRIKE_THRU_TEXT_FLAG else paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
                setOnClickListener { _ -> Todo.setDone(this@TodoActivity, it.id, !it.done); changed() }
            }
            row.addView(cb, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (i > 0) row.addView(Button(this).apply {
                text = "↑"; minWidth = 0; minimumWidth = dp(44)
                setOnClickListener { _ -> Todo.move(this@TodoActivity, it.id, -1); changed() }
            })
            row.addView(Button(this).apply {
                text = "✕"; minWidth = 0; minimumWidth = dp(44)
                setOnClickListener { _ -> Todo.delete(this@TodoActivity, it.id); changed() }
            })
            list.addView(row)
        }
    }

    override fun onResume() {
        super.onResume()
        SheetSync.schedule(this, 0)   // świeże zmiany z arkusza (lista odświeży się przy następnym otwarciu)
    }

    override fun onPause() {
        Updater.updateAll(this)
        super.onPause()
    }
}
