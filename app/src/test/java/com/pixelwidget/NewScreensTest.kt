package com.pixelwidget

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import com.pixelwidget.core.Http
import com.pixelwidget.data.Snapshot
import com.pixelwidget.data.calendar.Ev
import com.pixelwidget.data.news.Article
import com.pixelwidget.data.news.ArticleLoader
import com.pixelwidget.data.news.NewsItem
import com.pixelwidget.data.news.NewsRepository
import com.pixelwidget.data.news.NewsStore
import com.pixelwidget.data.news.Rss
import com.pixelwidget.data.settings.Block
import com.pixelwidget.data.settings.BlockType
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.Themes
import com.pixelwidget.data.settings.WxUi
import com.pixelwidget.data.ssh.Ssh
import com.pixelwidget.data.ssh.SshManager
import com.pixelwidget.data.ssh.SshSession
import com.pixelwidget.data.ssh.SshStore
import com.pixelwidget.data.ssh.Vault
import com.pixelwidget.data.transit.ServiceDay
import com.pixelwidget.data.transit.TimetableDownload
import com.pixelwidget.data.weather.Day
import com.pixelwidget.data.weather.OtherPlaces
import com.pixelwidget.data.weather.Slot
import com.pixelwidget.data.weather.Weather
import com.pixelwidget.domain.Today
import com.pixelwidget.nav.Nav
import com.pixelwidget.ui.kit.Ui
import com.pixelwidget.ui.news.NewsActivity
import com.pixelwidget.ui.ssh.SshActivity
import com.pixelwidget.ui.ssh.SshRunActivity
import com.pixelwidget.ui.ssh.SshTermActivity
import com.pixelwidget.ui.today.TodayActivity
import com.pixelwidget.widget.render.BlockRenderer
import java.io.File
import java.io.FileOutputStream
import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

