package com.pixelwidget.ui.kit

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.pixelwidget.domain.mochi.MochiState

/** Garderoba Mochi: imię, futerko, czapka, okulary, kokardka. */
class WardrobeDialog(private val a: Activity, private val changed: () -> Unit) {
    private val ui = Ui(a)
    private fun dp(v: Int) = ui.dp(v)

    fun show() {
        val st = MochiState.load(a)
        var fur = st.fur
        var hat = st.hat
        var eye = st.eyewear
        var bow = st.bow
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
        val name = ui.field("Imię", st.name)
        box.addView(name)
        fun choice(title: String, opts: List<Pair<String, String>>, cur: () -> String, set: (String) -> Unit): TextView {
            val b = ui.button("") {}
            fun lbl() { b.text = "$title: " + (opts.firstOrNull { it.first == cur() }?.second ?: cur()) }
            lbl()
            b.setOnClickListener {
                AlertDialog.Builder(a).setTitle(title).setItems(opts.map { it.second }.toTypedArray()) { _, i -> set(opts[i].first); lbl() }.show()
            }
            return b
        }
        box.addView(choice("Futerko", MochiState.FURS, { fur }) { fur = it }, ui.lp(8))
        box.addView(choice("Czapka", MochiState.HATS, { hat }) { hat = it }, ui.lp(8))
        box.addView(choice("Okulary", MochiState.EYEWEAR, { eye }) { eye = it }, ui.lp(8))
        box.addView(choice("Kokardka", listOf("auto" to "od poziomu 3", "on" to "zawsze", "off" to "nigdy"), { bow }) { bow = it }, ui.lp(8))
        val scarf = CheckBox(a).apply { text = "Szalik zawsze"; isChecked = st.scarf; setTextColor(Color.WHITE) }
        box.addView(scarf)
        AlertDialog.Builder(a).setTitle("Garderoba Mochi").setView(ScrollView(a).apply { addView(box) })
            .setPositiveButton("Zapisz") { _, _ ->
                MochiState.wardrobe(a, name.text.toString().trim(), fur, hat, eye, scarf.isChecked, bow)
                changed()
            }.setNegativeButton("Anuluj", null).show()
    }
}
