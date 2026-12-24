package com.pixelwidget.ui.kit

import android.view.View
import android.widget.LinearLayout
import com.pixelwidget.data.settings.Arrangement

/** Lista z polami wyboru i strzałkami „wyżej / niżej” dla [Arrangement]. */
fun Ui.arrangeList(list: Arrangement): View {
    val box = card(8)
    fun fill() {
        box.removeAllViews()
        val ids = list.order(a)
        for ((i, id) in ids.withIndex()) {
            if (i > 0) box.addView(divider())
            val name = list.name(id)
            val row = hbox().apply { minimumHeight = dp(52) }
            row.addView(checkbox(name, list.isOn(a, id)) { list.setOn(a, id, it) }, weight())
            fun arrow(sign: String, by: Int, what: String) = row.addView(link(sign, if (i + by in ids.indices) Ui.ACCENT else Ui.LINE) {
                if (i + by in ids.indices) { list.move(a, id, by); fill() }
            }.apply { textSize = 18f; contentDescription = "$what: $name" }, LinearLayout.LayoutParams(dp(48), dp(48)))
            arrow("↑", -1, "Wyżej")
            arrow("↓", 1, "Niżej")
            box.addView(row)
        }
    }
    fill()
    return box
}
