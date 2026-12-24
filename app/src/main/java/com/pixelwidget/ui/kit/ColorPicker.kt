package com.pixelwidget.ui.kit

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

/** Wybór koloru: suwaki RGB, kod #RRGGBB i gotowe próbki. */
class ColorPicker(private val a: Activity) {
    private fun dp(v: Int) = (v * a.resources.displayMetrics.density).toInt()
    private val dim = Ui.DIM

    fun show(title: String, initial: Int, onPick: (Int) -> Unit) {
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        var cur = initial or 0xFF000000.toInt()
        var updating = false
        val swatch = View(a)
        swatch.setBackgroundColor(cur)
        box.addView(swatch, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)))

        val hex = EditText(a).apply {
            setText(String.format("#%06X", cur and 0xFFFFFF))
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            setTextColor(Color.WHITE)
        }
        val sr = SeekBar(a).apply { max = 255; progress = Color.red(cur) }
        val sg = SeekBar(a).apply { max = 255; progress = Color.green(cur) }
        val sb = SeekBar(a).apply { max = 255; progress = Color.blue(cur) }

        fun setColor(col: Int, fromHex: Boolean) {
            cur = col or 0xFF000000.toInt()
            updating = true
            swatch.setBackgroundColor(cur)
            if (!fromHex) hex.setText(String.format("#%06X", cur and 0xFFFFFF))
            sr.progress = Color.red(cur); sg.progress = Color.green(cur); sb.progress = Color.blue(cur)
            updating = false
        }

        val l = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (updating || !fromUser) return
                setColor(Color.rgb(sr.progress, sg.progress, sb.progress), false)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        }
        sr.setOnSeekBarChangeListener(l); sg.setOnSeekBarChangeListener(l); sb.setOnSeekBarChangeListener(l)

        hex.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (updating) return
                val t = s?.toString()?.trim() ?: return
                if (t.length == 7 && t.startsWith("#")) {
                    try { setColor(Color.parseColor(t), true) } catch (_: IllegalArgumentException) {}
                }
            }
        })

        box.addView(hex)
        box.addView(smallLabel("R")); box.addView(sr)
        box.addView(smallLabel("G")); box.addView(sg)
        box.addView(smallLabel("B")); box.addView(sb)

        val presets = listOf(
            "#FFFFFF", "#FFE6F7", "#FF8FD0", "#FF3D8B", "#B79CFF", "#9B5CFF", "#59BDF0",
            "#00F0D0", "#9BBC0F", "#FFD84D", "#FF8A3D", "#5A2A45", "#1B1426", "#000000",
        )
        val prow = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        for (hx in presets) {
            val v = View(a)
            v.setBackgroundColor(Color.parseColor(hx))
            v.setOnClickListener { setColor(Color.parseColor(hx), false) }
            prow.addView(v, LinearLayout.LayoutParams(0, dp(28), 1f).apply { setMargins(dp(1), dp(8), dp(1), 0) })
        }
        box.addView(prow)

        AlertDialog.Builder(a)
            .setTitle(title)
            .setView(box)
            .setPositiveButton("OK") { _, _ -> onPick(cur) }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    private fun smallLabel(t: String) = TextView(a).apply { text = t; setTextColor(dim); textSize = 12f }
}
