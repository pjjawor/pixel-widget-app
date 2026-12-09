package com.pixelwidget

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.Settings
import android.telephony.TelephonyManager
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/** Ustawienia nagrywania rozmów. */
object CallRecPrefs {
    private const val P = "pixelwidget_callrec"
    private fun p(ctx: Context) = ctx.getSharedPreferences(P, Context.MODE_PRIVATE)
    fun flag(ctx: Context, k: String) = p(ctx).getBoolean(k, false)

    val MODES = listOf("off" to "Tylko wybrane osoby", "ask" to "Pytaj przy każdej", "auto" to "Nagrywaj wszystkie")
    val KEEP = listOf(0 to "Nigdy", 7 to "7 dni", 30 to "30 dni", 90 to "90 dni", 365 to "Rok")

    fun mode(ctx: Context) = p(ctx).getString("mode", "ask")!!
    fun phone(ctx: Context) = p(ctx).getBoolean("src_phone", true)
    fun whatsapp(ctx: Context) = p(ctx).getBoolean("src_whatsapp", true)
    fun messenger(ctx: Context) = p(ctx).getBoolean("src_messenger", true)
    fun otherVoip(ctx: Context) = p(ctx).getBoolean("src_other", true)
    /** Przeglądarki (Meet / Messenger w Chrome) — domyślnie wyłączone: dyktowanie głosowe też włącza „tryb rozmowy”. */
    fun browsers(ctx: Context) = p(ctx).getBoolean("src_browser", false)
    fun format(ctx: Context) = p(ctx).getString("format", "m4a")!!
    fun split(ctx: Context) = p(ctx).getBoolean("split", false)
    fun bubble(ctx: Context) = p(ctx).getBoolean("bubble", true)
    fun keepDays(ctx: Context) = p(ctx).getInt("keep", 0)
    fun skipContacts(ctx: Context): Set<String> = p(ctx).getStringSet("skip", emptySet()) ?: emptySet()
    /** Strategia dla zwykłych rozmów wybrana autotestem: "call" (obie strony), "updown", "mic". */
    fun gsmStrategy(ctx: Context) = p(ctx).getString("gsm", "call")!!
    /** Po rozmowie od razu zamień na tekst (w tle). */
    fun autoText(ctx: Context) = p(ctx).getBoolean("autoText", false)
    /** „Zawsze nagrywaj”: wpisy „Nazwa|numer” — rozmowy z tymi osobami nagrywają się same, w każdym trybie. */
    fun always(ctx: Context): Set<String> = p(ctx).getStringSet("always", emptySet()) ?: emptySet()
    fun digits9(n: String) = n.filter { it.isDigit() }.takeLast(9)
    /** Wpis listy: „Nazwa|numer|tryb” (tryb: auto = nagrywaj sam, ask = zapytaj). Stare wpisy bez trybu = auto. */
    fun entryName(e: String) = e.split('|').getOrElse(0) { "" }
    fun entryNumber(e: String) = e.split('|').getOrElse(1) { "" }
    fun entryMode(e: String) = e.split('|').getOrElse(2) { "auto" }.ifBlank { "auto" }
    fun entry(name: String, number: String, mode: String) = "${name.replace('|', ' ').trim()}|${number.replace('|', ' ').trim()}|$mode"
    /** Po restarcie: przypomnij o Wi‑Fi (jedno dotknięcie) i uruchom nagrywanie samo, gdy tylko złapie sieć. */
    /** Powiadomienie „czeka na Wi‑Fi” — domyślnie wyłączone (samo uruchomienie po połączeniu z Wi‑Fi działa zawsze). */
    fun bootWifi(ctx: Context) = p(ctx).getBoolean("bootWifi2", false)
    /** Po uruchomieniu wyłącz Wi‑Fi z powrotem, jeśli było wyłączone. */
    fun wifiOffAfter(ctx: Context) = p(ctx).getBoolean("wifiOffAfter", true)

    fun set(ctx: Context, k: String, v: Any) {
        val e = p(ctx).edit()
        when (v) { is String -> e.putString(k, v); is Int -> e.putInt(k, v); is Boolean -> e.putBoolean(k, v); is Set<*> -> e.putStringSet(k, v.map { it.toString() }.toSet()) }
        e.apply()
    }

    /** Znaczniki nagrań (nazwa pliku → lista sekund) i opis rozmowy. */
    fun meta(ctx: Context, name: String): JSONObject? = p(ctx).getString("meta_$name", null)?.let { try { JSONObject(it) } catch (_: Throwable) { null } }
    fun setMeta(ctx: Context, name: String, o: JSONObject) = p(ctx).edit().putString("meta_$name", o.toString()).apply()
}

/**
 * Wykrywanie rozmów i nagrywanie. Rozmowy telefoniczne: stan telefonu (READ_PHONE_STATE).
 * Komunikatory: tryb dźwięku „w komunikacji” + aplikacja na pierwszym planie (WhatsApp, Messenger, …).
 * Dźwięk dostarcza proces pomocniczy (CallEngine); tutaj — reguły, kodowanie, powiadomienia, przycisk.
 */
