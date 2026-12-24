package com.pixelwidget.ui.weather

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.pixelwidget.data.weather.Locator
import com.pixelwidget.data.weather.WxDetail
import com.pixelwidget.ui.weather.views.WxTheme.CARD
import com.pixelwidget.ui.weather.views.WxTheme.MUTED
import com.pixelwidget.ui.weather.views.WxTheme.TXT

/** Góra ekranu: miejsce, czas aktualizacji, odświeżanie; do tego linijka stanu i link „Dostosuj”. */
class TopBar(host: WeatherActivity) : WeatherPart(host) {
    private var statusView: TextView? = null

    fun status(s: String) { statusView?.text = s; statusView?.visibility = View.VISIBLE }
    fun hideStatus() { statusView?.visibility = View.GONE }

    fun show(d: WxDetail?, now: Long) {
        // pasek: miejsce + czas aktualizacji + odśwież
        val bar = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dpi(2), 0, 0, dpi(10)) }
        bar.addView(glyph("place", 20f, ACC), LinearLayout.LayoutParams(dpi(24), dpi(24)))
        val tcol = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(6), 0, 0, 0) }
        tcol.addView(tv((d?.city?.ifBlank { null } ?: cfg.city) + "  ▾", 18f, TXT, bold = true))
        val mode = when {
            !cfg.autoLocation -> "ustawiona ręcznie · dotknij, by zmienić"
            !Locator.allowed(a) -> "brak zgody na lokalizację · dotknij"
            else -> "moja lokalizacja"
        }
        tcol.addView(tv(mode + (if (d != null) " · " + ago(d.fetchedAt, now) else ""), 12.5f, if (!cfg.autoLocation || !Locator.allowed(a)) ACC else MUTED))
        // dotknięcie nazwy miejsca: moja lokalizacja / wpisz miejscowość
        tcol.setOnClickListener { parts.placeCards.locationDialog() }
        tcol.background = android.util.TypedValue().let { tvv -> a.theme.resolveAttribute(android.R.attr.selectableItemBackground, tvv, true); a.getDrawable(tvv.resourceId) }
        bar.addView(tcol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(glyph("refresh", 22f, TXT).apply {
            background = rounded(CARD, 20f)
            contentDescription = "Odśwież"
            setOnClickListener { host.refresh() }
        }, LinearLayout.LayoutParams(dpi(48), dpi(48)))
        bar.addView(glyph("tune", 22f, TXT).apply { background = rounded(CARD, 20f); contentDescription = "Dostosuj ekran"; setOnClickListener { parts.customizeDialog.customize() } }, LinearLayout.LayoutParams(dpi(48), dpi(48)).apply { leftMargin = dpi(8) })
        root.addView(bar)
        statusView = tv("", 12.5f, MUTED).apply { visibility = View.GONE; setPadding(dpi(2), 0, 0, dpi(8)) }
        root.addView(statusView)
    }

    fun empty(loading: Boolean) =
        root.addView(tv(if (loading) "Pobieram pogodę…" else "Brak danych. Sprawdź internet i dotknij ↻.", 15f, MUTED), lp(24))

    fun customizeLink() = root.addView(tv("Dostosuj ekran pogody", 14f, ACC, bold = true).apply {
        gravity = Gravity.CENTER; minHeight = dpi(48); setOnClickListener { parts.customizeDialog.customize() }
    }, lp(8))
}
