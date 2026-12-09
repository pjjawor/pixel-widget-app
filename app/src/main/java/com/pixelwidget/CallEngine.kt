package com.pixelwidget

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import com.pixelwidget.shell.AdbManager
import com.pixelwidget.shell.CallDaemon
import io.github.muntashirakon.adb.android.AdbMdns
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Silnik nagrywania rozmów w trybie pełnym: parowanie z debugowaniem bezprzewodowym (raz), połączenie,
 * uruchomienie procesu pomocniczego jako „shell” i rozmowa z nim przez lokalne gniazdo.
 * Po restarcie telefonu: jeśli aplikacja ma WRITE_SECURE_SETTINGS (nadawane przy parowaniu), sama włącza
 * debugowanie bezprzewodowe (wymaga Wi‑Fi) i uruchamia proces pomocniczy.
 */
object CallEngine {
    private const val P = "pixelwidget_callrec"
    private const val CH = "callrec_setup"
    const val NID_PAIR = 7401

    private fun p(ctx: Context) = ctx.getSharedPreferences(P, Context.MODE_PRIVATE)

    fun token(ctx: Context): String {
        val sp = p(ctx)
        return sp.getString("token", null) ?: java.util.UUID.randomUUID().toString().replace("-", "").also { sp.edit().putString("token", it).apply() }
    }

    /** Wersja procesu pomocniczego = moment instalacji APK (po aktualizacji aplikacji uruchamiamy go od nowa). */
    fun version(ctx: Context): Int = try {
        (ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime / 1000 % Int.MAX_VALUE).toInt()
    } catch (_: Throwable) { 1 }

    fun paired(ctx: Context) = p(ctx).getBoolean("paired", false)
    private const val LOG = "/data/local/tmp/pixelwidget-rec.log"
    @Volatile var lastGrant: String? = null

    /** Ręczne połączenie (IP:port z ekranu „Debugowanie bezprzewodowe”), gdy wykrywanie w sieci zawodzi. */
    fun connectManual(ctx: Context, host: String, port: Int): Boolean = try {
        manager(ctx).connect(host, port)
    } catch (t: Throwable) { lastError = "Połączenie $host:$port: ${t.javaClass.simpleName} ${t.message ?: ""}"; false }

    /** Krok po kroku: co działa, a co nie (do pokazania użytkownikowi). */
    fun diagnose(ctx: Context): String {
        val sb = StringBuilder()
        fun line(ok: Boolean?, t: String) { sb.append(when (ok) { true -> "✓ "; false -> "✗ "; null -> "• " }).append(t).append('\n') }
        val cr = ctx.contentResolver
        val dev = try { Settings.Global.getInt(cr, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1 } catch (_: Throwable) { false }
        line(dev, "Opcje programisty")
        val wifiAdb = try { Settings.Global.getInt(cr, "adb_wifi_enabled", 0) == 1 } catch (_: Throwable) { false }
        line(wifiAdb, "Debugowanie bezprzewodowe" + if (!wifiAdb) " — wyłączone" else "")
        line(paired(ctx), "Sparowano z aplikacją")
        line(canWriteSecure(ctx), "Samodzielne włączanie po restarcie (uprawnienie)")
        val conn = connect(ctx, 10000)
        line(conn, "Połączenie z debugowaniem" + if (!conn) " — ${lastError ?: ""}" else "")
        if (conn) {
            val id = shell(ctx, "id", 5000)?.trim().orEmpty()
            line(id.contains("uid=2000"), "Polecenie jako shell: " + id.take(60))
            val ok = startDaemon(ctx)
            lastGrant?.let { g -> if (g.contains("Exception")) line(false, "Nadawanie uprawnień: " + g.lines().firstOrNull { it.contains("Exception") }?.take(120)) }
            line(ok, "Proces pomocniczy" + if (!ok) " — ${lastError ?: ""}" else " działa")
            if (ok) {
                for (i in 0 until 40) { alive(ctx); if (initState != "pending") break; Thread.sleep(250) }
                val st = initState ?: "?"
                line(st == "ok", "Przygotowanie dźwięku" + if (st == "ok") "" else " — $st")
                if (st != "ok") shell(ctx, "tail -n 25 $LOG 2>&1", 5000)?.trim()?.takeIf { it.isNotEmpty() }?.let { sb.append("Log:\n").append(it.take(1500)).append('\n') }
            }
            if (ok) for (src in listOf("call", "mic", "play")) {
                val p = probe(ctx, src)
                line(p?.ok, "Źródło „$src”" + (p?.err?.let { " — $it" } ?: ""))
            }
        }
        return sb.toString().trim()
    }
    fun canWriteSecure(ctx: Context) = ctx.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED
    @Volatile var lastError: String? = null

    // ---------- rozmowa z procesem pomocniczym ----------

    @Suppress("UNUSED_PARAMETER")
    private fun open(ctx: Context): Pair<java.net.Socket, Pair<InputStream, OutputStream>>? = try {
        val s = java.net.Socket()
        s.connect(java.net.InetSocketAddress("127.0.0.1", CallDaemon.PORT), 1500)
        s.tcpNoDelay = true
        s.soTimeout = 4000
        s to (s.inputStream to s.outputStream)
    } catch (t: Throwable) { lastConnErr = "${t.javaClass.simpleName}: ${t.message ?: ""}"; null }
    @Volatile var lastConnErr: String? = null

    private fun line(i: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val c = i.read()
            if (c < 0) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString()
            sb.append(c.toChar())
            if (sb.length > 500) return sb.toString()
        }
    }

