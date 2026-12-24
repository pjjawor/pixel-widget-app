package com.pixelwidget.ui.mochi

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.pixelwidget.data.DataSource
import com.pixelwidget.data.calendar.Calendars
import com.pixelwidget.data.news.NewsItem
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.TalkPrefs
import com.pixelwidget.domain.mochi.MochiBrain
import com.pixelwidget.domain.mochi.MochiScene
import com.pixelwidget.domain.mochi.MochiState
import com.pixelwidget.domain.mochi.MochiTalk
import com.pixelwidget.domain.mochi.Talk
import com.pixelwidget.nav.Extra
import com.pixelwidget.nav.Nav
import com.pixelwidget.nav.Screen
import com.pixelwidget.widget.Updater
import com.pixelwidget.widget.render.MochiFrames
import org.json.JSONObject

/**
 * „Mochi mówi”: pełna treść wypowiedzi z dymka (bez skracania), skąd pochodzi i link do oryginału,
 * następny temat oraz historia ostatnich wypowiedzi.
 */
class TalkActivity : Activity() {

    private val bg = Color.parseColor("#17121F")
    private val card = Color.parseColor("#251D33")
    private val pink = Color.parseColor("#FF8FB8")
    private val fg = Color.parseColor("#F4ECFF")
    private val dim = Color.parseColor("#A89BBF")
    private lateinit var root: LinearLayout

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        val scroll = ScrollView(this).apply { setBackgroundColor(bg) }
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(22), dp(18), dp(28)) }
        scroll.addView(root)
        setContentView(scroll)
        build(intent.getStringExtra(Extra.TALK)?.let { try { Talk.fromJson(JSONObject(it)) } catch (_: Throwable) { null } })
    }

    private fun build(given: Talk?) {
        root.removeAllViews()
        val cfg = Config.load(this)
        val talk = given ?: MochiTalk.current(this, cfg, DataSource.snapshot(this)) ?: MochiTalk.history(this).firstOrNull()?.second

        // nagłówek z Mochi
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        try {
            val snap = DataSource.snapshot(this)
            val sc = MochiBrain.decideFull(this, cfg, snap).first
            val fr = MochiFrames.render(this, cfg, snap, MochiScene(sc.anim, null, null, sc.intervalMs, sc.base), dp(64), dp(72), resources.displayMetrics.density, false)
            if (fr.isNotEmpty()) head.addView(ImageView(this).apply { setImageBitmap(fr[0]) }, LinearLayout.LayoutParams(dp(64), dp(72)))
        } catch (_: Throwable) {
        }
        head.addView(TextView(this).apply {
            this.text = "${MochiState.load(this@TalkActivity).name} mówi"
            textSize = 24f; setTextColor(fg); typeface = Typeface.DEFAULT_BOLD; setPadding(dp(10), 0, 0, 0)
        })
        root.addView(head)

        if (talk == null) {
            root.addView(note("Mochi jeszcze nic nie powiedziała. Włącz „Mochi mówi” w ustawieniach."))
        } else {
            root.addView(talkCard(talk, big = true), lp(14))
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            if (talk.link.startsWith("http")) row.addView(button("Otwórz źródło ↗", true) { open(talk) }, weightLp())
            when (talk.open) {
                "weather" -> row.addView(button("Szczegóły pogody", talk.link.isEmpty()) { startActivity(Screen.WEATHER.intent(this)) }, weightLp())
                "transit" -> row.addView(button("Odjazdy na żywo", talk.link.isEmpty()) { startActivity(Screen.TRANSIT.intent(this)) }, weightLp())
                "calendar" -> row.addView(button("Kalendarz", talk.link.isEmpty()) { try { startActivity(Calendars.todayIntent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Throwable) {} }, weightLp())
            }
            if (row.childCount > 0) root.addView(row, lp(10))
        }
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(button("Następny temat", false) {
            MochiTalk.next(this)
            Updater.updateAll(this)
            val nt = MochiTalk.current(this, Config.load(this), DataSource.snapshot(this))
            if (nt != null) MochiTalk.remember(this, nt)
            build(nt)
        }, weightLp())
        row2.addView(button("Ustawienia", false) { startActivity(Screen.SETTINGS.intent(this)) }, weightLp())
        root.addView(row2, lp(10))

        val hist = MochiTalk.history(this).filter { it.second.text != talk?.text }.take(25)
        if (hist.isNotEmpty()) {
            root.addView(TextView(this).apply {
                this.text = "Wcześniej"; textSize = 17f; setTextColor(pink); setPadding(0, dp(22), 0, dp(4))
            })
            for ((at, t) in hist) {
                val c = talkCard(t, big = false, at = at)
                c.setOnClickListener { build(t) ; (root.parent as? ScrollView)?.scrollTo(0, 0) }
                root.addView(c, lp(8))
            }
        }
    }

    private fun catName(c: String) = TalkPrefs.CATS.firstOrNull { it.first == c }?.second?.substringBefore(" (")?.substringBefore(":") ?: c

    private fun talkCard(t: Talk, big: Boolean, at: Long = 0L): LinearLayout {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply { setColor(card); cornerRadius = dp(16).toFloat() }
        }
        val meta = listOfNotNull(catName(t.cat), if (at > 0) DateUtils.getRelativeTimeSpanString(at).toString() else null).joinToString(" · ")
        c.addView(TextView(this).apply { this.text = meta; textSize = 12f; setTextColor(dim) })
        if (t.title.isNotBlank()) c.addView(TextView(this).apply {
            this.text = t.title; textSize = if (big) 18f else 15f; setTextColor(pink); typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(4), 0, 0)
        })
        val body = if (big && t.detail.isNotBlank() && t.detail.length > t.text.length) t.detail else t.text
        c.addView(TextView(this).apply {
            this.text = body; textSize = if (big) 17f else 14f; setTextColor(fg); setLineSpacing(0f, 1.2f); setPadding(0, dp(6), 0, 0)
            if (!big) { maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END }
        })
        // gdy dymek pokazał krótszą wersję, a pełna to inna treść (np. opis wiadomości) — pokaż obie
        if (big && t.detail.isNotBlank() && body != t.detail) c.addView(TextView(this).apply {
            this.text = t.detail; textSize = 15f; setTextColor(dim); setPadding(0, dp(8), 0, 0)
        })
        if (t.source.isNotBlank() || t.link.isNotBlank()) {
            val src = TextView(this).apply {
                this.text = "Źródło: " + t.source.ifBlank { Uri.parse(t.link).host ?: t.link } + if (t.link.startsWith("http")) "  ↗" else ""
                textSize = 13f; setTextColor(if (t.link.startsWith("http")) Color.parseColor("#8FC8FF") else dim); setPadding(0, dp(10), 0, 0)
            }
            if (big && t.link.startsWith("http")) src.setOnClickListener { open(t) }
            c.addView(src)
        }
        return c
    }

    /** Wiadomości otwieramy w czytniku (linki Google News w przeglądarce kończyły się błędem). */
    private fun open(t: Talk) {
        if (t.cat == "news" || t.cat == "poznan") startActivity(Nav.news(this, NewsItem(t.text, "", t.link, t.detail, t.source), if (t.cat == "poznan") 1 else 0)) else open(t.link)
    }

    private fun open(url: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Throwable) {}
    }

    private fun note(s: String) = TextView(this).apply { text = s; textSize = 15f; setTextColor(dim); setPadding(0, dp(14), 0, 0) }

    private fun button(label: String, primary: Boolean, onClick: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 15f
        gravity = Gravity.CENTER
        setTextColor(if (primary) Color.parseColor("#2A1430") else fg)
        setPadding(dp(10), dp(13), dp(10), dp(13))
        background = GradientDrawable().apply { setColor(if (primary) pink else Color.parseColor("#3A2C4F")); cornerRadius = dp(14).toFloat() }
        setOnClickListener { onClick() }
    }

    private fun lp(top: Int) = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }
    private fun weightLp() = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4); marginStart = dp(4) }

    @Suppress("unused")
    private fun gone(v: View) { v.visibility = View.GONE }
}
