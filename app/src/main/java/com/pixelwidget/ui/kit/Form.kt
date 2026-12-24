package com.pixelwidget.ui.kit

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import com.pixelwidget.R
import com.pixelwidget.core.Toaster
import kotlin.math.min

/**
 * Zestaw kontrolek formularza używany przez wszystkie ekrany ustawień.
 * [onChange] jest wołane po każdej zmianie przełącznika, suwaka lub koloru.
 */
open class Form(protected val a: Activity, private val onChange: () -> Unit = {}) {
    protected val ui = Ui(a)

    fun dp(v: Int) = ui.dp(v)

    fun lp(top: Int = 0, bottom: Int = 0) = ui.lp(top).apply { bottomMargin = dp(bottom) }

    fun title(t: String) = ui.text(t, 26f, Color.WHITE, true)

    fun header(t: String): TextView = ui.text(t, 16f, Ui.ACCENT, true).apply { layoutParams = lp(top = 22, bottom = 4) }

    fun note(t: String) = ui.explain(t, Color.parseColor("#B8A9CC")).apply { layoutParams = lp(top = 4, bottom = 4) }

    fun button(t: String, onClick: () -> Unit) = Button(a).apply {
        text = t; isAllCaps = false; textSize = 15f; setTextColor(Ui.FG); minHeight = dp(48); stateListAnimator = null
        setPadding(dp(14), dp(10), dp(14), dp(10)); background = ui.touchBg(Ui.CARD2, 14)
        layoutParams = lp(top = 6); setOnClickListener { onClick() }
    }

    fun switchRow(t: String, value: Boolean, set: (Boolean) -> Unit): View = Switch(a).apply {
        text = t; setTextColor(Color.WHITE); textSize = 15f; isChecked = value; minHeight = dp(48); setPadding(0, dp(8), 0, dp(8))
        setOnCheckedChangeListener { _, v -> set(v); onChange() }
    }

    fun seekRow(t: String, min: Int, max: Int, value: Int, label: (Int) -> String, set: (Int) -> Unit): View {
        val box = ui.vbox().apply { setPadding(0, dp(8), 0, dp(4)) }
        val tv = ui.text("$t: ${label(value)}", 15f, Color.WHITE)
        box.addView(tv)
        box.addView(SeekBar(a).apply {
            this.max = max - min; progress = value - min
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    tv.text = "$t: ${label(p + min)}"
                    if (fromUser) { set(p + min); onChange() }
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        })
        return box
    }

    fun colorRow(t: String, color: Int, set: (Int) -> Unit): View {
        val row = ui.hbox().apply { setPadding(0, dp(6), 0, dp(6)) }
        val sw = View(a)
        fun paint(c: Int) { sw.background = ui.rounded(c or 0xFF000000.toInt(), 6, Color.WHITE) }
        paint(color)
        sw.setOnClickListener { ColorPicker(a).show(t, color) { set(it); paint(it); onChange() } }
        row.addView(ui.text(t, 15f, Color.WHITE), ui.weight()); row.addView(sw, LinearLayout.LayoutParams(dp(64), dp(36)))
        return row
    }

    /** Lista rozwijana; [set] dostaje indeks dopiero po zmianie wyboru. */
    fun dropdown(items: List<String>, selected: Int, set: (Int) -> Unit): Spinner = Spinner(a).apply {
        adapter = ArrayAdapter(a, android.R.layout.simple_spinner_item, items).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        val cur = selected.coerceIn(0, items.size - 1)
        setSelection(cur)
        onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) { if (pos != cur) set(pos) }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
    }

    /** Przycisk „Nazwa: wartość” otwierający listę wyboru. */
    fun choice(t: String, options: List<Pair<String, String>>, current: String, title: String = t, set: (String) -> Unit) =
        button("$t: " + (options.firstOrNull { it.first == current }?.second ?: current)) {
            AlertDialog.Builder(a).setTitle(title).setItems(options.map { it.second }.toTypedArray()) { _, i -> set(options[i].first); onChange() }.show()
        }

    /** Okno z jednym polem tekstowym. */
    fun input(title: String, hint: String, value: String, done: (String) -> Unit) {
        val e = EditText(a).apply { this.hint = hint; setText(value); setSingleLine() }
        AlertDialog.Builder(a).setTitle(title).setView(e).setPositiveButton("OK") { _, _ -> done(e.text.toString().trim()) }.setNegativeButton("Anuluj", null).show()
    }

    fun toast(t: String) = Toaster.show(a, t)
}
