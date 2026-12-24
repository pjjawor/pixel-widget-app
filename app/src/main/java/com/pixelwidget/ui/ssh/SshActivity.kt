package com.pixelwidget.ui.ssh

import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import com.pixelwidget.core.Colors
import com.pixelwidget.core.Format
import com.pixelwidget.core.NetTools
import com.pixelwidget.core.Toaster
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.ssh.Ssh
import com.pixelwidget.data.ssh.SshFiles
import com.pixelwidget.data.ssh.SshManager
import com.pixelwidget.data.ssh.SshSession
import com.pixelwidget.data.ssh.SshStore
import com.pixelwidget.data.ssh.TermScheme
import com.pixelwidget.data.ssh.Vault
import com.pixelwidget.nav.Extra
import com.pixelwidget.nav.Nav
import com.pixelwidget.ui.kit.Ui
import com.pixelwidget.widget.tiles.Tools
import java.util.concurrent.ConcurrentHashMap

/** Klient SSH: szybkie połączenie, lista serwerów, zapisane komendy, klucze i opcje. */
class SshActivity : SshBase() {
    companion object {
        const val REQ_KEY = 902
        val COLORS = intArrayOf(0, 0xFFFF8FB8.toInt(), 0xFFFF6B6B.toInt(), 0xFFFFB45A.toInt(), 0xFFF2D94E.toInt(), 0xFF50E3A4.toInt(), 0xFF5FD7E8.toInt(), 0xFF7AA7FF.toInt(), 0xFFB58CFF.toInt())
        /** dostępność serwerów: id → ms (−1 = nie odpowiada) */
        val reach = ConcurrentHashMap<String, Int>()
    }