/** SSH, Wiadomości i „Dziś”: logika oraz podglądy ekranów. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@org.robolectric.annotation.Config(sdk = [34], qualifiers = "pl-w360dp-h780dp-xxhdpi")
class NewScreensTest {
    private val app: Context get() = RuntimeEnvironment.getApplication()

    private fun png(b: Bitmap, name: String) { File("build/previews").mkdirs(); FileOutputStream(File("build/previews", name)).use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    private fun all(v: View, out: MutableList<View> = ArrayList()): MutableList<View> { out += v; if (v is ViewGroup) for (i in 0 until v.childCount) all(v.getChildAt(i), out); return out }
    private fun texts(a: Activity) = all(a.findViewById(android.R.id.content)).filterIsInstance<TextView>().joinToString("\n") { it.text }

    /** [full] = cała przewijana treść, inaczej to, co widać na telefonie. */
    private fun shot(a: Activity, name: String, full: Boolean = false, maxH: Int = 6000) {
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        val content = a.findViewById<ViewGroup>(android.R.id.content); val top = content.getChildAt(0)
        val v = if (full) (all(top).first { it is ScrollView } as ViewGroup).getChildAt(0) else top
        val hs = if (full) View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED) else View.MeasureSpec.makeMeasureSpec(2340, View.MeasureSpec.EXACTLY)
        v.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), hs); v.layout(0, 0, 1080, v.measuredHeight)
        val b = Bitmap.createBitmap(1080, v.measuredHeight.coerceIn(10, maxH), Bitmap.Config.ARGB_8888); val c = Canvas(b); c.drawColor(Ui.BG); v.draw(c); png(b, name)
        // żaden zwykły przycisk ani link nie jest ucięty
        for (t in all(v).filterIsInstance<TextView>()) if (t.isClickable && t.isShown && t.layout != null && t.maxLines in 1..3 && t.text.length < 40)
            for (i in 0 until t.layout.lineCount) assertEquals("$name: ucięty tekst „${t.text}”", 0, t.layout.getEllipsisCount(i))
    }
    private inline fun <reified T : Activity> start(i: Intent = Intent(app, T::class.java)): T = Robolectric.buildActivity(T::class.java, i).setup().get()

    // ---------- SSH ----------

    @Test fun sshAddresses() {
        fun p(s: String) = SshStore.parse(s)?.let { "${it.user}|${it.host}|${it.port}" }
        assertEquals("jan|serwer|22", p("jan@serwer")); assertEquals("jan|10.0.0.1|2222", p("ssh jan@10.0.0.1 -p 2222")); assertEquals("a|b.pl|23", p("ssh://a@b.pl:23/"))
        assertEquals("|2001:db8::1|22", p("2001:db8::1")); assertEquals("x|::1|8022", p("x@[::1]:8022")); assertNull(p("jan@")); assertNull(p("a b")); assertNull(p("h:99999"))
        val c = SshStore.parseConfig("Host *\n  User z\nHost nas\n  HostName 192.168.1.5\n  User jan\n  Port 2200\n  LocalForward 8080 localhost:80\nHost bez\n")
        assertEquals(2, c.size); assertEquals("192.168.1.5", c[0].host); assertEquals(2200, c[0].port); assertEquals("8080:localhost:80", c[0].tunnels); assertEquals("bez", c[1].host)
        assertEquals(listOf("8080:localhost:80", "1:h:2"), SshStore.tunnels("8080:80\nźle\n1:h:2\n99999:1").map { it.toString() })
        val s = SshStore.Snippet(cmd = "echo {plik} \${HOME} {} {plik}"); assertEquals(listOf("plik"), s.fields()); assertEquals("echo a \${HOME} {} a", s.fill(mapOf("plik" to "a")))
    }

    @Test fun sshScreens() {
        shot(start<SshActivity>(), "ssh_empty.png")
        val pi = SshStore.Profile(id = "a1", name = "Raspberry Pi", host = "192.168.1.20", user = "pi", color = 0xFFE57373.toInt(), group = "Dom", mac = "AA:BB:CC:DD:EE:FF", tmux = true, tunnels = "8080:80")
        SshStore.saveProfile(app, pi); SshStore.saveProfile(app, SshStore.Profile(id = "a2", name = "NAS", host = "nas.local", user = "admin", port = 2222, group = "Dom", lastUsed = 5))
        SshStore.saveProfile(app, SshStore.Profile(id = "a3", name = "VPS produkcja", host = "vps.example.com", user = "deploy", auth = "key", group = "Praca", color = 0xFF64B5F6.toInt()))
        val a = start<SshActivity>(); shot(a, "ssh_servers.png")
        for ((i, n) in listOf("Komendy", "Klucze", "Opcje").withIndex()) { all(a.findViewById(android.R.id.content)).filterIsInstance<TextView>().first { it.text.toString() == n }.performClick(); shot(a, "ssh_tab_${i + 1}.png", full = true) }
        val e = start<SshActivity>(); e.edit(pi); shot(e, "ssh_edit.png", full = true); assertTrue(texts(e).contains("Zapisz"))

        val s = SshSession(app, pi); SshManager.sessions += s
        try {
            val t = start<SshTermActivity>(Nav.sshTerminal(app, "a1")); shot(t, "ssh_terminal.png")
            s.term.feed("\u001b[2J\u001b[H\u001b[1;32mpi@raspberrypi\u001b[0m:\u001b[1;34m~\u001b[0m \$ ls --color\r\n\u001b[1;34mDokumenty\u001b[0m  \u001b[1;32mbackup.sh\u001b[0m  notatki.txt\r\n\u001b[1;32mpi@raspberrypi\u001b[0m:\u001b[1;34m~\u001b[0m \$ df -h /\r\nSystem plików  rozm. użyte dost. %uż.\r\n/dev/root        29G  11G   17G  39%\r\n\u001b[41;97m BŁĄD \u001b[0m \u001b[33mostrzeżenie\u001b[0m \u001b[4;36mhttps://example.com\u001b[0m\r\n┌──────┬──────┐\r\n│ CPU  │ 12 % │\r\n└──────┴──────┘\r\n\u001b[1;32mpi@raspberrypi\u001b[0m:\u001b[1;34m~\u001b[0m \$ ")
            shot(t, "ssh_terminal.png")
        } finally { SshManager.sessions.remove(s) }
        val r = start<SshRunActivity>(Intent(app, SshRunActivity::class.java).putExtra("profile", "brak"))
        val b = r.ui0().vbox(); r.show(b, Ssh.ExecResult("System plików  rozm. użyte dost.\n/dev/root        29G  11G   17G\n", "", 0, 420, false), "df -h", pi) {}
        r.setContentView(ScrollView(r).apply { setBackgroundColor(Ui.BG); addView(b) }); shot(r, "ssh_run.png", full = true)
        val st = start<SshActivity>(); val sb = st.ui0().vbox(); st.fillStats(sb, Ssh.Stats("raspberrypi", "Debian 12", 900_000, 0.7, 4, 2_900_000, 3_900_000, 26_000_000, 29_000_000, 61.0, 1, 12, true)); st.setContentView(ScrollView(st).apply { setBackgroundColor(Ui.BG); addView(sb) }); shot(st, "ssh_stats.png", full = true)
    }
    private fun Activity.ui0() = Ui(this)

    /** Prawdziwy serwer OpenSSH uruchomiony w CI: SSH_TEST=użytkownik:hasło:port */
    @Test fun sshRealServer() {
        val c = System.getenv("SSH_TEST"); Assume.assumeTrue(!c.isNullOrBlank()); val (u, p, port) = c!!.split(':')
        val log = StringBuilder(); SshChecks.idleMain = { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100)) }; try { SshChecks.run(app, "127.0.0.1", port.toInt(), u, p) { log.append("OK   $it\n") }; log.append("WSZYSTKO OK\n") } catch (t: Throwable) { log.append("FAIL $t\n"); throw t }
        finally { Vault.testKey = null; File("build/previews").mkdirs(); File("build/previews/ssh_real.txt").writeText(log.toString()) }
    }

    // ---------- Wiadomości ----------

    private val rss = """<rss><channel><title>Kanał</title><item><title><![CDATA[Ustawa "o wszystkim" &amp; o niczym - co dalej?]]></title><link>https://a.pl/x?id=1&amp;b=2</link><description>&lt;p&gt;Pierwszy &lt;b&gt;akapit&lt;/b&gt; z &amp;quot;cytatem&amp;quot;.&lt;/p&gt;</description><pubDate>Tue, 22 Dec 2026 07:00:00 +0100</pubDate></item>
        <item><title>Drugi &#8222;tytuł&#8221;</title><link><![CDATA[https://a.pl/2]]></link></item></channel></rss>"""

    @Test fun rssIsNotCut() {
        val l = Rss.parse(rss); assertEquals(2, l.size)
        assertEquals("Ustawa \"o wszystkim\" & o niczym - co dalej?", l[0].text); assertEquals("https://a.pl/x?id=1&b=2", l[0].link)
        assertEquals("Pierwszy akapit z \"cytatem\".", l[0].detail); assertEquals("Drugi „tytuł”", l[1].text); assertEquals("https://a.pl/2", l[1].link)
        assertTrue(ArticleLoader.isGoogle("https://news.google.com/rss/articles/x")); assertFalse(ArticleLoader.isGoogle("https://notgoogle.com/x"))
        assertEquals(2, NewsRepository.merge(l + l, 50).size)
        val w = "https://pl.wikipedia.org/a/%C5%81%C3%B3d%C5%BA"
        assertEquals(w, Http.redirect("https://pl.wikipedia.org/a/x", "Łódź")); assertEquals(w, Http.redirect("https://pl.wikipedia.org/a/x", String("Łódź".toByteArray(), Charsets.ISO_8859_1))); assertEquals(w, Http.redirect("https://pl.wikipedia.org/a/x", "/a/%C5%81%C3%B3d%C5%BA"))
        assertEquals("https://a.pl/1", Rss.cleanLink("http://a.pl/1")); assertEquals("", Rss.cleanLink("javascript:x"))
    }

    private val page = "<html><head><meta property='og:title' content='Most nad Wartą otwarty'><meta property='og:site_name' content='Gazeta'></head><body><nav><a href=/>Menu</a><a href=/b>Sport</a></nav><article><h1>Most nad Wartą otwarty</h1>" +
        (1..5).joinToString("") { "<p>To jest akapit numer $it prawdziwej treści artykułu, który opowiada o otwarciu nowego mostu w mieście, o korkach, o pieszych i o tym, co będzie dalej z ruchem w centrum.</p>" } +
        "<h2>Co dalej</h2><ul><li>Remont torów w styczniu</li><li>Nowy rozkład jazdy</li></ul></article><div class='cookie-banner'><p>Używamy plików cookie, zaakceptuj wszystkie, żeby przejść dalej.</p></div><footer><p>Regulamin serwisu</p></footer></body></html>"

    @Test fun newsScreens() {
        val a = Article.extract(page, "https://gazeta.example/most")!!
        assertEquals("Most nad Wartą otwarty", a.title); assertEquals(5, a.blocks.count { it.kind == "p" }); assertTrue(a.plain().contains("Remont torów")); assertFalse(a.plain().contains("cookie")); assertFalse(a.plain().contains("Regulamin"))
        assertNull(Article.extract("<html><body><p>Błąd 404</p></body></html>", "https://x.pl"))
        val now = System.currentTimeMillis()
        val items = listOf("Most nad Wartą otwarty" to "Pierwsi kierowcy przejechali nowym mostem w poniedziałek rano.", "Bardzo długi tytuł wiadomości, który kiedyś był ucinany w połowie zdania, a teraz powinien być widoczny w całości na liście" to "", "Zima wraca w weekend" to "Synoptycy zapowiadają śnieg w całym kraju.")
            .mapIndexed { i, (t, d) -> NewsItem(t, "", "https://gazeta.example/$i", d, listOf("RMF24", "Polsat News", "RMF24")[i], now - i * 3600_000L) }
        NewsRepository.storeItems(app, "news", items)
        val l = start<NewsActivity>(); shot(l, "news_list.png"); assertTrue(texts(l).contains(items[1].text))
        NewsStore.save(app, items[0], a); assertTrue(NewsStore.isSaved(app, items[0]))
        val r = start<NewsActivity>(Nav.news(app, items[0])); shot(r, "news_reader.png", full = true); assertTrue(texts(r).contains("akapit numer 5"))
    }

    // ---------- Dziś ----------

    @Test fun todayLogic() {
        for (d in listOf(Triple(2026, 12, 6), Triple(2026, 12, 13), Triple(2026, 12, 20), Triple(2026, 1, 25), Triple(2026, 3, 29), Triple(2026, 4, 26), Triple(2026, 6, 28), Triple(2026, 8, 30), Triple(2027, 1, 31))) assertTrue("$d", Today.tradingSunday(d.first, d.second, d.third))
        for (d in listOf(Triple(2026, 12, 27), Triple(2026, 11, 29), Triple(2026, 4, 5), Triple(2026, 12, 21), Triple(2026, 5, 31))) assertFalse("$d", Today.tradingSunday(d.first, d.second, d.third))
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Warsaw")); val now = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 22, 23, 30, 0) }.timeInMillis
        assertEquals(3, Today.daysTo(Today.Count("Święta", 2026, 12, 25, false), now)); assertEquals(0, Today.daysTo(Today.Count("x", 1990, 12, 22, true), now)); assertEquals(364, Today.daysTo(Today.Count("x", 1990, 12, 21, true), now))
        assertEquals(-1, Today.daysTo(Today.Count("x", 2026, 12, 21, false), now)); Today.daysTo(Today.Count("luty", 2024, 2, 29, true), now)
        assertTrue(Today.wear(-3.0, false, true, 5.0).contains("czapka")); assertTrue(Today.wear(25.0, false, false, 5.0).contains("koszulka"))
    }

    private fun wx(now: Long, code: Int = 3) = Weather(tempC = 1.0, feelsC = -3.0, code = code, isDay = true, humidity = 80, windKmh = 14.0, sunriseMin = 480, sunsetMin = 1439, tMaxC = 3.0, tMinC = -2.0, slots = emptyList(), fetchedAt = now,
        hourly = (11..30).map { Slot(it % 24, 3.0 - (it - 11) * 0.3, if (it in 15..17) 71 else 3, it in 8..15, if (it in 15..17) 80 else 10) }, days = listOf(Day(3, 3, 3.0, -2.0, 30), Day(4, 71, 0.0, -5.0, 80), Day(5, 0, 1.0, -3.0, 5)), rainInMin = -1, uvMax = 1.0, aqi = 72)

    @Test fun todayScreens() {
        val now = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 22, 11, 5, 0) }.timeInMillis
        Today.setCounts(app, listOf(Today.Count("Urlop", 2027, 1, 15, false), Today.Count("Urodziny Ani", 1990, 12, 30, true)))
        for (l in Today.ALL) Today.layout.setOn(app, l.id, true)
        val s = Snapshot(nowMs = now, battery = 14, charging = false, alarmAt = now + 19 * 3600_000L, eventTitle = "Dentysta", eventAt = now + 5_400_000L, weather = wx(now), events = listOf(Ev("Dentysta", now + 5_400_000L, false, now + 9_000_000L)))
        val l = Today.lines(app, s); println(l.joinToString("\n") { "${it.id}: ${it.text} | ${it.short} | ${it.sub}" }); File("build/previews").mkdirs(); File("build/previews/today.txt").writeText(l.joinToString("\n") { "${it.id}: ${it.text} | ${it.short} | ${it.sub}" })
        for (id in listOf("wx", "rain", "wear", "event", "count", "holiday", "air", "alarm", "battery", "weekend", "moon")) assertNotNull(id, l.firstOrNull { it.id == id })
        assertTrue(l.first { it.id == "rain" }.text.contains("śnieg")); assertTrue(l.first { it.id == "count" }.text.contains("Urodziny Ani: za 8 dni"))
        assertTrue(Today.lines(app, s, widget = true).first().urgent); assertTrue(l.none { it.text.contains("..") || it.text.contains("null") })
        Today.layout.setOn(app, "wx", false); assertTrue(Today.lines(app, s).none { it.id == "wx" }); Today.layout.setOn(app, "wx", true)
        val d = app.resources.displayMetrics.density
        for ((i, th) in listOf("modern", "goth_sweet", "kawaii_pixel").withIndex()) {
            val cfg = Config().also { it.applyTheme(Themes.byId(th)) }
            val o = BlockRenderer.render(app, cfg, s, listOf(Block(BlockType.CLOCK, 0, 0, 8, 5), Block(BlockType.TODAY, 0, 5, 8, 11)), 0, (360 * d).toInt(), (400 * d).toInt(), d, false, false)
            val bg = Bitmap.createBitmap(o.bitmap.width, o.bitmap.height, Bitmap.Config.ARGB_8888); Canvas(bg).apply { drawColor(0xFF2F3A5C.toInt()); drawBitmap(o.bitmap, 0f, 0f, null) }; png(bg, "today_widget_$i.png")
        }
        shot(start<TodayActivity>(), "today_screen.png"); shot(start<TodayActivity>(Intent(app, TodayActivity::class.java).putExtra("edit", true)), "today_edit.png", full = true)
    }

    /** 22.12.2026: paczka ZTM obejmowała tylko 23 i 24 grudnia i odjazdy były puste. */
    @Test fun shortHolidayTimetable() {
        assertEquals(20261223, ServiceDay.sameWeekday(20261222, setOf(20261223, 20261224)))
        assertEquals(20261215, ServiceDay.sameWeekday(20261222, setOf(20261214, 20261215, 20261223)))
        assertEquals(20261227, ServiceDay.sameWeekday(20261225, setOf(20261222, 20261226 + 1, 20261228)))
        assertEquals(20261219, ServiceDay.sameWeekday(20261219, setOf(20261221)))
        assertEquals(listOf("20261215_20261222.zip"), TimetableDownload.feedsFor("<a href='getGTFSFile?file=20261223_20261224.zip'>x</a> <a href='?file=20261215_20261222.zip'>y</a>", 20261222))
    }

    @Test fun weatherPlaces() {
        val o = """{"current":{"temperature_2m":5.4,"weather_code":61,"is_day":1},"daily":{"temperature_2m_max":[7.0],"temperature_2m_min":[1.0],"precipitation_probability_max":[80]}}"""
        val p = listOf(OtherPlaces.Place("Gniezno", 52.5, 17.6), OtherPlaces.Place("Kraków", 50.0, 19.9)); assertEquals(2, OtherPlaces.parse("[$o,$o]", p, 5L).size); assertEquals(5.4, OtherPlaces.parse(o, p.take(1), 5L)[0].temp, 0.01)
        OtherPlaces.save(app, p); assertEquals("Kraków", OtherPlaces.all(app)[1].name)
        assertEquals(WxUi.SECTIONS.size, WxUi.cards.order(app).size); WxUi.cards.setOrder(app, listOf("tiles")); assertEquals("tiles", WxUi.cards.order(app)[0]); assertEquals(WxUi.SECTIONS.size, WxUi.cards.order(app).size)
    }
}