    /** Wysyła polecenie, zwraca pierwszą linię odpowiedzi (null = proces nie działa). */
    fun command(ctx: Context, cmd: String, timeoutMs: Int = 4000): String? {
        val (s, io) = open(ctx) ?: return null
        return try {
            s.soTimeout = timeoutMs
            io.second.write("${token(ctx)}\n$cmd\n".toByteArray())
            io.second.flush()
            line(io.first)
        } catch (_: Throwable) { null } finally { try { s.close() } catch (_: Throwable) {} }
    }

    /** Proces pomocniczy działa i jest aktualny? */
    fun alive(ctx: Context): Boolean {
        val r = command(ctx, "PING", 1500)
        val parts = r?.split(" ") ?: emptyList()
        initState = parts.getOrNull(4)?.replace('_', ' ')
        val ok = parts.firstOrNull() == "OK" && parts.getOrNull(1)?.toIntOrNull() == version(ctx)
        val up = ok && initState?.startsWith("err") != true
        if (up != engineUp) { engineUp = up; KeepAliveService.refresh(ctx) }
        return ok
    }

    /** Ostatni znany stan procesu pomocniczego (do znaczników w powiadomieniu, bez łączenia się). */
    @Volatile var engineUp = false

    /** Stan przygotowania dźwięku w procesie pomocniczym („ok”, „pending”, „err:…”) z ostatniego PING. */
    @Volatile var initState: String? = null

    fun running(ctx: Context): Boolean = command(ctx, "PING", 1500)?.startsWith("OK") == true

    class Probe(val src: String, val ok: Boolean, val rms: Int, val peak: Int, val err: String?)

    fun probe(ctx: Context, src: String): Probe? {
        val r = command(ctx, "PROBE $src", 5000) ?: return null
        val p = r.split(" ")
        return if (p.getOrNull(1) == "ok") Probe(src, true, p.getOrNull(2)?.toIntOrNull() ?: 0, p.getOrNull(3)?.toIntOrNull() ?: 0, null)
        else Probe(src, false, 0, 0, p.drop(2).joinToString(" "))
    }

    /** Strumień PCM stereo z procesu pomocniczego; zamknięcie gniazda kończy nagrywanie. */
    class Stream(val socket: java.net.Socket, val input: InputStream, val channels: Int)