    private lateinit var sv: ScrollView
    private lateinit var root: LinearLayout
    private var tab = 0
    private var editing = false

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val (s, r) = page(); sv = s; root = r; r.isFocusableInTouchMode = true; setContentView(sv)
        tab = intent.getIntExtra("tab", 0)
        // ssh://uzytkownik@serwer:22 z przeglądarki albo innej aplikacji
        intent.data?.takeIf { it.scheme == "ssh" }?.let { u -> SshStore.parse(u.toString())?.let { p -> askQuick(p) } }
        build()
    }

    override fun onResume() { super.onResume(); if (!editing) build(); ping() }

    @Deprecated("") override fun onBackPressed() { if (editing) { editing = false; build() } else @Suppress("DEPRECATION") super.onBackPressed() }

    private fun ping() {
        for (p in SshStore.profiles(this)) Thread { reach[p.id] = Ssh.reach(p.host, p.port); runOnUiThread { if (!isDestroyed && !editing && tab == 0) dots[p.id]?.let { paintDot(it, p.id) } } }.start()
    }

    private val dots = HashMap<String, TextView>()
    private fun paintDot(v: TextView, id: String) {
        val ms = reach[id]
        v.text = when { SshManager.forProfile(id).isNotEmpty() -> "● połączony"; ms == null -> "sprawdzam…"; ms < 0 -> "○ nie odpowiada"; else -> "● $ms ms" }
        v.setTextColor(when { SshManager.forProfile(id).isNotEmpty() -> Ui.ACCENT; ms == null -> Ui.DIM; ms < 0 -> Ui.DIM; else -> Ui.GREEN })
    }

    private fun build() {
        root.removeAllViews(); dots.clear()
        val h = ui.hbox(); h.addView(toolIcon(), LinearLayout.LayoutParams(ui.dp(44), ui.dp(44))); h.addView(ui.title("Klient SSH").apply { setPadding(ui.dp(12), 0, 0, 0) }, ui.weight()); root.addView(h)
        root.addView(ui.segmented(listOf("Serwery", "Komendy", "Klucze", "Opcje"), tab) { tab = it; build() }, ui.lp(12))
        when (tab) { 0 -> servers(); 1 -> snippets(); 2 -> keys(); else -> options() }
    }

    // ---------- serwery ----------

    private fun servers() {
        val live = SshManager.sessions.toList()
        if (live.isNotEmpty()) {
            root.addView(ui.header("Otwarte sesje"))
            val c = ui.card(6)
            for ((i, s) in live.withIndex()) {
                if (i > 0) c.addView(ui.divider())
                val st = when (s.state) { SshSession.State.READY -> "połączony"; SshSession.State.CONNECTING -> "łączę…"; else -> s.error ?: "zakończona" }
                c.addView(ui.row("▸", s.profile.title, st, "Wróć", { startActivity(Nav.sshTerminal(this, s.profile.id)) }))
            }
            root.addView(c)
        }
        // szybkie połączenie
        val q = ui.hbox()
        val et = EditText(this).apply {
            hint = "użytkownik@serwer:port"; setTextColor(Ui.FG); setHintTextColor(Ui.DIM); textSize = 16f; isSingleLine = true
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            background = ui.rounded(Ui.CARD, 14, Ui.LINE); setPadding(ui.dp(14), ui.dp(13), ui.dp(14), ui.dp(13)); imeOptions = EditorInfo.IME_ACTION_GO; contentDescription = "Szybkie połączenie"
        }
        fun go() { val p = SshStore.parse(et.text.toString()); if (p == null) et.error = "Wpisz np. jan@192.168.1.10" else askQuick(p) }
        et.setOnEditorActionListener { _, _, _ -> go(); true }
        q.addView(et, ui.weight()); q.addView(ui.button("Połącz") { go() }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = ui.dp(8) })
        root.addView(q, ui.lp(14))

        val ps = SshStore.profiles(this).sortedWith(compareBy<SshStore.Profile> { it.group.lowercase() }.thenByDescending { it.lastUsed }.thenBy { it.title.lowercase() })
        if (ps.isEmpty()) {
            val c = ui.card(18)
            c.addView(ui.text("Dodaj swój pierwszy serwer", 18f, Ui.FG, true))
            c.addView(ui.hint("Zapisz adres, login i hasło albo klucz. Potem łączysz się jednym dotknięciem. Hasła są szyfrowane i nie opuszczają telefonu.", size = 14f))
            c.addView(ui.button("+ Dodaj serwer", true) { edit(null) }, ui.lp(14).apply { bottomMargin = ui.dp(8) })
            root.addView(c, ui.lp(16))
            root.addView(ui.link("Wczytaj z pliku ~/.ssh/config") { importConfig() }, ui.lp(6))
            return
        }
        var grp: String? = null
        for (p in ps) {
            if (p.group != grp) { grp = p.group; root.addView(ui.header(p.group.ifBlank { if (ps.any { it.group.isNotBlank() }) "Pozostałe" else "Serwery" })) }
            root.addView(serverCard(p), ui.lp(6))
        }
        root.addView(ui.button("+ Dodaj serwer", true) { edit(null) }, ui.lp(16))
        root.addView(ui.hint("Dotknij serwera, żeby się połączyć. ⋮ to pliki, stan serwera, komendy i ikona na pulpit."))
    }

    private fun serverCard(p: SshStore.Profile): View {
        val r = ui.hbox().apply { background = ui.touchBg(Ui.CARD, 16); minimumHeight = ui.dp(68); setPadding(ui.dp(12), ui.dp(10), ui.dp(4), ui.dp(10))
            setOnClickListener { startActivity(Nav.sshTerminal(this@SshActivity, p.id)) }; setOnLongClickListener { serverMenu(p); true } }
        val col = if (p.color != 0) p.color else Ui.CARD2
        r.addView(TextView(this).apply { text = p.title.trim().take(1).uppercase(); textSize = 18f; gravity = Gravity.CENTER; typeface = android.graphics.Typeface.DEFAULT_BOLD; setTextColor(Colors.onColor(col)); background = ui.rounded(col, 12) }, LinearLayout.LayoutParams(ui.dp(42), ui.dp(42)))
        val m = ui.vbox().apply { setPadding(ui.dp(12), 0, ui.dp(6), 0) }
        m.addView(ui.text(p.title, 17f, Ui.FG, true, 1))
        if (p.name.isNotBlank()) m.addView(ui.text(p.address, 13f, Ui.DIM, lines = 1))
        val d = ui.text("", 13f, Ui.DIM); dots[p.id] = d; paintDot(d, p.id); m.addView(d)
        r.addView(m, ui.weight())
        r.addView(ui.link("⋮", Ui.DIM) { serverMenu(p) }.apply { textSize = 22f; contentDescription = "Więcej: ${p.title}" })
        return r
    }

    private fun serverMenu(p: SshStore.Profile) {
        val it = ArrayList<Pair<String, () -> Unit>>()
        it += "Stan serwera" to { stats(p) }
        it += "Uruchom komendę" to { pickCommand(p) }
        it += "Pliki" to { startActivity(Nav.sshFiles(this, p.id)) }
        if (SshManager.forProfile(p.id).isNotEmpty()) it += "Druga sesja" to { startActivity(Nav.sshTerminal(this, p.id).putExtra("new", true)) }
        if (p.mac.isNotBlank()) it += "Obudź (Wake‑on‑LAN)" to { bg({ NetTools.wol(p.mac, NetTools.broadcast(this)) }) { r -> Toaster.show(this, if (r.getOrDefault(false)) "Wysłano sygnał budzenia" else "Nie udało się — sprawdź adres MAC i Wi‑Fi"); root.postDelayed({ ping() }, 15000) } }
        it += "Ikona na ekranie głównym" to { pin(p) }
        it += "Edytuj" to { edit(p) }
        it += "Duplikuj" to { val c = p.copy(id = java.util.UUID.randomUUID().toString().take(8), name = p.title + " (kopia)", lastUsed = 0); SshStore.saveProfile(this, c); Vault.put(this, c.secretId, Vault.get(this, p.secretId)); build(); ping() }
        it += "Usuń" to { AlertDialog.Builder(this).setTitle("Usunąć „${p.title}”?").setMessage("Zniknie też zapisane hasło i komendy tylko dla tego serwera.").setPositiveButton("Usuń") { _, _ -> SshStore.deleteProfile(this, p.id); build() }.setNegativeButton("Anuluj", null).show() }
        AlertDialog.Builder(this).setTitle(p.title).setItems(it.map { x -> x.first }.toTypedArray()) { _, i -> it[i].second() }.show()
    }

    /** Szybkie połączenie: od razu albo z zapisaniem na liście. */
    private fun askQuick(p0: SshStore.Profile) {
        val known = SshStore.profiles(this).firstOrNull { it.host == p0.host && it.port == p0.port && (p0.user.isBlank() || it.user == p0.user) }
        if (known != null) { startActivity(Nav.sshTerminal(this, known.id)); return }
        fun go(u: String) {
            val p = p0.copy(user = u, auth = "ask")
            SshManager.temp = p; startActivity(Nav.sshTerminal(this, p.id))
        }
        if (p0.user.isNotBlank()) { go(p0.user); return }
        val box = ui.vbox(20); val (v, e) = field("Użytkownik", "root"); box.addView(v)
        AlertDialog.Builder(this).setTitle(p0.address).setView(box).setPositiveButton("Połącz") { _, _ -> go(e.text.toString().trim().ifEmpty { "root" }) }.setNegativeButton("Anuluj", null).show()
    }

    private fun pin(p: SshStore.Profile) {
        val sm = getSystemService(ShortcutManager::class.java)
        if (sm?.isRequestPinShortcutSupported != true) { Toaster.show(this, "Ten ekran główny nie obsługuje skrótów"); return }
        val i = ShortcutInfo.Builder(this, "ssh_${p.id}").setShortLabel(p.title.take(20)).setLongLabel("SSH: ${p.title}".take(40))
            .setIcon(Icon.createWithAdaptiveBitmap(Tools.icon(this, "ssh", Tools.theme(this), 216, true))).setIntent(Nav.sshTerminal(this, p.id)).build()
        try { sm.requestPinShortcut(i, null) } catch (_: Throwable) { Toaster.show(this, "Nie udało się dodać ikony") }
    }

    private fun pickCommand(p: SshStore.Profile) {
        val l = SshStore.snippetsFor(this, p.id)
        AlertDialog.Builder(this).setTitle("Komenda na ${p.title}").setItems((l.map { it.name } + "Wpisz polecenie…").toTypedArray()) { _, i ->
            if (i < l.size) startActivity(Nav.sshRun(this, p.id, l[i].id))
            else { val b = ui.vbox(20); val (v, e) = field("Polecenie", "", "np. df -h", mono = true); b.addView(v)
                AlertDialog.Builder(this).setTitle(p.title).setView(b).setPositiveButton("Uruchom") { _, _ -> if (e.text.isNotBlank()) startActivity(Nav.sshRun(this, p.id, "").putExtra(Extra.RAW_COMMAND, e.text.toString())) }.setNegativeButton("Anuluj", null).show() }
        }.show()
    }

    // ---------- stan serwera ----------

    private fun stats(p: SshStore.Profile) {
        val box = ui.vbox(20); box.addView(ui.text("Łączę…", 15f, Ui.DIM))
        val d = AlertDialog.Builder(this).setTitle(p.title).setView(ScrollView(this).apply { addView(box) }).setPositiveButton("Terminal") { _, _ -> startActivity(Nav.sshTerminal(this, p.id)) }.setNeutralButton("Odśwież", null).setNegativeButton("Zamknij", null).create()
        fun load() {
            bg({ SshManager.withSession(this, p) { Ssh.parseStats(Ssh.exec(it, Ssh.STATS_CMD, 15000).out) } }) { r ->
                box.removeAllViews()
                r.onSuccess { fillStats(box, it) }.onFailure { box.addView(ui.text(Ssh.explain(it, p), 15f, Ui.FG)) }
            }
        }
        d.show(); d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { load() }; load()
    }

    internal fun fillStats(box: LinearLayout, s: Ssh.Stats) {
        if (s.memTotal <= 0 && s.diskTotal <= 0) { box.addView(ui.text("Ten system nie podaje danych (obsługiwany jest Linux).", 15f)); return }
        if (s.os.isNotEmpty()) box.addView(ui.text("${s.os} · działa ${s.uptime()}", 14f, Ui.DIM))
        fun bar(name: String, pct: Int, sub: String) {
            if (pct < 0) return
            val h = ui.hbox(); h.addView(ui.text(name, 15f, Ui.FG, true), ui.weight()); h.addView(ui.text("$pct%", 15f, if (pct >= 90) Ui.RED else if (pct >= 75) Ui.ORANGE else Ui.GREEN, true)); box.addView(h, ui.lp(14))
            box.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; progress = pct.coerceAtMost(100); progressTintList = android.content.res.ColorStateList.valueOf(if (pct >= 90) Ui.RED else if (pct >= 75) Ui.ORANGE else Ui.GREEN) }, LinearLayout.LayoutParams(-1, ui.dp(10)).apply { topMargin = ui.dp(4) })
            box.addView(ui.text(sub, 13f, Ui.DIM))
        }
        bar("Procesor", s.loadPct, "obciążenie ${s.load} na ${s.cpus} rdz.")
        bar("Pamięć", s.memPct, "${Format.bytes(s.memUsed * 1024)} z ${Format.bytes(s.memTotal * 1024)}")
        bar("Dysk /", s.diskPct, "${Format.bytes(s.diskUsed * 1024)} z ${Format.bytes(s.diskTotal * 1024)}")
        val more = ArrayList<String>()
        if (s.tempC > 0) more += "temperatura ${s.tempC.toInt()}°C"
        if (s.users > 0) more += "zalogowani: ${s.users}"
        if (s.updates > 0) more += "aktualizacje: ${s.updates}"
        if (more.isNotEmpty()) box.addView(ui.text(more.joinToString(" · ").replaceFirstChar { it.uppercase() }, 14f, Ui.FG), ui.lp(14))
        if (s.reboot) box.addView(ui.text("Serwer czeka na restart po aktualizacji.", 14f, Ui.ORANGE, true), ui.lp(8))
    }

    // ---------- edycja serwera ----------

    internal fun edit(p0: SshStore.Profile?) {
        editing = true
        val p = p0 ?: SshStore.Profile()
        root.removeAllViews(); sv.scrollTo(0, 0)
        root.addView(topBar(if (p0 == null) "Nowy serwer" else "Edytuj serwer") { editing = false; build() })
        val (hv, host) = field("Adres serwera", p.host, "np. 192.168.1.10 albo vps.example.com"); val (pv, port) = field("Port", "${p.port}", "22", number = true)
        val r = ui.hbox().apply { gravity = Gravity.BOTTOM }; r.addView(hv, ui.weight(3f)); r.addView(pv, ui.weight(1f, 8)); root.addView(r, ui.lp(8))
        val (uv, user) = field("Użytkownik", p.user, "np. root albo jan"); root.addView(uv, ui.lp(12))
        val (nv, name) = field("Nazwa (opcjonalnie)", p.name, "np. Domowy NAS"); root.addView(nv, ui.lp(12))

        root.addView(ui.header("Logowanie"))
        var auth = p.auth; var keyId = p.keyId
        val slot = ui.vbox(); var pass: EditText? = null
        val seg = LinearLayout(this)
        fun authUi() {
            val typed = pass?.text?.toString()
            seg.removeAllViews(); seg.addView(ui.segmented(listOf("Hasło", "Klucz", "Pytaj"), when (auth) { "key" -> 1; "ask" -> 2; else -> 0 }) { auth = listOf("password", "key", "ask")[it]; authUi() }, LinearLayout.LayoutParams(-1, -2))
            slot.removeAllViews(); pass = null
            when (auth) {
                "password" -> { val has = Vault.has(this, p.secretId); val (v, e) = field("Hasło", typed ?: "", if (has) "zapisane — wpisz, żeby zmienić" else "", secret = true); pass = e; slot.addView(v, ui.lp(10)); slot.addView(ui.hint("Szyfrowane kluczem w telefonie. Nie trafia do kopii ustawień.")) }
                "key" -> {
                    val ks = SshStore.keys(this)
                    if (ks.isEmpty()) { slot.addView(ui.hint("Nie masz jeszcze klucza. Utwórz go, a potem użyj „Zainstaluj na serwerze” w zakładce Klucze.")); slot.addView(ui.button("Utwórz klucz") { newKey { keyId = it; authUi() } }, ui.lp(8)) }
                    else { if (ks.none { it.id == keyId }) keyId = ks[0].id
                        for (k in ks) slot.addView(ui.row(if (k.id == keyId) "◉" else "○", k.name, k.type, null, { keyId = k.id; authUi() })) }
                }
                else -> slot.addView(ui.hint("Zapytam o hasło przy każdym połączeniu i nigdzie go nie zapiszę."))
            }
        }
        authUi(); root.addView(seg); root.addView(slot)

        root.addView(ui.header("Kolor"))
        var color = p.color; val cr = LinearLayout(this)
        fun colors() { cr.removeAllViews(); for (c in COLORS) cr.addView(TextView(this).apply { text = if (c == color) "✓" else ""; gravity = Gravity.CENTER; setTextColor(Colors.onColor(if (c == 0) Ui.CARD2 else c)); textSize = 16f; background = ui.rounded(if (c == 0) Ui.CARD2 else c, 18); contentDescription = "Kolor"; setOnClickListener { color = c; colors() } }, LinearLayout.LayoutParams(0, ui.dp(36), 1f).apply { rightMargin = ui.dp(5) }) }
        colors(); root.addView(cr)

        var tmux = p.tmux; var legacy = p.legacy
        val adv = ui.vbox().apply { visibility = View.GONE }
        val advBtn = ui.link("Więcej opcji ▾") {}; advBtn.setOnClickListener { adv.visibility = if (adv.visibility == View.GONE) View.VISIBLE else View.GONE; advBtn.text = if (adv.visibility == View.VISIBLE) "Mniej opcji ▴" else "Więcej opcji ▾" }
        root.addView(advBtn, ui.lp(14))
        adv.addView(switch("Nieprzerwana sesja (tmux)", "Programy działają dalej, gdy zniknie internet. Serwer musi mieć tmux.", tmux) { tmux = it })
        val (sv1, startup) = field("Polecenie po połączeniu", p.startup, "np. cd /var/www && ls", mono = true); adv.addView(sv1, ui.lp(10))
        val (gv, group) = field("Grupa", p.group, "np. Dom, Praca"); adv.addView(gv, ui.lp(12))
        val (fv, folder) = field("Folder startowy w Plikach", p.folder, "np. /var/www"); adv.addView(fv, ui.lp(12))
        val (tv1, tun) = field("Przekierowania portów (port w telefonie:adres:port)", p.tunnels, "8080:localhost:80", lines = 2, mono = true); adv.addView(tv1, ui.lp(12))
        val (mv, mac) = field("Adres MAC (do budzenia Wake‑on‑LAN)", p.mac, "AA:BB:CC:DD:EE:FF"); adv.addView(mv, ui.lp(12))
        adv.addView(switch("Stary serwer", "Zgoda na przestarzałe szyfry (stare routery i NAS‑y)", legacy) { legacy = it }, ui.lp(6))
        SshStore.hosts(this).filter { it.name == p.host || it.name == "[${p.host}]:${p.port}" }.forEach { h -> adv.addView(ui.hint("Klucz serwera (${h.type}):\n" + Ssh.fingerprint(java.util.Base64.getDecoder().decode(h.key))).apply { setTextIsSelectable(true) }); adv.addView(ui.link("Zapomnij klucz serwera") { SshStore.forget(this, h.name); Toaster.show(this, "Zapomniano — przy połączeniu zapytam ponownie") }) }
        root.addView(adv)
        if (p.tmux || p.startup.isNotBlank() || p.tunnels.isNotBlank() || p.mac.isNotBlank() || p.legacy) advBtn.performClick()

        fun collect(): SshStore.Profile? {
            // wklejone „jan@serwer:2222” w polu adresu też rozumiemy
            val h0 = host.text.toString().trim(); val q = if (h0.contains('@') || h0.startsWith("ssh")) SshStore.parse(h0) else null
            val h = q?.host ?: h0
            if (h.isEmpty() || h.contains(' ')) { host.error = "Wpisz adres"; host.requestFocus(); return null }
            val u = user.text.toString().trim().ifEmpty { q?.user ?: "" }
            if (u.isEmpty()) { user.error = "Wpisz użytkownika"; user.requestFocus(); return null }
            val po = (if (q != null && q.port != 22) q.port else port.text.toString().toIntOrNull() ?: 22); if (po !in 1..65535) { port.error = "1–65535"; return null }
            val bad = tun.text.toString().lines().filter { it.isNotBlank() }.firstOrNull { SshStore.tunnels(it).isEmpty() }
            if (bad != null) { if (adv.visibility == View.GONE) advBtn.performClick(); tun.error = "Zapis: 8080:localhost:80"; tun.requestFocus(); return null }
            if (mac.text.isNotBlank() && NetTools.parseMac(mac.text.toString()) == null) { if (adv.visibility == View.GONE) advBtn.performClick(); mac.error = "Zapis: AA:BB:CC:DD:EE:FF"; mac.requestFocus(); return null }
            val n = p.copy(name = name.text.toString().trim(), host = h, port = po, user = u, auth = auth, keyId = keyId, startup = startup.text.toString().trim(), tmux = tmux, tunnels = tun.text.toString().trim(), color = color,
                group = group.text.toString().trim(), mac = mac.text.toString().trim(), folder = folder.text.toString().trim(), legacy = legacy)
            SshStore.saveProfile(this, n)
            val pw = pass?.text?.toString().orEmpty()
            if (auth == "password") { if (pw.isNotEmpty() && !Vault.put(this, n.secretId, pw)) Toaster.show(this, "Telefon nie pozwolił zaszyfrować hasła — zapytam przy połączeniu") } else Vault.put(this, n.secretId, null as String?)
            return n
        }
        val br = ui.hbox()
        br.addView(ui.button("Zapisz") { if (collect() != null) { editing = false; build(); ping() } }, ui.weight())
        br.addView(ui.button("Zapisz i połącz", true) { collect()?.let { editing = false; startActivity(Nav.sshTerminal(this, it.id)) } }, ui.weight(1f, 8))
        root.addView(br, ui.lp(20))
    }

    private fun importConfig() {
        val b = ui.vbox(20); val (v, e) = field("Wklej treść pliku ~/.ssh/config", "", "Host nas\n  HostName 192.168.1.10\n  User jan", lines = 6, mono = true); b.addView(v)
        AlertDialog.Builder(this).setTitle("Wczytaj serwery").setView(b).setPositiveButton("Wczytaj") { _, _ ->
            val l = SshStore.parseConfig(e.text.toString()); l.forEach { SshStore.saveProfile(this, it.copy(auth = "password", user = it.user.ifBlank { "root" })) }
            Toaster.show(this, if (l.isEmpty()) "Nie znalazłem serwerów w tekście" else "Dodano: ${l.size}"); build(); ping()
        }.setNegativeButton("Anuluj", null).show()
    }

    // ---------- komendy ----------

    private fun snippets() {
        root.addView(ui.hint("Twoje najczęstsze polecenia. W terminalu masz je pod ⚡. Można je też uruchomić bez terminala albo dać na kafelek widgetu.", size = 14f), ui.lp(6))
        val l = SshStore.snippets(this).sortedByDescending { it.used }; val c = ui.card(6)
        for ((i, sn) in l.withIndex()) {
            if (i > 0) c.addView(ui.divider())
            val srv = SshStore.profile(this, sn.profile)?.title
            c.addView(ui.row("", sn.name + if (sn.confirm) "  ⚠" else "", sn.cmd + (srv?.let { "\n→ $it" } ?: ""), "Uruchom", { editSnippet(sn, "") { build() } }).apply {
                (getChildAt(childCount - 1) as TextView).apply { setPadding(ui.dp(10), ui.dp(14), ui.dp(10), ui.dp(14)); setOnClickListener { runWhere(sn) } }
            })
        }
        if (l.isEmpty()) c.addView(ui.hint("Brak komend."))
        root.addView(c, ui.lp(10))
        root.addView(ui.button("+ Nowa komenda", true) { editSnippet(null, "") { build() } }, ui.lp(12))
    }

    private fun runWhere(sn: SshStore.Snippet) {
        val ps = SshStore.profiles(this).filter { sn.profile.isEmpty() || it.id == sn.profile }.sortedByDescending { it.lastUsed }
        when { ps.isEmpty() -> Toaster.show(this, "Najpierw dodaj serwer"); ps.size == 1 -> startActivity(Nav.sshRun(this, ps[0].id, sn.id))
            else -> AlertDialog.Builder(this).setTitle("Na którym serwerze?").setItems(ps.map { it.title }.toTypedArray()) { _, i -> startActivity(Nav.sshRun(this, ps[i].id, sn.id)) }.show() }
    }

    // ---------- klucze ----------

    private fun keys() {
        root.addView(ui.hint("Klucz zastępuje hasło: część prywatna zostaje zaszyfrowana w telefonie, a publiczną dodajesz na serwer.", size = 14f), ui.lp(6))
        val ks = SshStore.keys(this)
        for (k in ks) {
            val c = ui.card()
            c.addView(ui.text(k.name, 17f, Ui.FG, true)); c.addView(ui.text(k.type + " · " + try { Ssh.fingerprint(java.util.Base64.getDecoder().decode(k.pub.split(' ')[1])).take(26) + "…" } catch (_: Throwable) { "" }, 13f, Ui.DIM))
            c.addView(ui.chipRow(ui.chip("Zainstaluj na serwerze", false) { installKey(k) }, ui.chip("Kopiuj publiczny", false) { copy(k.pub) }, ui.chip("Usuń", false) {
                val used = SshStore.profiles(this).filter { it.auth == "key" && it.keyId == k.id }
                AlertDialog.Builder(this).setTitle("Usunąć klucz „${k.name}”?").setMessage((if (used.isNotEmpty()) "Używają go: ${used.joinToString { it.title }}.\n" else "") + "Klucza prywatnego nie da się odzyskać.").setPositiveButton("Usuń") { _, _ -> SshStore.deleteKey(this, k.id); build() }.setNegativeButton("Anuluj", null).show()
            }), ui.lp(6))
            root.addView(c, ui.lp(10))
        }
        root.addView(ui.button("+ Utwórz klucz", true) { newKey { build() } }, ui.lp(14))
        root.addView(ui.button("Importuj klucz z pliku") { try { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQ_KEY) } catch (_: Throwable) { Toaster.show(this, "Brak aplikacji do wyboru pliku") } }, ui.lp(8))
        root.addView(ui.button("Wklej klucz prywatny") {
            val b = ui.vbox(20); val (v, e) = field("Klucz prywatny", "", "-----BEGIN OPENSSH PRIVATE KEY-----", lines = 5, mono = true); b.addView(v)
            AlertDialog.Builder(this).setTitle("Wklej klucz").setView(b).setPositiveButton("Dalej") { _, _ -> importKey(e.text.toString().toByteArray(), "wklejony") }.setNegativeButton("Anuluj", null).show()
        }, ui.lp(8))
    }

    private fun newKey(done: (String) -> Unit) {
        val b = ui.vbox(20); val (v, e) = field("Nazwa", "Telefon"); b.addView(v); var rsa = false
        b.addView(switch("RSA 4096", "Tylko dla starych serwerów; domyślnie Ed25519", false) { rsa = it }, ui.lp(6))
        AlertDialog.Builder(this).setTitle("Nowy klucz").setView(b).setPositiveButton("Utwórz") { _, _ ->
            val n = e.text.toString().trim().ifEmpty { "Telefon" }; Toaster.show(this, "Tworzę klucz…")
            bg({ Ssh.generate(if (rsa) "rsa" else "ed25519", "pixelwidget-" + n.lowercase().replace(Regex("[^a-z0-9]+"), "-")).let { k -> val key = SshStore.Key(java.util.UUID.randomUUID().toString().take(8), n, k.type, k.pub, false); check(SshStore.addKey(this, key, k.private, null)); key.id } }) { r ->
                r.onSuccess { done(it) }.onFailure { Toaster.show(this, "Nie udało się utworzyć klucza") }
            }
        }.setNegativeButton("Anuluj", null).show()
    }

    private fun importKey(data: ByteArray, name: String, pass: String? = null) {
        bg({ Ssh.import(data, pass, name) }) { r ->
            r.onSuccess { k -> val key = SshStore.Key(java.util.UUID.randomUUID().toString().take(8), name, k.type, k.pub, pass != null)
                Toaster.show(this, if (SshStore.addKey(this, key, k.private, pass)) "Dodano klucz ${k.type}" else "Telefon nie pozwolił zaszyfrować klucza"); build() }
            .onFailure { t -> when (t.message) {
                "needpass", "badpass" -> askSecret(name, if (t.message == "badpass") "Złe hasło. Hasło do klucza" else "Klucz jest zaszyfrowany. Hasło do klucza", false, false) { a -> if (a != null) importKey(data, name, a.text) }
                "public" -> msg("To jest klucz publiczny", "Potrzebny jest plik prywatny — zwykle ta sama nazwa bez końcówki .pub.")
                else -> msg("Nie da się odczytać klucza", "Obsługiwane są klucze OpenSSH, PEM i PuTTY (.ppk).")
            } }
        }
    }

    private fun msg(t: String, m: String) { AlertDialog.Builder(this).setTitle(t).setMessage(m).setPositiveButton("OK", null).show() }

    private fun installKey(k: SshStore.Key) {
        val ps = SshStore.profiles(this); if (ps.isEmpty()) { Toaster.show(this, "Najpierw dodaj serwer"); return }
        AlertDialog.Builder(this).setTitle("Na którym serwerze?").setItems(ps.map { it.title }.toTypedArray()) { _, i ->
            val p = ps[i]; Toaster.show(this, "Łączę z ${p.title}…")
            bg({ SshManager.withSession(this, p) { Ssh.exec(it, SshFiles.installKeyCmd(k.pub), 15000) } }) { r ->
                r.onSuccess { x -> if (!x.ok) msg("Nie udało się", x.err.ifBlank { "Kod ${x.code}" }) else AlertDialog.Builder(this).setTitle("Klucz działa na ${p.title}").setMessage("Czy od teraz logować się tym kluczem zamiast hasła?")
                    .setPositiveButton("Tak") { _, _ -> SshStore.saveProfile(this, p.copy(auth = "key", keyId = k.id)); Toaster.show(this, "Ustawiono") }.setNegativeButton("Nie", null).show() }
                .onFailure { msg("Nie udało się", Ssh.explain(it, p)) }
            }
        }.show()
    }

    @Deprecated("") override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(req, res, data)
        val u: Uri = data?.data ?: return
        if (req == REQ_KEY && res == RESULT_OK) {
            val name = try { contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } } catch (_: Throwable) { null } ?: "klucz"
            bg({ contentResolver.openInputStream(u)!!.use { i -> val o = java.io.ByteArrayOutputStream(); val b = ByteArray(8192); while (true) { val n = i.read(b); if (n < 0 || o.size() > 100_000) break; o.write(b, 0, n) }; o.toByteArray() } }) { r -> r.onSuccess { importKey(it, name) }.onFailure { Toaster.show(this, "Nie udało się odczytać pliku") } }
        }
    }

    // ---------- opcje ----------

    private fun options() {
        val o = SshStore.opts(this); fun save() = SshStore.saveOpts(this, o)
        root.addView(ui.header("Bezpieczeństwo"))
        ui.card(10).also { c ->
            c.addView(switch("Blokada ekranu", "Pytaj o odcisk palca lub PIN przy otwieraniu SSH", o.lock) { o.lock = it; save(); if (it && !(getSystemService(KEYGUARD_SERVICE) as android.app.KeyguardManager).isDeviceSecure) Toaster.show(this, "Najpierw ustaw blokadę ekranu w telefonie") }); c.addView(ui.divider())
            c.addView(switch("Ukryj przed zrzutami ekranu", "Także w podglądzie ostatnich aplikacji (działa po ponownym otwarciu)", o.secure) { o.secure = it; save() }); root.addView(c)
        }
        root.addView(ui.header("Terminal"))
        ui.card(10).also { c ->
            c.addView(ui.row("", "Kolory", TermScheme.byId(o.scheme).name, "›", { val a = TermScheme.ALL; AlertDialog.Builder(this).setTitle("Kolory terminala").setSingleChoiceItems(a.map { it.name }.toTypedArray(), a.indexOfFirst { it.id == o.scheme }) { d, i -> o.scheme = a[i].id; save(); d.dismiss(); build() }.show() })); c.addView(ui.divider())
            c.addView(switch("Pasek klawiszy", "Esc, Tab, Ctrl, strzałki pod terminalem", o.keysRow) { o.keysRow = it; save() }); c.addView(ui.divider())
            c.addView(ui.row("", "Klawisze na pasku", o.extraKeys, "›", { editKeys(o) })); c.addView(ui.divider())
            c.addView(switch("Pole wpisywania", "Osobne pole z podpowiedziami klawiatury i dyktowaniem", o.inputBar) { o.inputBar = it; save() }); c.addView(ui.divider())
            c.addView(switch("Głośność zmienia rozmiar tekstu", null, o.volumeFont) { o.volumeFont = it; save() }); c.addView(ui.divider())
            c.addView(switch("Migający kursor", null, o.ligCursorBlink) { o.ligCursorBlink = it; save() }); c.addView(ui.divider())
            c.addView(switch("Wibracja na dzwonek", null, o.bell) { o.bell = it; save() }); root.addView(c)
        }
        root.addView(ui.header("Połączenie"))
        ui.card(10).also { c ->
            c.addView(switch("Łącz ponownie po zerwaniu", "Do 6 prób, coraz rzadziej", o.reconnect) { o.reconnect = it; save() }); c.addView(ui.divider())
            c.addView(switch("Nie wygaszaj ekranu", "Gdy terminal jest otwarty i połączony", o.keepScreen) { o.keepScreen = it; save() }); root.addView(c)
        }
        if (!Config.load(this).keepAlive) root.addView(ui.hint("Włącz „tryb niezawodny” (Ustawienia → Działanie w tle), żeby sesje nie znikały po wyjściu z aplikacji.", Ui.ORANGE), ui.lp(8))
        root.addView(ui.link("Wczytaj serwery z ~/.ssh/config") { importConfig() }, ui.lp(12))
    }

    private fun editKeys(o: SshStore.Opts) {
        val b = ui.vbox(20); val (v, e) = field("Klawisze po kolei, oddzielone spacją", o.extraKeys, lines = 3, mono = true); b.addView(v)
        b.addView(ui.hint("Dostępne: ESC TAB CTRL ALT LEFT UP DOWN RIGHT HOME END PGUP PGDN INS DEL BKSP ENTER F1–F12. ^C to Ctrl+C. Inne znaki i słowa zostaną wpisane."))
        AlertDialog.Builder(this).setTitle("Pasek klawiszy").setView(b).setPositiveButton("Zapisz") { _, _ -> o.extraKeys = e.text.toString().trim().ifBlank { SshStore.DEFAULT_KEYS }; SshStore.saveOpts(this, o); build() }
            .setNeutralButton("Domyślne") { _, _ -> o.extraKeys = SshStore.DEFAULT_KEYS; SshStore.saveOpts(this, o); build() }.setNegativeButton("Anuluj", null).show()
    }
}
