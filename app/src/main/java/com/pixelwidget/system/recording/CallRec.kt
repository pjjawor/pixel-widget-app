package com.pixelwidget.system.recording

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.pixelwidget.core.AudioFile
import com.pixelwidget.data.recording.Transcriber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject

/**
 * Wykrywanie rozmów i nagrywanie. Rozmowy telefoniczne: stan telefonu (READ_PHONE_STATE).
 * Komunikatory: tryb dźwięku „w komunikacji” + aplikacja na pierwszym planie (WhatsApp, Messenger, …).
 * Dźwięk dostarcza proces pomocniczy (CallEngine); tutaj — reguły, kodowanie, powiadomienia, przycisk.
 */
object CallRec {
    const val ACTION_START = "com.pixelwidget.callrec.START"
    const val ACTION_PAUSE = "com.pixelwidget.callrec.PAUSE"
    const val ACTION_RESUME = "com.pixelwidget.callrec.RESUME"
    const val ACTION_MARK = "com.pixelwidget.callrec.MARK"
    const val ACTION_STOP = "com.pixelwidget.callrec.STOP"
    const val FOLDER = "Rozmowy"

    internal val main = Handler(Looper.getMainLooper())
    private val listeners = java.util.concurrent.CopyOnWriteArraySet<() -> Unit>()
    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }
    fun statusChanged(@Suppress("UNUSED_PARAMETER") ctx: Context) { for (l in listeners) main.post { try { l() } catch (_: Throwable) {} } }

    /** Bieżąca rozmowa (wykryta), nawet jeśli nie nagrywamy. */
    class Call(val kind: String, val app: String, val pkg: String?, val number: String?, val incoming: Boolean, val startedAt: Long) {
        /** Rozmówca w komunikatorze (z powiadomienia połączenia), gdy znany. */
        @Volatile var peer: String? = null
    }

    /** Czy rozmowa z tą osobą ma się nagrać sama (wpis w trybie „auto”). */
    fun alwaysRecord(ctx: Context, c: Call): Boolean = VoipCalls.listed(ctx, c)?.let { CallRecPrefs.entryMode(it) == "auto" } == true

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
        CallNotifications.cancel(app, CallNotifications.NID_WIFI)   // stare przypomnienie z poprzednich wersji
        // po restarcie / aktualizacji: proces pomocniczy w gotowości (i ponownie, gdy pojawi się Wi‑Fi)
        if (needsEngine(app)) Thread { try { if (!CallEngine.ensure(app)) CallNotifications.wifiReminder(app) else engineReady(app) } catch (_: Throwable) {} }.start()
        if (CallNotifications.wifiCb == null) try {
            val cm = app.getSystemService(android.net.ConnectivityManager::class.java)
            val cb = object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: android.net.Network) {
                    if (needsEngine(app)) Thread { try { Thread.sleep(3000); if (CallEngine.ensure(app)) engineReady(app) } catch (_: Throwable) {} }.start()
                }
            }
            cm.registerNetworkCallback(android.net.NetworkRequest.Builder().addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI).build(), cb)
            CallNotifications.wifiCb = cb
        } catch (_: Throwable) {}
    }

    /** Proces pomocniczy działa: zdejmij przypomnienie, a jeśli to my prosiliśmy o Wi‑Fi — wyłącz je z powrotem. */
    private fun engineReady(ctx: Context) {
        CallNotifications.cancel(ctx, CallNotifications.NID_WIFI)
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

    private fun onAudioMode(ctx: Context, mode: Int) {
        if (mode == AudioManager.MODE_IN_COMMUNICATION) {
            if (call != null) return
            val pkg = VoipCalls.foregroundApp(ctx)
            if (pkg == ctx.packageName) return
            // tylko komunikatory (i przeglądarki, jeśli włączone) — dyktowanie w Chrome czy klawiaturze to nie rozmowa
            if (pkg !in VoipCalls.VOIP_APPS && !(pkg in VoipCalls.BROWSERS && CallRecPrefs.browsers(ctx))) return
            val name = VoipCalls.appName(ctx, pkg)
            callStarted(ctx, Call("voip", name, pkg, null, false, System.currentTimeMillis()))
        } else if (mode == AudioManager.MODE_NORMAL && call?.kind == "voip") {
            callEnded(ctx)
        }
    }

    private fun allowed(ctx: Context, c: Call): Boolean = when {
        c.kind == "phone" -> CallRecPrefs.phone(ctx)
        c.app == "WhatsApp" -> CallRecPrefs.whatsapp(ctx)
        c.app == "Messenger" -> CallRecPrefs.messenger(ctx)
        else -> CallRecPrefs.otherVoip(ctx)
    } && (c.number == null || c.number.filter { it.isDigit() }.takeLast(9) !in CallRecPrefs.skipContacts(ctx).map { it.filter { ch -> ch.isDigit() }.takeLast(9) })

    private fun callStarted(ctx: Context, c: Call) {
        call = c
        CallBubble.bubbleDismissed = false
        CallBubble.idleTicks = 0
        if (c.kind == "voip") VoipCalls.lastPeer?.let { (pkg, name, at) -> if (pkg == c.pkg && System.currentTimeMillis() - at < 90_000L) c.peer = name }
        statusChanged(ctx)
        // wybrane osoby wygrywają z trybem i ze źródłami: „auto” — nagrywa samo, „pytaj” — jedno pytanie (reszta rozmów bez pytań)
        val listedEntry = if (CallEngine.paired(ctx)) VoipCalls.listed(ctx, c) else null
        if (listedEntry != null) {
            if (CallRecPrefs.entryMode(listedEntry) == "auto") start(ctx) else CallNotifications.askNotif(ctx, c, listedEntry)
            if (CallRecPrefs.bubble(ctx)) main.post { CallBubble.showBubble(ctx) }
            return
        }
        if (!enabled(ctx) || !allowed(ctx, c)) return
        when (CallRecPrefs.mode(ctx)) {
            "auto" -> start(ctx)
            "ask" -> CallNotifications.askNotif(ctx, c)
        }
        if (CallRecPrefs.bubble(ctx)) main.post { CallBubble.showBubble(ctx) }
    }

    internal fun callEnded(ctx: Context) {
        call = null
        CallNotifications.cancel(ctx, CallNotifications.NID_ASK)
        stop(ctx)
        main.post { CallBubble.hideBubble(ctx) }
        statusChanged(ctx)
    }

    // ---------- sterowanie ----------

    fun handle(ctx: Context, action: String) {
        when (action) {
            ACTION_START -> start(ctx)
            ACTION_PAUSE -> { session?.paused = true; CallNotifications.update(ctx) }
            ACTION_RESUME -> { session?.paused = false; CallNotifications.update(ctx) }
            ACTION_MARK -> { session?.mark(); CallNotifications.update(ctx) }
            ACTION_STOP -> stop(ctx)
        }
    }

    @Synchronized
    fun start(ctx: Context) {
        if (session != null) return
        val c = call ?: Call("manual", "Nagranie", null, null, false, System.currentTimeMillis())
        CallNotifications.cancel(ctx, CallNotifications.NID_ASK)
        val s = Session(ctx.applicationContext, c)
        session = s
        s.start()
        CallNotifications.update(ctx)
        statusChanged(ctx)
        if (CallRecPrefs.bubble(ctx)) { CallBubble.bubbleDismissed = false; main.post { CallBubble.showBubble(ctx) } }
    }

    @Synchronized
    fun stop(ctx: Context) {
        val s = session ?: return
        session = null
        Thread {
            val ok = s.finish()
            CallNotifications.cancel(ctx, CallNotifications.NID)
            if (ok) CallNotifications.doneNotif(ctx, s)
            if (ok && CallRecPrefs.autoText(ctx)) s.file2?.let { f -> f.uri?.let { u -> Transcriber.enqueue(ctx, u, f.displayName, split = f.channels == 2) } }
            AudioFile.prune(ctx, FOLDER, CallRecPrefs.keepDays(ctx))
            statusChanged(ctx)
        }.start()
        // po zatrzymaniu: jeśli rozmowa już się skończyła (albo nagrywano ręcznie) — przycisk znika
        main.post { if (call == null || call?.kind == "manual") CallBubble.hideBubble(ctx) else CallBubble.updateBubble() }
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

    // ---------- przycisk podczas rozmowy ----------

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