    fun stream(ctx: Context, left: String, right: String, rate: Int): Stream? {
        val (s, io) = open(ctx) ?: return null
        return try {
            s.soTimeout = 6000
            io.second.write("${token(ctx)}\nREC $left $right $rate\n".toByteArray())
            io.second.flush()
            val r = line(io.first)
            if (r == null || !r.startsWith("OK")) { s.close(); lastError = "Źródło „$left” niedostępne"; null }
            else { s.soTimeout = 0; Stream(s, io.first, r.substringAfter("OK ").trim().toIntOrNull() ?: 1) }
        } catch (t: Throwable) { try { s.close() } catch (_: Throwable) {}; lastError = t.message; null }
    }

    // ---------- debugowanie bezprzewodowe ----------

    private fun manager(ctx: Context): AdbManager = AdbManager.get(ctx)

    /** Łączy z debugowaniem bezprzewodowym (port z mDNS). Wywoływać poza wątkiem UI. */
    fun connect(ctx: Context, timeoutMs: Long = 8000): Boolean {
        val m = try { manager(ctx) } catch (t: Throwable) { lastError = "Klucz ADB: ${t.message}"; return false }
        if (m.isConnected) return true
        // po restarcie: jeśli wolno, sami włączamy debugowanie bezprzewodowe
        if (canWriteSecure(ctx)) try {
            Settings.Global.putInt(ctx.contentResolver, "development_settings_enabled", 1)
            if (Settings.Global.getInt(ctx.contentResolver, "adb_wifi_enabled", 0) != 1) {
                Settings.Global.putInt(ctx.contentResolver, "adb_wifi_enabled", 1)
                Thread.sleep(2500)
            }
        } catch (_: Throwable) {}
        return try {
            m.connectTls(ctx, timeoutMs)
        } catch (t: Throwable) {
            lastError = when {
                t.javaClass.simpleName.contains("Pairing") -> "Telefon nie jest sparowany — przejdź kreator jeszcze raz"
                !wifiConnected(ctx) -> "Telefon nie jest połączony z żadną siecią Wi‑Fi. Samo włączenie Wi‑Fi nie wystarczy — połącz się z dowolną siecią (może być bez internetu, np. hotspot z drugiego telefonu), wtedy uruchomię się sam."
                else -> "Nie mogę połączyć z debugowaniem bezprzewodowym (sprawdź, czy jest włączone w Opcjach programisty): ${t.message}"
            }
            false
        }
    }