object CallRec {
    private const val CH = "callrec"
    private const val NID = 7402
    private const val NID_ASK = 7403
    private const val NID_DONE = 7404
    const val ACTION_START = "com.pixelwidget.callrec.START"
    const val ACTION_PAUSE = "com.pixelwidget.callrec.PAUSE"
    const val ACTION_RESUME = "com.pixelwidget.callrec.RESUME"
    const val ACTION_MARK = "com.pixelwidget.callrec.MARK"
    const val ACTION_STOP = "com.pixelwidget.callrec.STOP"
    const val FOLDER = "Rozmowy"

    private val main = Handler(Looper.getMainLooper())
    private val listeners = java.util.concurrent.CopyOnWriteArraySet<() -> Unit>()
    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }
    fun statusChanged(@Suppress("UNUSED_PARAMETER") ctx: Context) { for (l in listeners) main.post { try { l() } catch (_: Throwable) {} } }

    /** Bieżąca rozmowa (wykryta), nawet jeśli nie nagrywamy. */
    class Call(val kind: String, val app: String, val pkg: String?, val number: String?, val incoming: Boolean, val startedAt: Long) {
        /** Rozmówca w komunikatorze (z powiadomienia połączenia), gdy znany. */
        @Volatile var peer: String? = null
    }

    /** Ostatnie powiadomienie połączenia z komunikatora: (pakiet, nazwa rozmówcy, kiedy). */
    @Volatile private var lastPeer: Triple<String, String, Long>? = null

    /** Z MediaListener: powiadomienie kategorii „połączenie” z komunikatora (WhatsApp/Messenger pokazują w nim nazwę rozmówcy). */
    fun voipNotification(ctx: Context, pkg: String, title: String?) {
        if (title.isNullOrBlank() || pkg !in VOIP_APPS) return
        lastPeer = Triple(pkg, title.trim(), System.currentTimeMillis())
        val c = call ?: return
        if (c.kind == "voip" && c.pkg == pkg && c.peer == null) {
            c.peer = title.trim()
            statusChanged(ctx)
            val e = if (session == null && CallEngine.paired(ctx)) listed(ctx, c) else null
            if (e != null) { if (CallRecPrefs.entryMode(e) == "auto") { cancel(ctx, NID_ASK); start(ctx) } else askNotif(ctx, c, e) }
        }
    }

    /** Wpis z listy wybranych osób pasujący do rozmowy (numer albo nazwa z kontaktów / komunikatora) albo null. */
    fun listed(ctx: Context, c: Call): String? {
        val list = CallRecPrefs.always(ctx)
        if (list.isEmpty()) return null
        val num = c.number?.let { CallRecPrefs.digits9(it) }?.takeIf { it.length >= 6 }
        val names = listOfNotNull(c.peer, c.number?.let { contactName(ctx, it) }).map { it.lowercase() }
        return list.firstOrNull { e ->
            val name = CallRecPrefs.entryName(e).trim().lowercase()
            val n = CallRecPrefs.digits9(CallRecPrefs.entryNumber(e))
            (num != null && n.length >= 6 && n == num) || (name.isNotEmpty() && names.any { it == name || it.startsWith("$name ") || name.startsWith("$it ") })
        }
    }

    /** Czy rozmowa z tą osobą ma się nagrać sama (wpis w trybie „auto”). */
    fun alwaysRecord(ctx: Context, c: Call): Boolean = listed(ctx, c)?.let { CallRecPrefs.entryMode(it) == "auto" } == true

    /** Proces pomocniczy potrzebny: tryb inny niż „tylko wybrane” albo lista wybranych niepusta. */
    fun needsEngine(ctx: Context) = CallEngine.paired(ctx) && (CallRecPrefs.mode(ctx) != "off" || CallRecPrefs.always(ctx).isNotEmpty())

    @Volatile var call: Call? = null
        private set
    @Volatile var session: Session? = null
        private set
    @Volatile var lastNote: String? = null

    // ---------- wykrywanie ----------

    private var phoneRcv: BroadcastReceiver? = null
    private var modeListener: Any? = null
    private var pendingIncoming: String? = null
    private var ringing = false

    fun enabled(ctx: Context) = CallRecPrefs.mode(ctx) != "off" && CallEngine.paired(ctx)
    /** Trwa zwykła rozmowa telefoniczna (dla nagrywania ekranu: źródła rozmowy zamiast dźwięku telefonu). */
    fun inGsmCall() = call?.kind == "gsm"
    /** Czy nasłuch rozmów jest aktywny (dla strażnika modułów). */
    fun listening() = phoneRcv != null

    /** Rejestruje nasłuch (w usłudze działającej w tle — KeepAliveService). */
    fun register(ctx: Context) {
        val app = ctx.applicationContext
        if (phoneRcv == null) {
            val r = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    val st = i.getStringExtra(TelephonyManager.EXTRA_STATE)
                    @Suppress("DEPRECATION") val num = i.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
                    onPhoneState(app, st, num)
                }
            }
            try { ContextCompat.registerReceiver(app, r, IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED), ContextCompat.RECEIVER_EXPORTED); phoneRcv = r } catch (_: Throwable) {}
        }
        if (modeListener == null && Build.VERSION.SDK_INT >= 31) {
            try {
                val am = app.getSystemService(AudioManager::class.java)
                val l = AudioManager.OnModeChangedListener { m -> onAudioMode(app, m) }
                am.addOnModeChangedListener(app.mainExecutor, l)
                modeListener = l
            } catch (_: Throwable) {}
        }
        cancel(app, NID_WIFI)   // stare przypomnienie z poprzednich wersji
        // po restarcie / aktualizacji: proces pomocniczy w gotowości (i ponownie, gdy pojawi się Wi‑Fi)
        if (needsEngine(app)) Thread { try { if (!CallEngine.ensure(app)) wifiReminder(app) else engineReady(app) } catch (_: Throwable) {} }.start()
        if (wifiCb == null) try {
            val cm = app.getSystemService(android.net.ConnectivityManager::class.java)
            val cb = object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: android.net.Network) {
                    if (needsEngine(app)) Thread { try { Thread.sleep(3000); if (CallEngine.ensure(app)) engineReady(app) } catch (_: Throwable) {} }.start()
                }
            }
            cm.registerNetworkCallback(android.net.NetworkRequest.Builder().addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI).build(), cb)
            wifiCb = cb
        } catch (_: Throwable) {}
    }

    private var wifiCb: android.net.ConnectivityManager.NetworkCallback? = null
    private const val NID_WIFI = 7409

    /**
     * Po restarcie proces pomocniczy nie działa, a Android nie pozwala aplikacji samej włączyć Wi‑Fi.
     * Dlatego: powiadomienie z jednym przyciskiem (panel Wi‑Fi) — po połączeniu z dowolną siecią uruchomię się sam,
     * a potem (jeśli Wi‑Fi było wyłączone) wyłączę je z powrotem.
     */
    fun wifiReminder(ctx: Context) {
        // powiadomienie usunięte na prośbę użytkownika — stan nagrywania widać w jednym, stałym powiadomieniu aplikacji
        cancel(ctx, NID_WIFI)
        @Suppress("UNREACHABLE_CODE") if (true) return
        if (!CallRecPrefs.bootWifi(ctx) || !needsEngine(ctx)) return
        // najwyżej raz na uruchomienie telefonu (aplikacja bywa restartowana przez system — wtedy bez powtórek)
        val boot = try { android.provider.Settings.Global.getInt(ctx.contentResolver, android.provider.Settings.Global.BOOT_COUNT) } catch (_: Throwable) { -1 }
        val prefs = ctx.getSharedPreferences("pixelwidget_callrec", Context.MODE_PRIVATE)
        if (boot >= 0 && prefs.getInt("wifiRemindedBoot", -2) == boot) return
        prefs.edit().putInt("wifiRemindedBoot", boot).apply()
        val wm = try { ctx.applicationContext.getSystemService(android.net.wifi.WifiManager::class.java) } catch (_: Throwable) { null }
        val wifiOn = try { wm?.isWifiEnabled == true } catch (_: Throwable) { false }
        CallRecPrefs.set(ctx, "wifiWasOff", !wifiOn)
        channel(ctx)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val panel = if (Build.VERSION.SDK_INT >= 29) Intent(android.provider.Settings.Panel.ACTION_WIFI) else Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)
        val pi = PendingIntent.getActivity(ctx, 7409, panel.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), flags)
        val n = Notification.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Nagrywanie rozmów czeka na Wi‑Fi")
            .setContentText(if (wifiOn) "Połącz się z dowolną siecią Wi‑Fi (może być bez internetu) — uruchomię się sam." else "Włącz na chwilę Wi‑Fi — uruchomię się sam" + if (CallRecPrefs.wifiOffAfter(ctx)) " i wyłączę je z powrotem." else ".")
            .setStyle(Notification.BigTextStyle().bigText("Po restarcie telefonu nagrywanie obu stron potrzebuje raz połączenia z dowolną siecią Wi‑Fi (np. domową, w pracy albo hotspotem z innego telefonu). Potem działa bez Wi‑Fi do następnego restartu."))
            .setContentIntent(pi)
            .addAction(Notification.Action.Builder(null, "Włącz Wi‑Fi", pi).build())
            .setOnlyAlertOnce(true)
            .build()
        try { ctx.getSystemService(NotificationManager::class.java).notify(NID_WIFI, n) } catch (_: Throwable) {}
    }

    /** Proces pomocniczy działa: zdejmij przypomnienie, a jeśli to my prosiliśmy o Wi‑Fi — wyłącz je z powrotem. */
    private fun engineReady(ctx: Context) {
        cancel(ctx, NID_WIFI)
        if (CallRecPrefs.flag(ctx, "wifiWasOff")) {
            CallRecPrefs.set(ctx, "wifiWasOff", false)
            if (CallRecPrefs.wifiOffAfter(ctx)) try { CallEngine.shell(ctx, "svc wifi disable", 5000) } catch (_: Throwable) {}
        }
    }

    fun unregister(ctx: Context) {
        phoneRcv?.let { try { ctx.applicationContext.unregisterReceiver(it) } catch (_: Throwable) {} }
        phoneRcv = null
        if (Build.VERSION.SDK_INT >= 31) (modeListener as? AudioManager.OnModeChangedListener)?.let {
            try { ctx.applicationContext.getSystemService(AudioManager::class.java).removeOnModeChangedListener(it) } catch (_: Throwable) {}
        }
        modeListener = null
    }

    private fun onPhoneState(ctx: Context, st: String?, num: String?) {
        when (st) {
            TelephonyManager.EXTRA_STATE_RINGING -> { ringing = true; if (!num.isNullOrBlank()) pendingIncoming = num }
            TelephonyManager.EXTRA_STATE_OFFHOOK -> {
                if (call?.kind == "phone") return
                val c = Call("phone", "Telefon", null, pendingIncoming ?: num, ringing, System.currentTimeMillis())
                callStarted(ctx, c)
            }
            TelephonyManager.EXTRA_STATE_IDLE -> {
                ringing = false; pendingIncoming = null
                if (call?.kind == "phone") callEnded(ctx)
            }
        }
    }

    /** Komunikatory, w których „tryb rozmowy” oznacza naprawdę rozmowę (nie dyktowanie, nie notatkę głosową). */
    private val VOIP_APPS = setOf(
        "com.whatsapp", "com.whatsapp.w4b", "com.facebook.orca", "com.facebook.mlite", "org.telegram.messenger", "org.thoughtcrime.securesms",
        "com.viber.voip", "com.skype.raider", "com.microsoft.teams", "com.google.android.apps.tachyon", "com.google.android.apps.meetings",
        "us.zoom.videomeetings", "com.discord", "com.instagram.android", "com.facebook.katana", "com.snapchat.android", "jp.naver.line.android",
        "com.slack", "com.cisco.webex.meetings", "com.wire",
    )
    private val BROWSERS = setOf("com.android.chrome", "com.chrome.beta", "org.mozilla.firefox", "com.microsoft.emmx", "com.brave.browser",
        "com.opera.browser", "com.sec.android.app.sbrowser", "com.mi.globalbrowser", "com.vivaldi.browser")

    private fun onAudioMode(ctx: Context, mode: Int) {
        if (mode == AudioManager.MODE_IN_COMMUNICATION) {
            if (call != null) return
            val pkg = foregroundApp(ctx)
            if (pkg == ctx.packageName) return
            // tylko komunikatory (i przeglądarki, jeśli włączone) — dyktowanie w Chrome czy klawiaturze to nie rozmowa
            if (pkg !in VOIP_APPS && !(pkg in BROWSERS && CallRecPrefs.browsers(ctx))) return
            val name = appName(ctx, pkg)
            callStarted(ctx, Call("voip", name, pkg, null, false, System.currentTimeMillis()))
        } else if (mode == AudioManager.MODE_NORMAL && call?.kind == "voip") {
            callEnded(ctx)
        }
    }

    private fun foregroundApp(ctx: Context): String? = try {
        val usm = ctx.getSystemService(UsageStatsManager::class.java)
        val now = System.currentTimeMillis()
        val ev = usm.queryEvents(now - 60_000, now)
        var last: String? = null
        val e = UsageEvents.Event()
        while (ev.hasNextEvent()) { ev.getNextEvent(e); if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED) last = e.packageName }
        last
    } catch (_: Throwable) { null }

    fun appName(ctx: Context, pkg: String?): String = when (pkg) {
        null -> "Komunikator"
        "com.whatsapp", "com.whatsapp.w4b" -> "WhatsApp"
        "com.facebook.orca", "com.facebook.mlite" -> "Messenger"
        "org.telegram.messenger" -> "Telegram"
        "org.thoughtcrime.securesms" -> "Signal"
        "com.viber.voip" -> "Viber"
        "com.skype.raider" -> "Skype"
        "com.microsoft.teams" -> "Teams"
        "com.google.android.apps.tachyon", "com.google.android.apps.meetings" -> "Meet"
        "us.zoom.videomeetings" -> "Zoom"
        "com.discord" -> "Discord"
        else -> try { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString() } catch (_: Throwable) { "Komunikator" }
    }

    private fun allowed(ctx: Context, c: Call): Boolean = when {
        c.kind == "phone" -> CallRecPrefs.phone(ctx)
        c.app == "WhatsApp" -> CallRecPrefs.whatsapp(ctx)
        c.app == "Messenger" -> CallRecPrefs.messenger(ctx)
        else -> CallRecPrefs.otherVoip(ctx)
    } && (c.number == null || c.number.filter { it.isDigit() }.takeLast(9) !in CallRecPrefs.skipContacts(ctx).map { it.filter { ch -> ch.isDigit() }.takeLast(9) })

    private fun callStarted(ctx: Context, c: Call) {
        call = c
        bubbleDismissed = false
        idleTicks = 0
        if (c.kind == "voip") lastPeer?.let { (pkg, name, at) -> if (pkg == c.pkg && System.currentTimeMillis() - at < 90_000L) c.peer = name }
        statusChanged(ctx)
        // wybrane osoby wygrywają z trybem i ze źródłami: „auto” — nagrywa samo, „pytaj” — jedno pytanie (reszta rozmów bez pytań)
        val listedEntry = if (CallEngine.paired(ctx)) listed(ctx, c) else null
        if (listedEntry != null) {
            if (CallRecPrefs.entryMode(listedEntry) == "auto") start(ctx) else askNotif(ctx, c, listedEntry)
            if (CallRecPrefs.bubble(ctx)) main.post { showBubble(ctx) }
            return
        }
        if (!enabled(ctx) || !allowed(ctx, c)) return
        when (CallRecPrefs.mode(ctx)) {
            "auto" -> start(ctx)
            "ask" -> askNotif(ctx, c)
        }
        if (CallRecPrefs.bubble(ctx)) main.post { showBubble(ctx) }
    }

    private fun callEnded(ctx: Context) {
        call = null
        cancel(ctx, NID_ASK)
        stop(ctx)
        main.post { hideBubble(ctx) }
        statusChanged(ctx)
    }

    // ---------- sterowanie ----------

    fun handle(ctx: Context, action: String) {
        when (action) {
            ACTION_START -> start(ctx)
            ACTION_PAUSE -> { session?.paused = true; update(ctx) }
            ACTION_RESUME -> { session?.paused = false; update(ctx) }
            ACTION_MARK -> { session?.mark(); update(ctx) }
            ACTION_STOP -> stop(ctx)
        }
    }

    @Synchronized
    fun start(ctx: Context) {
        if (session != null) return
        val c = call ?: Call("manual", "Nagranie", null, null, false, System.currentTimeMillis())
        cancel(ctx, NID_ASK)
        val s = Session(ctx.applicationContext, c)
        session = s
        s.start()
        update(ctx)
        statusChanged(ctx)
        if (CallRecPrefs.bubble(ctx)) { bubbleDismissed = false; main.post { showBubble(ctx) } }
    }

    @Synchronized
    fun stop(ctx: Context) {
        val s = session ?: return
        session = null
        Thread {
            val ok = s.finish()
            cancel(ctx, NID)
            if (ok) doneNotif(ctx, s)
            if (ok && CallRecPrefs.autoText(ctx)) s.file2?.let { f -> f.uri?.let { u -> Transcriber.enqueue(ctx, u, f.displayName, split = f.channels == 2) } }
            AudioFile.prune(ctx, FOLDER, CallRecPrefs.keepDays(ctx))
            statusChanged(ctx)
        }.start()
        // po zatrzymaniu: jeśli rozmowa już się skończyła (albo nagrywano ręcznie) — przycisk znika
        main.post { if (call == null || call?.kind == "manual") hideBubble(ctx) else updateBubble() }
    }

    // ---------- sesja nagrania ----------

    class Session(private val ctx: Context, val call: Call) {
        @Volatile var paused = false
        @Volatile var running = true
        @Volatile var levelL = 0
        @Volatile var levelR = 0
        private var file: AudioFile? = null
        private var stream: CallEngine.Stream? = null
        private var thread: Thread? = null
        val marks = ArrayList<Long>()
        val startedAt = System.currentTimeMillis()
        @Volatile var recordedMs = 0L
        var name = ""
        var note: String? = null

        fun mark() { marks.add(recordedMs) }

        /** Źródła: L = Ty / cała rozmowa, R = rozmówca. */
        private fun sources(): Triple<String, String, Int> = when (call.kind) {
            "phone" -> when (CallRecPrefs.gsmStrategy(ctx)) {
                "updown" -> Triple("up", "down", 16000)
                "mic" -> Triple("mic", "-", 16000)
                else -> Triple("call", "-", 16000)
            }
            "voip" -> Triple("mic", "play", 48000)
            else -> Triple("mic", "-", 48000)
        }

        fun start() {
            thread = Thread({ run() }, "callrec").apply { start() }
        }

        private fun baseName(): String {
            val df = SimpleDateFormat("yyyy-MM-dd HH-mm", Locale.US).format(Date(startedAt))
            val who = call.number?.let { contactName(ctx, it) ?: it } ?: call.peer?.let { "${it} ${call.app}" } ?: if (call.kind == "voip") call.app else "Rozmowa"
            val dir = when { call.kind == "manual" -> ""; call.incoming -> " (przychodząca)"; call.kind == "phone" -> " (wychodząca)"; else -> " (${call.app})" }
            return ("$who $df$dir").replace(Regex("[\\\\/:*?\"<>|]"), "_")
        }

        private fun run() {
            if (!CallEngine.ensure(ctx)) {
                lastNote = "Nagrywanie obu stron nie działa — " + (CallEngine.lastError ?: "otwórz narzędzie „Nagrywanie rozmów” i dotknij „Połącz”")
                running = false
                main.post { CallRec.stop(ctx) }
                return
            }
            var (l, r, rate) = sources()
            var st = CallEngine.stream(ctx, l, r, rate)
            if (st == null && call.kind == "phone" && l != "mic") { l = "mic"; r = "-"; st = CallEngine.stream(ctx, l, r, rate) }
            if (st == null) { lastNote = "Nie mogę otworzyć dźwięku rozmowy: ${CallEngine.lastError}"; running = false; main.post { CallRec.stop(ctx) }; return }
            stream = st
            // dwa niezależne źródła (Ty / rozmówca) → plik stereo tylko na życzenie, inaczej miks mono
            val twoSources = st.channels == 2
            val outCh = if (twoSources && CallRecPrefs.split(ctx)) 2 else 1
            name = baseName()
            val f = AudioFile(ctx, CallRecPrefs.format(ctx), rate, outCh, FOLDER, name)
            try { f.open() } catch (t: Throwable) { lastNote = "Nie mogę utworzyć pliku: ${t.message}"; try { st.socket.close() } catch (_: Throwable) {}; running = false; return }
            file = f
            val inBuf = ByteArray(rate / 50 * 4)
            val outBuf = ByteArray(inBuf.size)
            var silentL = 0L
            var silentR = 0L
            var total = 0L
            try {
                while (running) {
                    var got = 0
                    while (got < inBuf.size) {
                        val n = st.input.read(inBuf, got, inBuf.size - got)
                        if (n < 0) throw java.io.EOFException()
                        got += n
                    }
                    val frames = got / 4
                    var pl = 0; var pr = 0
                    for (i in 0 until frames) {
                        val a = (inBuf[i * 4].toInt() and 0xFF) or (inBuf[i * 4 + 1].toInt() shl 8)
                        val b = (inBuf[i * 4 + 2].toInt() and 0xFF) or (inBuf[i * 4 + 3].toInt() shl 8)
                        pl = maxOf(pl, abs(a)); pr = maxOf(pr, abs(b))
                        if (outCh == 2) {
                            outBuf[i * 4] = inBuf[i * 4]; outBuf[i * 4 + 1] = inBuf[i * 4 + 1]
                            outBuf[i * 4 + 2] = inBuf[i * 4 + 2]; outBuf[i * 4 + 3] = inBuf[i * 4 + 3]
                        } else {
                            val v = if (twoSources) (a + b).coerceIn(-32768, 32767) else a
                            outBuf[i * 2] = v.toByte(); outBuf[i * 2 + 1] = (v shr 8).toByte()
                        }
                    }
                    levelL = pl; levelR = pr
                    if (!paused) {
                        f.write(outBuf, frames * 2 * outCh)
                        recordedMs = f.durationMs
                        total += frames
                        if (pl < 40) silentL += frames
                        if (twoSources && pr < 40) silentR += frames
                    }
                }
            } catch (_: Throwable) {
            }
            // podpowiedź po nagraniu: cała rozmowa cicha → źródło nie działa na tym telefonie
            if (total > rate * 5) {
                if (silentL > total * 0.97 && (!twoSources || silentR > total * 0.97)) note = "Nagranie jest prawie ciche — zrób autotest w narzędziu"
                else if (twoSources && silentR > total * 0.97) note = "Nie słychać rozmówcy — zrób autotest w narzędziu"
                else if (twoSources && silentL > total * 0.97) note = "Nie słychać Twojego głosu (mikrofon zajęty przez komunikator)"
            }
        }

        /** Kończy nagranie. */
        fun finish(): Boolean {
            running = false
            try { stream?.socket?.close() } catch (_: Throwable) {}
            try { thread?.join(4000) } catch (_: Throwable) {}
            val f = file ?: return false
            val ok = f.close()
            if (ok) CallRecPrefs.setMeta(ctx, f.displayName, JSONObject()
                .put("app", call.app).put("kind", call.kind).put("number", call.number ?: "").put("incoming", call.incoming)
                .put("marks", JSONArray(marks.map { it / 1000 })).put("note", note ?: ""))
            if (note != null) lastNote = note
            return ok
        }

        val file2 get() = file
    }

    fun contactName(ctx: Context, number: String): String? {
        if (ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        return try {
            ctx.contentResolver.query(Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)),
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        } catch (_: Throwable) { null }
    }

    // ---------- powiadomienia ----------

    private fun channel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Nagrywanie rozmów", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null); enableVibration(false) })
    }

    private fun pi(ctx: Context, action: String, rc: Int) = PendingIntent.getBroadcast(ctx, rc,
        Intent(ctx, CallRecReceiver::class.java).setAction(action), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun openPi(ctx: Context) = PendingIntent.getActivity(ctx, 0, Intent(ctx, CallRecActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    private fun who(ctx: Context, c: Call) = c.number?.let { contactName(ctx, it) ?: it } ?: c.peer?.let { "$it (${c.app})" } ?: c.app

    private fun askNotif(ctx: Context, c: Call, listedEntry: String? = null) {
        channel(ctx)
        val n = Notification.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (listedEntry != null) "📌 ${CallRecPrefs.entryName(listedEntry).ifBlank { who(ctx, c) }} — osoba z Twojej listy" else "Nagrać rozmowę?")
            .setContentText(if (listedEntry != null) "Nagrać tę rozmowę? (${if (c.kind == "phone") "telefon" else c.app})" else "${who(ctx, c)} · ${if (c.kind == "phone") "telefon" else c.app}")
            .setContentIntent(openPi(ctx))
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "● Nagrywaj", pi(ctx, ACTION_START, 1)).build())
            .build()
        try { ctx.getSystemService(NotificationManager::class.java).notify(NID_ASK, n) } catch (_: Throwable) {}
    }

    fun update(ctx: Context) {
        val s = session ?: return
        channel(ctx)
        val b = Notification.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (s.paused) "❚❚ Nagrywanie wstrzymane" else "● Nagrywam rozmowę")
            .setContentText(who(ctx, s.call) + (if (s.marks.isNotEmpty()) " · znaczniki: ${s.marks.size}" else ""))
            .setContentIntent(openPi(ctx))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setUsesChronometer(!s.paused)
            .setWhen(System.currentTimeMillis() - s.recordedMs)
            .addAction(Notification.Action.Builder(null, if (s.paused) "▶ Wznów" else "❚❚ Pauza", pi(ctx, if (s.paused) ACTION_RESUME else ACTION_PAUSE, 2)).build())
            .addAction(Notification.Action.Builder(null, "🔖 Znacznik", pi(ctx, ACTION_MARK, 3)).build())
            .addAction(Notification.Action.Builder(null, "■ Zakończ", pi(ctx, ACTION_STOP, 4)).build())
        try { ctx.getSystemService(NotificationManager::class.java).notify(NID, b.build()) } catch (_: Throwable) {}
        main.post { updateBubble() }
    }

    private fun doneNotif(ctx: Context, s: Session) {
        val f = s.file2 ?: return
        val u = f.uri ?: return
        channel(ctx)
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(u, AudioFile.mime(f.format)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        val n = Notification.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Rozmowa nagrana")
            .setContentText(f.displayName + (s.note?.let { " · $it" } ?: ""))
            .setContentIntent(openPi(ctx))
            .setAutoCancel(true)
            .addAction(Notification.Action.Builder(null, "Odtwórz", PendingIntent.getActivity(ctx, 21, view, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build())
            .build()
        try { ctx.getSystemService(NotificationManager::class.java).notify(NID_DONE, n) } catch (_: Throwable) {}
    }

    private fun cancel(ctx: Context, id: Int) { try { ctx.getSystemService(NotificationManager::class.java).cancel(id) } catch (_: Throwable) {} }

    // ---------- przycisk podczas rozmowy ----------

    private var bubble: View? = null
    private var bubbleLabel: TextView? = null
    private var bubbleDot: TextView? = null
    private var bubblePause: TextView? = null
    private var bubbleStop: TextView? = null
    /** Schowany przez użytkownika (✕) — do końca tej rozmowy już się nie pokaże. */
    private var bubbleDismissed = false

    private fun showBubble(ctx: Context) {
        if (bubble != null || bubbleDismissed || !Settings.canDrawOverlays(ctx)) return
        val app = ctx.applicationContext
        val wm = app.getSystemService(WindowManager::class.java)
        val d = app.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val box = LinearLayout(app).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(6), dp(6))
            background = GradientDrawable().apply { setColor(0xE015121E.toInt()); cornerRadius = dp(22).toFloat() }
        }
        fun btn(s: String, onClick: () -> Unit) = TextView(app).apply {
            text = s; setTextColor(Color.WHITE); textSize = 14f; gravity = Gravity.CENTER
            background = GradientDrawable().apply { setColor(0x33FFFFFF); cornerRadius = dp(16).toFloat() }
            setOnClickListener { onClick() }
        }
        val dot = TextView(app).apply { text = "●"; textSize = 14f; setTextColor(0xFF8A8A8A.toInt()) }
        // etykieta: „Nagraj” (dotknij = start) albo licznik czasu
        val label = TextView(app).apply {
            text = "Nagraj"; textSize = 14f; setTextColor(Color.WHITE); setPadding(dp(6), 0, dp(8), 0)
            setOnClickListener { if (session == null) start(app) }
        }
        val pause = btn("❚❚") { val s = session ?: return@btn; handle(app, if (s.paused) ACTION_RESUME else ACTION_PAUSE) }
        val stop = btn("■") { handle(app, ACTION_STOP) }
        val close = btn("✕") { bubbleDismissed = true; hideBubble(app) }.apply { setTextColor(0xFFB0B0B8.toInt()) }
        box.addView(dot); box.addView(label)
        box.addView(pause, LinearLayout.LayoutParams(dp(32), dp(32)))
        box.addView(stop, LinearLayout.LayoutParams(dp(32), dp(32)).apply { leftMargin = dp(6) })
        box.addView(close, LinearLayout.LayoutParams(dp(28), dp(28)).apply { leftMargin = dp(6) })
        val lp = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT)
            .apply { gravity = Gravity.TOP or Gravity.END; x = dp(12); y = dp(200) }
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var drag = false
        box.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y; drag = false; false }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(e.rawX - sx) + abs(e.rawY - sy) > dp(8)) drag = true
                    if (drag) { lp.x = ox - (e.rawX - sx).toInt(); lp.y = oy + (e.rawY - sy).toInt(); try { wm.updateViewLayout(v, lp) } catch (_: Throwable) {} }
                    drag
                }
                else -> drag
            }
        }
        try {
            wm.addView(box, lp); bubble = box; bubbleLabel = label; bubbleDot = dot; bubblePause = pause; bubbleStop = stop
            updateBubble()
            main.post(object : Runnable {
                override fun run() {
                    if (bubble == null) return
                    updateBubble()
                    watchdog(app)
                    main.postDelayed(this, 1000)
                }
            })
        } catch (_: Throwable) {}
    }

    private fun updateBubble() {
        val s = session
        bubbleDot?.setTextColor(if (s != null && !s.paused) 0xFFFF4D5E.toInt() else 0xFF8A8A8A.toInt())
        bubbleLabel?.text = when {
            s == null -> "Nagraj"
            else -> { val t = s.recordedMs / 1000; "%d:%02d".format(t / 60, t % 60) + if (s.paused) " ❚❚" else "" }
        }
        bubblePause?.visibility = if (s == null) View.GONE else View.VISIBLE
        bubblePause?.text = if (s?.paused == true) "▶" else "❚❚"
        bubbleStop?.visibility = if (s == null) View.GONE else View.VISIBLE
    }

    /** Rozmowa skończyła się, a sygnał końca nie dotarł (np. komunikator nie wrócił do zwykłego trybu dźwięku)? Sprzątamy. */
    private var idleTicks = 0
    private fun watchdog(ctx: Context) {
        val c = call
        if (c == null) { if (session == null) hideBubble(ctx); return }
        val mode = try { ctx.getSystemService(AudioManager::class.java).mode } catch (_: Throwable) { return }
        val inCall = mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION || mode == AudioManager.MODE_RINGTONE
        idleTicks = if (inCall) 0 else idleTicks + 1
        if (idleTicks >= 4 && c.kind != "manual") { idleTicks = 0; callEnded(ctx) }
    }

    private fun hideBubble(ctx: Context) {
        val b = bubble ?: return
        try { ctx.applicationContext.getSystemService(WindowManager::class.java).removeView(b) } catch (_: Throwable) {}
        bubble = null; bubbleLabel = null; bubbleDot = null; bubblePause = null; bubbleStop = null
    }

    // ---------- autotest ----------

    /**
     * Sprawdza źródła dźwięku. Poza rozmową: czy w ogóle się otwierają. W trakcie rozmowy: także poziom
     * (czy słychać obie strony) — i wybiera najlepszą strategię dla zwykłych rozmów.
     */
    fun selfTest(ctx: Context): String {
        if (!CallEngine.ensure(ctx)) return "Nagrywanie obu stron nie działa: ${CallEngine.lastError ?: "połącz ponownie"}"
        val inCall = call?.kind == "phone"
        val res = listOf("call", "up", "down", "mic", "play").mapNotNull { CallEngine.probe(ctx, it) }
        val by = res.associateBy { it.src }
        val sb = StringBuilder()
        fun lab(s: String) = when (s) { "call" -> "Rozmowa (obie strony)"; "up" -> "Twój głos (sieć)"; "down" -> "Rozmówca (sieć)"; "mic" -> "Mikrofon"; else -> "Dźwięk komunikatorów" }
        for (p in res) sb.append(if (p.ok) "✓ " else "✗ ").append(lab(p.src)).append(if (p.ok && inCall) " · poziom ${p.rms}" else "").append(if (!p.ok) " (${p.err?.replace('_', ' ')?.take(160)})" else "").append('\n')
        if (inCall) {
            val strat = when {
                (by["call"]?.ok == true) && (by["call"]?.rms ?: 0) > 30 -> "call"
                (by["up"]?.ok == true) && (by["down"]?.ok == true) && ((by["down"]?.rms ?: 0) > 30) -> "updown"
                else -> "mic"
            }
            CallRecPrefs.set(ctx, "gsm", strat)
            CallRecPrefs.set(ctx, "tested", System.currentTimeMillis())
            sb.append(when (strat) {
                "call" -> "\nWynik: nagrywam obie strony czysto."
                "updown" -> "\nWynik: nagrywam obie strony (osobno Ty i rozmówca)."
                else -> "\nWynik: ten telefon nie oddaje dźwięku rozmowy — nagrywam mikrofon. Włącz głośnik, żeby było słychać rozmówcę."
            })
        } else sb.append("\nPełny wynik (czy słychać obie strony) da test w trakcie rozmowy — np. zadzwoń na pocztę głosową i dotknij „Autotest”.")
        return sb.toString().trim()
    }
}

/** Przyciski z powiadomień. */
class CallRecReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        CallRec.handle(ctx, i.action ?: return)
    }
}
