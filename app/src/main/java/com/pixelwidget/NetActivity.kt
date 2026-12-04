package com.pixelwidget

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Bundle
import android.view.Gravity
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Narzędzie „Sieć”: Wi‑Fi i adresy, publiczne IP, ping, porty, DNS, skan sieci lokalnej, Wake‑on‑LAN. */
class NetActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var root: LinearLayout
    private var tab = 0
    private var output: TextView? = null
    private var publicIp: String? = null
    private var host = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        try { window.statusBarColor = Ui.BG; window.navigationBarColor = Ui.BG } catch (_: Throwable) {}
        val sv = ScrollView(this).apply { setBackgroundColor(Ui.BG); isFillViewport = true }
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(16), ui.dp(18), ui.dp(16), ui.dp(28)) }
        sv.addView(root)
        setContentView(sv)
        host = prefs().getString("host", "") ?: ""
        build()
        Thread {
            val ip = try { java.net.URL("https://api.ipify.org").openConnection().apply { connectTimeout = 4000; readTimeout = 4000 }.getInputStream().bufferedReader().readText().trim() } catch (_: Throwable) { null }
            runOnUiThread { publicIp = ip ?: "—"; if (tab == 0) build() }
        }.start()
        if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION), 71)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults); build()
    }

    private fun prefs() = getSharedPreferences("pixelwidget_net", Context.MODE_PRIVATE)

    private fun build() {
        root.removeAllViews()
        output = null
        val head = ui.hbox()
        head.addView(ImageView(this).apply { setImageBitmap(Tools.icon(this@NetActivity, "net", Tools.theme(this@NetActivity), ui.dp(44), false)) }, LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)))
        head.addView(ui.title("Sieć").apply { setPadding(ui.dp(12), 0, 0, 0) }, ui.weight())
        root.addView(head)
        root.addView(ui.segmented(listOf("Informacje", "Narzędzia", "Skan LAN", "WoL"), tab) { tab = it; build() }, ui.lp(12))
        when (tab) {
            0 -> info()
            1 -> tools()
            2 -> scan()
            else -> wol()
        }
    }

    // ---------- informacje ----------

    private class Row(val k: String, val v: String)

    private fun gather(): List<Row> {
        val out = ArrayList<Row>()
        val cm = getSystemService(ConnectivityManager::class.java)
        val net = cm.activeNetwork
        val caps = net?.let { cm.getNetworkCapabilities(it) }
        val lp: LinkProperties? = net?.let { cm.getLinkProperties(it) }
        val type = when {
            caps == null -> "brak połączenia"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi‑Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "sieć komórkowa"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            else -> "inne"
        }
        out += Row("Połączenie", type + if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) " (przez VPN)" else "")
        if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) {
            val wi = (if (android.os.Build.VERSION.SDK_INT >= 29) caps.transportInfo as? WifiInfo else null) ?: legacyWifi()
            val ssid = wi?.ssid?.trim('"')?.takeIf { it.isNotBlank() && it != "<unknown ssid>" } ?: "(nazwa ukryta — zgoda na lokalizację)"
            out += Row("Sieć Wi‑Fi", ssid)
            wi?.let {
                out += Row("Sygnał", "${it.rssi} dBm (" + when { it.rssi > -55 -> "bardzo dobry"; it.rssi > -67 -> "dobry"; it.rssi > -75 -> "słaby"; else -> "bardzo słaby" } + ")")
                out += Row("Pasmo", (if (it.frequency > 5900) "6 GHz" else if (it.frequency > 4900) "5 GHz" else "2,4 GHz") + " · kanał ${channel(it.frequency)}")
                out += Row("Prędkość łącza", "${it.linkSpeed} Mb/s")
                if (!it.bssid.isNullOrBlank() && it.bssid != "02:00:00:00:00:00") out += Row("Punkt dostępowy (BSSID)", it.bssid)
            }
        }
        lp?.linkAddresses?.forEach { la ->
            val a = la.address
            if (a is Inet4Address) out += Row("Adres IPv4", "${a.hostAddress}/${la.prefixLength}")
            else if (!a.isLinkLocalAddress) out += Row("Adres IPv6", a.hostAddress ?: "")
        }
        lp?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress?.let { out += Row("Brama", it) }
        lp?.dnsServers?.takeIf { it.isNotEmpty() }?.let { out += Row("DNS", it.joinToString(", ") { d -> d.hostAddress ?: "" }) }
        if (android.os.Build.VERSION.SDK_INT >= 28) lp?.privateDnsServerName?.let { out += Row("Prywatny DNS", it) }
        lp?.interfaceName?.let { out += Row("Interfejs", it) }
        out += Row("Publiczne IP", publicIp ?: "sprawdzam…")
        return out
    }

    @Suppress("DEPRECATION")
    private fun legacyWifi(): WifiInfo? = try { applicationContext.getSystemService(WifiManager::class.java).connectionInfo } catch (_: Throwable) { null }

    private fun channel(f: Int) = when { f in 2412..2484 -> if (f == 2484) 14 else (f - 2407) / 5; f in 5000..5900 -> (f - 5000) / 5; f > 5900 -> (f - 5950) / 5; else -> 0 }

    private fun info() {
        val rows = gather()
        val c = ui.card(6)
        for ((i, r) in rows.withIndex()) {
            if (i > 0) c.addView(ui.divider())
            c.addView(ui.row("", r.k, null, null).apply {
                addView(ui.text(r.v, 14f, Ui.FG).apply { gravity = Gravity.END; setTextIsSelectable(true) }, LinearLayout.LayoutParams(0, -2, 1.3f))
            })
        }
        root.addView(c)
        root.addView(ui.button("📋 Kopiuj wszystko") {
            copy(rows.joinToString("\n") { "${it.k}: ${it.v}" })
        }, ui.lp(10))
    }

    private fun copy(t: String) { getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Sieć", t)); Toaster.show(this, "Skopiowano") }

    // ---------- ping / porty / DNS ----------

    private fun input(hint: String, value: String): EditText = EditText(this).apply {
        this.hint = hint; setText(value); setTextColor(Ui.FG); setHintTextColor(Ui.DIM); textSize = 16f; setSingleLine()
        background = ui.rounded(Ui.CARD, 12); setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
    }

    private fun out(): TextView {
        val t = TextView(this).apply {
            textSize = 13f; setTextColor(Ui.FG); typeface = android.graphics.Typeface.MONOSPACE; setTextIsSelectable(true)
            background = ui.rounded(Ui.CARD, 12); setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
        }
        output = t
        return t
    }

    private fun append(t: TextView, line: String) = runOnUiThread { t.append(line + "\n") }

    private fun tools() {
        val h = input("Adres lub nazwa (np. 192.168.1.1, uam.pl)", host)
        root.addView(h)
        val ports = input("Porty (np. 22,80,443,3389)", prefs().getString("ports", "22,80,443,445,3389") ?: "")
        root.addView(ports, ui.lp(8))
        val r = ui.hbox()
        val o = out()
        fun go(f: (String) -> Unit) {
            host = h.text.toString().trim(); prefs().edit().putString("host", host).putString("ports", ports.text.toString()).apply()
            if (host.isEmpty()) { Toaster.show(this, "Wpisz adres"); return }
            o.text = ""
            Thread { try { f(host) } catch (t: Throwable) { append(o, "Błąd: ${t.message}") } }.start()
        }
        r.addView(ui.button("Ping", true) { go { ping(it, o) } }, ui.weight())
        r.addView(ui.button("Porty") { go { portScan(it, ports.text.toString(), o) } }, ui.weight(1f, 6))
        r.addView(ui.button("DNS") { go { dns(it, o) } }, ui.weight(1f, 6))
        root.addView(r, ui.lp(10))
        root.addView(o, ui.lp(10))
        root.addView(ui.link("📋 Kopiuj wynik", Ui.DIM) { copy(o.text.toString()) }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }, ui.lp(4))
    }

    private fun ping(h: String, o: TextView) {
        append(o, "ping $h …")
        val p = ProcessBuilder("/system/bin/ping", "-c", "4", "-W", "2", h).redirectErrorStream(true).start()
        p.inputStream.bufferedReader().forEachLine { append(o, it) }
        if (!p.waitFor(15, TimeUnit.SECONDS)) p.destroy()
    }

    private fun portScan(h: String, list: String, o: TextView) {
        val ports = list.split(',', ' ', ';').mapNotNull { it.trim().toIntOrNull() }.filter { it in 1..65535 }.distinct().take(200)
        val addr = InetAddress.getByName(h)
        append(o, "${addr.hostAddress} — sprawdzam ${ports.size} portów…")
        val ex = Executors.newFixedThreadPool(24)
        val res = ports.map { p -> ex.submit<Pair<Int, Boolean>> { p to try { Socket().use { s -> s.connect(InetSocketAddress(addr, p), 1500); true } } catch (_: Throwable) { false } } }
        for (f in res) { val (p, open) = f.get(); append(o, "%5d  %s %s".format(p, if (open) "OTWARTY " else "zamknięty", service(p))) }
        ex.shutdown()
    }

    private fun service(p: Int) = when (p) { 21 -> "FTP"; 22 -> "SSH"; 23 -> "Telnet"; 25 -> "SMTP"; 53 -> "DNS"; 80 -> "HTTP"; 110 -> "POP3"; 139 -> "NetBIOS"; 143 -> "IMAP"; 443 -> "HTTPS"; 445 -> "SMB"; 548 -> "AFP"; 631 -> "IPP (drukarka)"; 3306 -> "MySQL"; 3389 -> "RDP"; 5900 -> "VNC"; 8080 -> "HTTP-alt"; 9100 -> "drukarka (RAW)"; else -> "" }

    private fun dns(h: String, o: TextView) {
        val t0 = System.currentTimeMillis()
        val all = InetAddress.getAllByName(h)
        append(o, "$h → (${System.currentTimeMillis() - t0} ms)")
        for (a in all) append(o, "  ${a.hostAddress}")
        try { val rev = InetAddress.getByName(all.first().hostAddress).canonicalHostName; append(o, "nazwa zwrotna: $rev") } catch (_: Throwable) {}
    }

    // ---------- skan sieci lokalnej ----------

    private fun localNet(): Pair<Inet4Address, Int>? {
        val cm = getSystemService(ConnectivityManager::class.java)
        val lp = cm.activeNetwork?.let { cm.getLinkProperties(it) } ?: return null
        val la = lp.linkAddresses.firstOrNull { it.address is Inet4Address } ?: return null
        return (la.address as Inet4Address) to la.prefixLength
    }

    private fun scan() {
        val ln = localNet()
        if (ln == null) { root.addView(ui.hint("Brak sieci IPv4 (połącz się z Wi‑Fi).")); return }
        val (addr, prefix) = ln
        root.addView(ui.hint("Sieć: ${addr.hostAddress}/$prefix. Szukam urządzeń (ping i typowe porty) — do 254 adresów, ok. 10–20 s."))
        val o = out()
        root.addView(ui.button("🔍 Skanuj sieć", true) {
            o.text = ""
            Thread { scanLan(addr, prefix, o) }.start()
        }, ui.lp(10))
        root.addView(o, ui.lp(10))
        root.addView(ui.link("📋 Kopiuj wynik", Ui.DIM) { copy(o.text.toString()) }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }, ui.lp(4))
    }

    private fun scanLan(addr: Inet4Address, prefix: Int, o: TextView) {
        val b = addr.address
        val base = ((b[0].toInt() and 0xFF) shl 24) or ((b[1].toInt() and 0xFF) shl 16) or ((b[2].toInt() and 0xFF) shl 8)
        if (prefix < 24) append(o, "(sieć większa niż /24 — skanuję tylko ${b[0].toInt() and 0xFF}.${b[1].toInt() and 0xFF}.${b[2].toInt() and 0xFF}.0/24)")
        val probePorts = listOf(80, 443, 22, 445, 139, 3389, 8080, 9100, 631, 62078, 5353, 53)
        val ex = Executors.newFixedThreadPool(48)
        val t0 = System.currentTimeMillis()
        val tasks = (1..254).map { i ->
            ex.submit<String?> {
                val ip = InetAddress.getByAddress(byteArrayOf((base shr 24).toByte(), (base shr 16).toByte(), (base shr 8).toByte(), i.toByte()))
                val open = ArrayList<Int>()
                var alive = try { ip.isReachable(400) } catch (_: Throwable) { false }
                for (p in probePorts) {
                    if (open.size >= 4) break
                    val ok = try { Socket().use { s -> s.connect(InetSocketAddress(ip, p), 250); true } } catch (e: java.net.ConnectException) { alive = true; false } catch (_: Throwable) { false }
                    if (ok) { open.add(p); alive = true }
                }
                if (!alive) null
                else {
                    val name = try { ip.canonicalHostName.takeIf { it != ip.hostAddress } } catch (_: Throwable) { null }
                    "%-15s %s%s".format(ip.hostAddress, name ?: "", if (open.isEmpty()) "" else "  [" + open.joinToString(",") { p -> service(p).ifEmpty { "$p" } } + "]") +
                        if (ip == addr) "  ← ten telefon" else ""
                }
            }
        }
        var n = 0
        for (t in tasks) { val r = try { t.get(8, TimeUnit.SECONDS) } catch (_: Throwable) { null }; if (r != null) { n++; append(o, r) } }
        ex.shutdownNow()
        append(o, "\nZnaleziono: $n urządzeń (${(System.currentTimeMillis() - t0) / 1000} s). Niektóre urządzenia nie odpowiadają na skan.")
    }

    // ---------- Wake-on-LAN ----------

    private fun wolList(): JSONArray = try { JSONArray(prefs().getString("wol", "[]")) } catch (_: Throwable) { JSONArray() }

    private fun wol() {
        root.addView(ui.hint("Budzi komputer w tej samej sieci (musi mieć włączone Wake‑on‑LAN w BIOS/UEFI i karcie sieciowej)."))
        val list = wolList()
        val c = ui.card(6)
        if (list.length() == 0) c.addView(ui.hint("Brak zapisanych komputerów."))
        for (i in 0 until list.length()) {
            val o = list.getJSONObject(i)
            if (i > 0) c.addView(ui.divider())
            c.addView(ui.row("🖥", o.optString("name"), o.optString("mac") + " · " + o.optString("bcast"), "Obudź", {
                Thread {
                    val ok = sendWol(o.optString("mac"), o.optString("bcast"))
                    runOnUiThread { Toaster.show(this, if (ok) "Wysłano pakiet budzący do „${o.optString("name")}”" else "Nie udało się wysłać — sprawdź adres MAC") }
                }.start()
            }, {
                AlertDialog.Builder(this).setTitle("Usunąć „${o.optString("name")}”?").setPositiveButton("Usuń") { _, _ ->
                    val n = JSONArray(); for (k in 0 until list.length()) if (k != i) n.put(list.get(k)); prefs().edit().putString("wol", n.toString()).apply(); build()
                }.setNegativeButton("Anuluj", null).show()
            }))
        }
        root.addView(c, ui.lp(8))
        root.addView(ui.button("+ Dodaj komputer") { addWol() }, ui.lp(10))
    }

    private fun addWol() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0) }
        val name = EditText(this).apply { hint = "Nazwa (np. PC w pracowni)" }
        val mac = EditText(this).apply { hint = "Adres MAC (AA:BB:CC:DD:EE:FF)" }
        val ln = localNet()
        val defB = ln?.let { (a, _) -> a.hostAddress!!.substringBeforeLast('.') + ".255" } ?: "255.255.255.255"
        val bc = EditText(this).apply { hint = "Adres rozgłoszeniowy"; setText(defB) }
        box.addView(name); box.addView(mac); box.addView(bc)
        AlertDialog.Builder(this).setTitle("Komputer do budzenia").setView(box)
            .setPositiveButton("Zapisz") { _, _ ->
                val m = mac.text.toString().trim()
                if (parseMac(m) == null) { Toaster.show(this, "Nieprawidłowy adres MAC"); return@setPositiveButton }
                val l = wolList(); l.put(JSONObject().put("name", name.text.toString().ifBlank { m }).put("mac", m).put("bcast", bc.text.toString().ifBlank { defB }))
                prefs().edit().putString("wol", l.toString()).apply(); build()
            }.setNegativeButton("Anuluj", null).show()
    }

    private fun parseMac(m: String): ByteArray? {
        val hex = m.replace(Regex("[^0-9A-Fa-f]"), "")
        if (hex.length != 12) return null
        return ByteArray(6) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    private fun sendWol(m: String, bcast: String): Boolean = try {
        val mac = parseMac(m) ?: throw IllegalArgumentException()
        val pkt = ByteArray(6 + 16 * 6)
        for (i in 0 until 6) pkt[i] = 0xFF.toByte()
        for (i in 0 until 16) System.arraycopy(mac, 0, pkt, 6 + i * 6, 6)
        DatagramSocket().use { s ->
            s.broadcast = true
            val a = InetAddress.getByName(bcast)
            for (port in listOf(9, 7)) s.send(DatagramPacket(pkt, pkt.size, a, port))
        }
        true
    } catch (_: Throwable) { false }
}