    /** Czy telefon jest połączony z jakąś siecią Wi‑Fi (debugowanie bezprzewodowe działa tylko wtedy). */
    @Suppress("DEPRECATION")
    fun wifiConnected(ctx: Context): Boolean = try {
        val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java)
        cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true }
    } catch (_: Throwable) { true }

    /** Polecenie powłoki przez ADB; zwraca wyjście (do 64 KB). */
    fun shell(ctx: Context, cmd: String, timeoutMs: Long = 15000): String? {
        val m = try { manager(ctx) } catch (_: Throwable) { return null }
        if (!m.isConnected && !connect(ctx)) return null
        return try {
            m.openStream("shell:$cmd").use { st ->
                val ins = st.openInputStream()
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(4096)
                val end = System.currentTimeMillis() + timeoutMs
                while (System.currentTimeMillis() < end) {
                    val n = try { ins.read(buf) } catch (_: Throwable) { -1 }
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > 65536) break
                }
                out.toString()
            }
        } catch (t: Throwable) { lastError = t.message; null }
    }

    /**
     * Uruchamia (albo odświeża po aktualizacji) proces pomocniczy. Przy okazji nadaje aplikacji uprawnienia,
     * które pozwalają po restarcie samemu włączyć debugowanie bezprzewodowe i czytać stan rozmów.
     */
    fun startDaemon(ctx: Context): Boolean {
        if (alive(ctx)) return true
        if (running(ctx)) command(ctx, "EXIT", 1500)   // stara wersja po aktualizacji
        val apk = ctx.applicationInfo.sourceDir
        val tok = token(ctx)
        val ver = version(ctx)
        val pkg = ctx.packageName
        val grants = shell(ctx, "pm grant $pkg android.permission.WRITE_SECURE_SETTINGS 2>&1; pm grant $pkg android.permission.READ_PHONE_STATE 2>&1; appops set $pkg PROJECT_MEDIA allow 2>&1; echo OK", 8000)
            ?: run { lastError = "Brak połączenia z debugowaniem: ${lastError ?: "?"}"; return false }
        lastGrant = grants.trim()
        // stare / zawieszone kopie procesu (np. z poprzedniej wersji) zajmują port albo nie odpowiadają
        val cls = CallDaemon::class.java.name
        // wzorzec z [n] nie pasuje do wiersza polecenia samej powłoki, która go wykonuje
        val pat = cls.dropLast(1) + "[" + cls.last() + "]"
        shell(ctx, "for p in \$(ps -A -o PID,ARGS 2>/dev/null | grep '$pat' | awk '{print \$1}'); do kill -9 \$p; done; true", 5000)
        Thread.sleep(300)
        val cmd = "S=; command -v setsid >/dev/null && S=setsid; CLASSPATH='$apk' \$S nohup app_process /system/bin $cls $tok $ver </dev/null >$LOG 2>&1 &"
        shell(ctx, cmd, 6000) ?: return false
        for (i in 0 until 50) {
            Thread.sleep(200)
            if (alive(ctx)) { p(ctx).edit().putBoolean("paired", true).putLong("startedAt", System.currentTimeMillis()).apply(); KeepAliveService.refresh(ctx); return true }
        }
        val log = shell(ctx, "tail -n 12 $LOG 2>&1; echo '--'; ps -A -o PID,ARGS 2>/dev/null | grep '$pat' | head -3", 5000)?.trim().orEmpty()
        // czy proces odpowiada od strony powłoki? (rozróżnia: proces nie działa / aplikacja nie może się połączyć)
        val fromShell = shell(ctx, "printf '%s\\nPING\\n' '$tok' | timeout 3 nc 127.0.0.1 ${CallDaemon.PORT} 2>&1 | head -2", 6000)?.trim().orEmpty()
        lastError = "Proces pomocniczy nie odpowiada." +
            (if (fromShell.startsWith("OK")) " Proces działa, ale aplikacja nie może się z nim połączyć (${lastConnErr ?: "?"}) — sprawdź, czy Pixel Widget nie ma zablokowanej sieci (Xiaomi: Ustawienia aplikacji → Ograniczenia sieci / Oszczędzanie baterii: Bez ograniczeń)." else "") +
            (if (grants.contains("SecurityException")) " Xiaomi: włącz „Debugowanie USB (ustawienia zabezpieczeń)” i spróbuj ponownie." else "") +
            "\nAplikacja→proces: ${lastConnErr ?: "brak odpowiedzi"}" +
            "\nPowłoka→proces: ${fromShell.ifEmpty { "brak odpowiedzi" }.take(120)}" +
            (if (log.isNotEmpty()) "\nLog:\n" + log.take(700) else "")
        return false
    }

    /** Pełna gotowość: połącz i uruchom (np. po restarcie, przed rozmową). */
    @Synchronized
    fun ensure(ctx: Context): Boolean {
        if (alive(ctx)) return true
        if (!paired(ctx)) return false
        return connect(ctx) && startDaemon(ctx)
    }

    // ---------- parowanie (kod z ekranu „Paruj urządzenie za pomocą kodu”) ----------

    @Volatile private var pairPort = 0
    @Volatile private var pairHost: InetAddress? = null
    private var mdns: AdbMdns? = null

    /**
     * Szuka okna parowania (mDNS) i gdy je znajdzie, pokazuje powiadomienie z polem na kod — tak, żeby nie
     * trzeba było wychodzić z ekranu parowania (wtedy kod by wygasł).
     */
    fun startPairing(ctx: Context) {
        val app = ctx.applicationContext
        channel(app)
        notifyPair(app, "Czekam na kod parowania", "Włącz „Debugowanie bezprzewodowe” → „Paruj urządzenie za pomocą kodu parowania”. Powiadomienie poprosi o kod.", false)
        try { mdns?.stop() } catch (_: Throwable) {}
        val m = AdbMdns(app, AdbMdns.SERVICE_TYPE_TLS_PAIRING) { host, port ->
            if (port > 0) {
                pairPort = port; pairHost = host
                notifyPair(app, "Wpisz kod parowania", "Sześć cyfr z ekranu „Paruj urządzenie” — wpisz tutaj, bez wychodzenia z ustawień.", true)
            }
        }
        mdns = m
        m.start()
    }

    fun stopPairing() { try { mdns?.stop() } catch (_: Throwable) {}; mdns = null }

    /** Kod z powiadomienia: parowanie → połączenie → proces pomocniczy. Poza wątkiem UI. */
    fun pairWithCode(ctx: Context, code: String) {
        val app = ctx.applicationContext
        notifyPair(app, "Paruję…", "Chwila", false)
        val ok = try {
            val host = pairHost?.hostAddress ?: "127.0.0.1"
            manager(app).pair(host, pairPort, code.trim())
        } catch (t: Throwable) { lastError = "Parowanie: ${t.message}"; false }
        if (!ok) {
            notifyPair(app, "Nie udało się sparować", (lastError ?: "Sprawdź kod") + " — spróbuj jeszcze raz.", pairPort > 0)
            return
        }
        stopPairing()
        p(app).edit().putBoolean("paired", true).apply()
        notifyPair(app, "Sparowano — uruchamiam…", "Łączę z debugowaniem bezprzewodowym", false)
        val started = connect(app, 12000) && startDaemon(app)
        notifyPair(app, if (started) "✓ Nagrywanie rozmów gotowe" else "Sparowano, ale nie wystartowało",
            if (started) "Wróć do aplikacji, żeby zrobić autotest." else (lastError ?: "Otwórz narzędzie i dotknij „Połącz”."), false, done = true)
        CallRec.statusChanged(app)
    }

    private fun channel(ctx: Context) {
        ctx.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CH, "Nagrywanie rozmów — konfiguracja", NotificationManager.IMPORTANCE_HIGH))
    }

    private fun notifyPair(ctx: Context, title: String, text: String, input: Boolean, done: Boolean = false) {
        channel(ctx)
        val b = Notification.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setOnlyAlertOnce(!input)
            .setAutoCancel(done)
            .setContentIntent(PendingIntent.getActivity(ctx, 0, Intent(ctx, CallRecActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        if (input) {
            val ri = RemoteInput.Builder(PairReceiver.KEY).setLabel("Kod parowania").build()
            val pi = PendingIntent.getBroadcast(ctx, 1, Intent(ctx, PairReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0))
            b.addAction(Notification.Action.Builder(null, "Wpisz kod", pi).addRemoteInput(ri).build())
        }
        try { ctx.getSystemService(NotificationManager::class.java).notify(NID_PAIR, b.build()) } catch (_: Throwable) {}
    }
}

/** Odbiór kodu parowania wpisanego w powiadomieniu. */
class PairReceiver : BroadcastReceiver() {
    companion object { const val KEY = "code" }

    override fun onReceive(ctx: Context, i: Intent) {
        val code = RemoteInput.getResultsFromIntent(i)?.getCharSequence(KEY)?.toString()?.filter { it.isDigit() } ?: return
        val pr = goAsync()
        Thread {
            try { CallEngine.pairWithCode(ctx, code) } finally { pr.finish() }
        }.start()
    }
}
