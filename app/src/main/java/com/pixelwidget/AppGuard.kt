package com.pixelwidget

import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Strażnik aplikacji („watchdog”): pilnuje, żeby wybrane aplikacje (np. Sync, aplikacja zegarka OnePlus)
 * działały w tle, i uruchamia je ponownie, gdy system je ubije albo po restarcie telefonu.
 *
 * Jak rozpoznaje, że aplikacja nie działa (od najpewniejszego):
 *  1. system oznaczył ją jako zatrzymaną (wymuszone zatrzymanie, „wyczyść” w ostatnich aplikacjach na Xiaomi),
 *  2. wersja pełna z dostępem do powiadomień: aplikacja miała stałe powiadomienie, a teraz go nie ma
 *     (chyba że to Ty je odsunąłeś),
 *  3. dane o użyciu: usługa w tle zatrzymana albo brak jakiejkolwiek aktywności od startu telefonu,
 *  4. bez uprawnień: tylko po restarcie telefonu.
 *
 * Kiedy uruchamia:
 *  - przy zgaszonym ekranie (zgaszenie ekranu, alarm co minutę) — niczego nie widać i nic nie przerywa,
 *  - jeśli przy zgaszonym ekranie system zablokował uruchomienie (Xiaomi potrafi), zaraz po odblokowaniu;
 *    wtedy aplikacja mignie na ułamek sekundy i strażnik wraca do aplikacji, której używałeś,
 *  - w trakcie używania telefonu tylko ciche powiadomienie z przyciskiem „Uruchom”.
 * Każde uruchomienie jest sprawdzane (czy aplikacja naprawdę wstała), a wynik trafia do dziennika.
 */
object AppGuard {
    private const val PREFS = "pixelwidget_guard"
    private const val CHANNEL = "guard_silent"
    private const val NOTIF_ID = 4711

    enum class St { RUNNING, STOPPED, UNKNOWN }
    class Status(val st: St, val why: String)

    private val main = Handler(Looper.getMainLooper())
    private val pl = Locale("pl", "PL")
    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ---------- ustawienia ----------

    fun enabled(ctx: Context) = p(ctx).getBoolean("on", false)
    fun setEnabled(ctx: Context, on: Boolean) {
        p(ctx).edit().putBoolean("on", on).apply()
        if (on) {
            Updater.scheduleTick(ctx); Updater.startService(ctx)
            note(ctx, "strażnik włączony")
            check(ctx, "settings")
        } else { cancelNotif(ctx); note(ctx, "strażnik wyłączony"); GuardWidget.update(ctx.applicationContext, null) }
    }
    /** "auto" = uruchamiaj sam, "notify" = tylko powiadomienie */
    fun mode(ctx: Context) = p(ctx).getString("mode", "auto")!!
    fun modulesOn(ctx: Context) = p(ctx).getBoolean("modules", true)
    fun setModulesOn(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("modules", on).apply()
    fun setMode(ctx: Context, m: String) = p(ctx).edit().putString("mode", m).apply()
    /** Gdy przy zgaszonym ekranie się nie uda: uruchom zaraz po odblokowaniu (krótkie mignięcie). */
    /** Zamknięta (np. przesunięciem z ostatnich), a ty jesteś na ekranie głównym → uruchom od razu i wróć. */
    fun homeNow(ctx: Context) = p(ctx).getBoolean("homeNow", true)
    fun setHomeNow(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("homeNow", on).apply()
    fun unlockFallback(ctx: Context) = p(ctx).getBoolean("unlockFallback", true)
    fun setUnlockFallback(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("unlockFallback", on).apply()

    fun watched(ctx: Context): List<String> = try {
        val a = JSONArray(p(ctx).getString("apps", "[]"))
        (0 until a.length()).map { a.getString(it) }
    } catch (_: Throwable) { emptyList() }

    fun setWatched(ctx: Context, list: List<String>) {
        p(ctx).edit().putString("apps", JSONArray(list.distinct()).toString()).apply()
        learnFromActive(ctx)
        try { GuardWidget.refresh(ctx.applicationContext) } catch (_: Throwable) {}
    }

    fun label(ctx: Context, pkg: String): String = try {
        val pm = ctx.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Throwable) { pkg }

    fun installed(ctx: Context, pkg: String) = try { ctx.packageManager.getApplicationInfo(pkg, 0); true } catch (_: Throwable) { false }

    /** Aplikacje z ikoną w launcherze; podpowiedzi (Sync, zegarek, zdrowie) na górze. */
    fun launcherApps(ctx: Context): List<Pair<String, String>> {
        val pm = ctx.packageManager
        val list = try {
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        } catch (_: Throwable) { emptyList() }
        return list.map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .filter { it.first != ctx.packageName }
            .distinctBy { it.first }
            .sortedWith(compareBy({ !suggested(it.first, it.second) }, { it.second.lowercase(pl) }))
    }

    private val SUGGEST = Regex("sync|health|watch|wear|oneplus|heytap|ohealth|band|fit", RegexOption.IGNORE_CASE)
    fun suggested(pkg: String, name: String) = SUGGEST.containsMatchIn(pkg) || SUGGEST.containsMatchIn(name)

    // ---------- uprawnienia ----------

    fun canStartFromBackground(ctx: Context) = Build.VERSION.SDK_INT < 29 || Settings.canDrawOverlays(ctx)
    fun notifAccess(ctx: Context) = MediaListener.declared(ctx) && MediaListener.allowed(ctx)
    fun isXiaomi() = Build.MANUFACTURER.equals("Xiaomi", true) || Build.BRAND.equals("Redmi", true) || Build.BRAND.equals("POCO", true)

    /**
     * Uprawnienia HyperOS/MIUI (AppOps): 10021 = „Wyświetlanie wyskakujących okien w tle”,
     * 10020 = „Wyświetlanie na ekranie blokady”. null = nie da się sprawdzić.
     */
    fun miuiAllowed(ctx: Context, op: Int): Boolean? {
        if (!isXiaomi()) return null
        return try {
            val ops = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val m = AppOpsManager::class.java.getMethod("checkOpNoThrow", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java)
            (m.invoke(ops, op, Process.myUid(), ctx.packageName) as Int) == AppOpsManager.MODE_ALLOWED
        } catch (_: Throwable) { null }
    }
    const val MIUI_BG_START = 10021
    const val MIUI_LOCKSCREEN = 10020

    /** Co jeszcze blokuje uruchamianie z tła (pusta lista = wszystko gotowe). */
    fun blockers(ctx: Context): List<String> {
        val out = ArrayList<String>()
        if (!canStartFromBackground(ctx)) out += "zgoda „Wyświetlanie nad innymi aplikacjami”"
        if (miuiAllowed(ctx, MIUI_BG_START) == false) out += "Xiaomi: „Wyświetlanie wyskakujących okien w tle”"
        if (miuiAllowed(ctx, MIUI_LOCKSCREEN) == false) out += "Xiaomi: „Wyświetlanie na ekranie blokady”"
        return out
    }

    // ---------- uczenie się stałych powiadomień (wersja pełna) ----------

    private fun isPersistent(n: android.service.notification.StatusBarNotification) =
        n.isOngoing || (n.notification.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0

    /** Wołane z MediaListener: pilnowana aplikacja pokazała stałe powiadomienie → zapamiętaj, że takie ma. */
    fun notificationPosted(ctx: Context, sbn: android.service.notification.StatusBarNotification) {
        if (!isPersistent(sbn) || sbn.packageName !in watched(ctx)) return
        p(ctx).edit().putBoolean("notif_${sbn.packageName}", true).putBoolean("dismissed_${sbn.packageName}", false).apply()
    }

    /**
     * Stałe powiadomienie pilnowanej aplikacji zniknęło. reason z NotificationListenerService:
     * 2/3 = odsunięte przez użytkownika (wtedy to nie znaczy, że aplikacja padła), inne = system/aplikacja.
     */
    fun notificationGone(ctx: Context, sbn: android.service.notification.StatusBarNotification, reason: Int) {
        val pkg = sbn.packageName
        if (!enabled(ctx) || pkg !in watched(ctx) || !isPersistent(sbn)) return
        if (reason == 2 || reason == 3) {
            p(ctx).edit().putBoolean("dismissed_$pkg", true).apply()
            return
        }
        // daj systemowi chwilę (aplikacja może tylko podmieniać powiadomienie), potem sprawdź
        main.postDelayed({ check(ctx.applicationContext, "notif") }, 15_000L)
    }

    fun learnFromActive(ctx: Context) {
        val l = MediaListener.instance ?: return
        val w = watched(ctx)
        try {
            val e = p(ctx).edit()
            l.activeNotifications?.filter { it.packageName in w && isPersistent(it) }?.forEach { e.putBoolean("notif_${it.packageName}", true) }
            e.apply()
        } catch (_: Throwable) {}
    }

    // ---------- stan aplikacji ----------

    fun bootAt(): Long = System.currentTimeMillis() - SystemClock.elapsedRealtime()

    /** Czy system trzyma aplikację w stanie „zatrzymana” (wymuszone zatrzymanie, czyszczenie pamięci). */
    fun forceStopped(ctx: Context, pkg: String): Boolean = try {
        (ctx.packageManager.getApplicationInfo(pkg, 0).flags and ApplicationInfo.FLAG_STOPPED) != 0
    } catch (_: Throwable) { false }

    fun status(ctx: Context, pkg: String): Status {
        val ai = try { ctx.packageManager.getApplicationInfo(pkg, 0) } catch (_: Throwable) { null }
            ?: return Status(St.UNKNOWN, "nie jest zainstalowana")
        if (!ai.enabled) return Status(St.UNKNOWN, "wyłączona w ustawieniach systemu")
        val pr = p(ctx)
        val now = System.currentTimeMillis()
        val boot = bootAt()
        val okAt = pr.getLong("ok_$pkg", 0L)                 // ostatnie potwierdzone uruchomienie przez strażnika
        val recentlyFixed = now - okAt < 30 * 60_000L
        // 1. wymuszone zatrzymanie — najpewniejszy znak
        if ((ai.flags and ApplicationInfo.FLAG_STOPPED) != 0) return Status(St.STOPPED, "zamknięta przez system (wymuszone zatrzymanie)")
        // 2. stałe powiadomienie (wersja pełna)
        val listener = MediaListener.instance
        val ongoing = listener != null && try { listener.activeNotifications?.any { it.packageName == pkg && isPersistent(it) } == true } catch (_: Throwable) { false }
        if (ongoing) pr.edit().putBoolean("notif_$pkg", true).putBoolean("dismissed_$pkg", false).apply()
        val notifSignal = listener != null && pr.getBoolean("notif_$pkg", false) && !pr.getBoolean("dismissed_$pkg", false)
        // 3. stan procesu z systemu (jeśli dostępny — rozstrzyga)
        val ps = ProcState.state(ctx, pkg)
        if (ps != null) {
            if (ps >= ProcState.GONE) return Status(St.STOPPED, "proces nie działa")
            // aplikacja, która zwykle trzyma usługę w tle (Sync, aplikacja zegarka), a teraz jej nie ma:
            // została zamknięta (np. przesunięciem z ostatnich), proces może jeszcze wisieć w pamięci
            if (ps in 3..5) pr.edit().putLong("fgsSeen_$pkg", now).apply()
            else if (ps > 5 && pr.getLong("fgsSeen_$pkg", 0L) > 0L && now - okAt > 2 * 60_000L)
                return Status(St.STOPPED, "usługa w tle nie działa (" + ProcState.describe(ps) + ")")
            // proces tylko „uśpiony”, a stałe powiadomienie zniknęło → usługa w tle padła
            if (notifSignal && !ongoing && ps >= ProcState.CACHED && !recentlyFixed) return Status(St.STOPPED, "usługa w tle nie działa (proces uśpiony)")
            return Status(St.RUNNING, ProcState.describe(ps) + if (ongoing) " · stałe powiadomienie" else "")
        }
        if (ongoing) return Status(St.RUNNING, "działa (stałe powiadomienie)")
        if (notifSignal) return if (recentlyFixed) Status(St.UNKNOWN, "uruchomiona ponownie o ${hm(okAt)}")
            else Status(St.STOPPED, "brak stałego powiadomienia")
        // 4. dane o użyciu od startu telefonu: tylko „czy w ogóle była uruchomiona od restartu”
        if (Extras.usageAllowed(ctx)) {
            try {
                val um = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
                val ev = um.queryEvents(boot, now)
                val e = UsageEvents.Event()
                var anyAt = 0L
                var fgsAt = 0L
                while (ev.hasNextEvent()) {
                    ev.getNextEvent(e)
                    if (e.packageName != pkg) continue
                    anyAt = e.timeStamp
                    if (Build.VERSION.SDK_INT >= 29 && e.eventType == UsageEvents.Event.FOREGROUND_SERVICE_START) fgsAt = e.timeStamp
                }
                if (anyAt == 0L) return when {
                    okAt > boot -> Status(St.UNKNOWN, "uruchomiona o ${hm(okAt)}")
                    now - boot > 3 * 86400_000L -> Status(St.UNKNOWN, "brak danych z ostatnich dni")
                    else -> Status(St.STOPPED, "nie uruchomiona od startu telefonu (${hm(boot)})")
                }
                // aktywność od restartu nie mówi, czy proces wciąż żyje (ubicie nie zostawia śladu)
                val last = maxOf(okAt, pr.getLong("launch_$pkg", 0L))
                return Status(St.UNKNOWN, (if (fgsAt > 0) "usługa w tle zgłoszona o ${hm(fgsAt)}" else "aktywna o ${hm(anyAt)}") +
                    (if (last > 0) " · odświeżona o ${hm(last)}" else ""))
            } catch (_: Throwable) {}
        }
        // 5. bez uprawnień: tylko start telefonu
        val launched = maxOf(okAt, pr.getLong("launch_$pkg", 0L))
        return if (launched < boot) Status(St.STOPPED, "nie uruchamiana od startu telefonu")
        else Status(St.UNKNOWN, "uruchomiona o ${hm(launched)} (bez dostępu do danych o użyciu nie widać więcej)")
    }

    /** Czy aplikację liczyć jako działającą (ikona strażnika): pewny stan albo niedawne odświeżenie przez strażnika. */
    fun countsAsRunning(ctx: Context, pkg: String, st: Status): Boolean = when (st.st) {
        St.RUNNING -> true
        St.STOPPED -> false
        St.UNKNOWN -> System.currentTimeMillis() - maxOf(p(ctx).getLong("ok_$pkg", 0L), p(ctx).getLong("launch_$pkg", 0L)) < refreshMs(ctx) + 10 * 60_000L
    }

    /** Gdy stanu nie da się sprawdzić: odświeżanie (uruchomienie) przy zgaszonym ekranie co tyle minut. */
    fun refreshMin(ctx: Context) = p(ctx).getInt("refreshMin", 15)
    fun setRefreshMin(ctx: Context, m: Int) = p(ctx).edit().putInt("refreshMin", m).apply()
    fun refreshMs(ctx: Context) = refreshMin(ctx) * 60_000L
    fun refreshUnknown(ctx: Context) = p(ctx).getBoolean("refreshUnknown", true)
    fun setRefreshUnknown(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("refreshUnknown", on).apply()
    /**
     * Odświeżaj także wtedy, gdy system twierdzi, że aplikacja działa. Na Xiaomi proces bywa „żywy”
     * (usługa w tle zgłoszona), a aplikacja i tak nie synchronizuje — wtedy pomaga tylko ponowne uruchomienie.
     */
    fun refreshAlways(ctx: Context) = p(ctx).getBoolean("refreshAlways", true)
    fun setRefreshAlways(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("refreshAlways", on).apply()

    private fun hm(t: Long) = SimpleDateFormat(if (t < System.currentTimeMillis() - 20 * 3600_000L) "d.MM HH:mm" else "HH:mm", pl).format(Date(t))

    // ---------- sprawdzanie i uruchamianie ----------

    private var lastCheck = 0L
    private var busyUntil = 0L

    /** Czysty stan pamięci (testy). */
    fun resetState() { lastCheck = 0L; busyUntil = 0L }

    private fun screenOn(ctx: Context) = (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive

    /** Czy na wierzchu jest ekran główny (launcher; na Xiaomi także ekran ostatnich aplikacji). */
    fun onHomeScreen(ctx: Context): Boolean {
        if (!Extras.usageAllowed(ctx)) return false
        return try {
            val home = ctx.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
                ?.activityInfo?.packageName ?: return false
            val um = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val now = System.currentTimeMillis()
            val ev = um.queryEvents(now - 3 * 3600_000L, now)
            val e = UsageEvents.Event()
            var last: String? = null
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e)
                if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) last = e.packageName
            }
            last == home
        } catch (_: Throwable) { false }
    }

    /** Wołane z alarmu co minutę: przy zgaszonym ekranie co minutę, przy włączonym co ~2 minuty. */
    // ---------- moduły Pixel Widget (własne usługi aplikacji) ----------

    /** Stan modułu: ok = true/false, null = nie dotyczy (wyłączony przez użytkownika). [fix] — naprawa (w tle). */
    class Module(val id: String, val name: String, val ok: Boolean?, val why: String, val fix: ((Context) -> Unit)?)

    fun modules(ctx: Context): List<Module> {
        val app = ctx.applicationContext
        val out = ArrayList<Module>()
        out += Module("service", "Usługa w tle (zegar, widgety)", KeepAliveService.running,
            if (KeepAliveService.running) "działa" else "zatrzymana przez system", { c -> Updater.startService(c) })
        out += Module("callwatch", "Wykrywanie rozmów", if (!CallEngine.paired(app)) null else CallRec.listening(),
            when { !CallEngine.paired(app) -> "nagrywanie rozmów nie jest skonfigurowane"; CallRec.listening() -> "nasłuchuje"; else -> "nie nasłuchuje" },
            { c -> CallRec.register(c) })
        if (CallEngine.paired(app)) {
            val alive = try { CallEngine.alive(app) } catch (_: Throwable) { false }
            out += Module("callhelper", "Nagrywanie rozmów — proces pomocniczy", alive,
                if (alive) "połączony" else "rozłączony (po restarcie trzeba Wi‑Fi albo „Połącz”)", { c -> CallEngine.ensure(c) })
        }
        if (MediaListener.declared(app)) {
            val allowed = MediaListener.allowed(app)
            val conn = MediaListener.instance != null
            val rebind: (Context) -> Unit = { c -> try { android.service.notification.NotificationListenerService.requestRebind(android.content.ComponentName(c, MediaListener::class.java)) } catch (_: Throwable) {} }
            out += Module("notif", "Dostęp do powiadomień", if (!allowed) false else conn,
                when { !allowed -> "brak zgody — włącz w ustawieniach"; conn -> "połączony"; else -> "rozłączony przez system" },
                if (allowed) rebind else null)
        }
        val rec = listOfNotNull(
            if (ScreenRecService.state != ScreenRecService.State.IDLE) "ekran" else null,
            if (DictService.recording) "dyktafon" else null,
            if (CallRec.session != null) "rozmowa" else null,
        )
        out += Module("rec", "Nagrywanie", null, if (rec.isEmpty()) "nic się teraz nie nagrywa" else "trwa: " + rec.joinToString(", "), null)
        return out
    }

    /** Naprawia zepsute moduły (wołane przy każdym sprawdzeniu strażnika). */
    fun healModules(ctx: Context) {
        val app = ctx.applicationContext
        Thread {
            for (m in try { modules(app) } catch (_: Throwable) { emptyList() }) {
                if (m.ok == false && m.fix != null) {
                    val k = "modfix_${m.id}"
                    if (System.currentTimeMillis() - p(app).getLong(k, 0L) < 5 * 60_000L) continue
                    p(app).edit().putLong(k, System.currentTimeMillis()).apply()
                    note(app, "Moduł „${m.name}”: ${m.why} → naprawiam")
                    try { m.fix.invoke(app) } catch (_: Throwable) {}
                }
            }
        }.start()
    }

    fun tick(ctx: Context) {
        if (!enabled(ctx)) return
        // usługa w tle odbiera zgaszenie ekranu i odblokowanie — jeśli system ją zamknął, uruchom ponownie
        if (!KeepAliveService.running) Updater.startService(ctx)
        val gap = if (screenOn(ctx)) 55_000L else 50_000L
        if (SystemClock.elapsedRealtime() - lastCheck < gap) return
        check(ctx, "tick")
    }

    private val REASON = mapOf("boot" to "start telefonu", "unlock" to "odblokowanie", "screen_off" to "zgaszenie ekranu",
        "tick" to "sprawdzanie okresowe", "notif" to "zniknęło powiadomienie", "manual" to "ręcznie", "settings" to "ustawienia")

    /**
     * reason: boot, unlock, screen_off, tick, notif, manual, settings
     * Zwraca listę pakietów, które nie działają.
     */
    fun check(ctx: Context, reason: String): List<String> {
        val app = ctx.applicationContext
        if (!enabled(app)) { GuardWidget.update(app, null); return emptyList() }
        lastCheck = SystemClock.elapsedRealtime()
        if (modulesOn(app)) healModules(app)
        val pr = p(app)
        val now = System.currentTimeMillis()
        val all = watched(app).filter { installed(app, it) }.map { it to status(app, it) }
        GuardWidget.update(app, all)
        val dead = all.filter { it.second.st == St.STOPPED }.map { it.first }
        val manual = reason == "manual"
        // stanu nie da się sprawdzić → odświeżanie co 30 min (przy zgaszonym ekranie), ręcznie zawsze
        val stale = all.filter { (pkg, s) ->
            (s.st == St.UNKNOWN || (s.st == St.RUNNING && refreshAlways(app))) && (manual || ((s.st == St.RUNNING || refreshUnknown(app)) &&
                now - maxOf(pr.getLong("launch_$pkg", 0L), pr.getLong("ok_$pkg", 0L)) > refreshMs(app)))
        }.map { it.first }
        val r = REASON[reason] ?: reason
        if (dead.isEmpty() && stale.isEmpty()) {
            cancelNotif(app)
            if (reason !in setOf("tick", "unlock")) note(app, "$r: " + all.joinToString("; ") { label(app, it.first) + " — " + it.second.why }.ifEmpty { "brak pilnowanych aplikacji" })
            return dead
        }
        val deadTxt = all.filter { it.first in dead || it.first in stale }.joinToString("; ") {
            label(app, it.first) + (if (it.second.st == St.STOPPED) " nie działa (" else " — stan nieznany (") + it.second.why + ")"
        }
        if (SystemClock.elapsedRealtime() < busyUntil) return dead
        val off = !screenOn(app)
        // przy odblokowaniu: tylko te, których uruchomienie przy zgaszonym ekranie się nie udało (albo nie zdążyło)
        val unlockNow = reason == "unlock" && unlockFallback(app)
        // ekran główny (albo ostatnie aplikacje): świeżo zamknięte uruchom od razu — mignie na chwilę i wróci
        val homeDead = if (!off && !manual && homeNow(app) && dead.isNotEmpty() && onHomeScreen(app))
            dead.filter { now - pr.getLong("fgsSeen_$it", 0L) < 20 * 60_000L || pr.getLong("launch_$it", 0L) < bootAt() } else emptyList()
        val ready = when {
            manual -> dead + stale
            // odblokowanie: od razu, jeśli ostatnia próba przy zgaszonym ekranie została zablokowana
            // (albo dawno nie było żadnej) — bez czekania na odstęp między próbami
            homeDead.isNotEmpty() -> homeDead.filter { attemptsLastHour(app, it) < 4 && now - pr.getLong("launch_$it", 0L) > 60_000L }
            unlockNow -> dead.filter {
                attemptsLastHour(app, it) < 6 &&
                    (pr.getLong("failed_$it", 0L) > pr.getLong("ok_$it", 0L) || now - pr.getLong("launch_$it", 0L) > 15 * 60_000L)
            }
            // odstęp między próbami dla martwych rośnie 3 → 6 → 12 → 24 min, najwyżej 4 na godzinę
            else -> dead.filter {
                val n = attemptsLastHour(app, it)
                n < 4 && now - pr.getLong("launch_$it", 0L) > (3 * 60_000L shl n)
            } + if (off) stale else emptyList()
        }
        val auto = mode(app) == "auto"
        if ((auto && (off || unlockNow || homeDead.isNotEmpty()) && ready.isNotEmpty()) || (manual && ready.isNotEmpty())) {
            note(app, "$r: $deadTxt → uruchamiam" + if (off) " (ekran zgaszony)" else if (homeDead.isNotEmpty()) " (jesteś na ekranie głównym)" else "")
            launch(app, ready, back = !manual, auto = !manual)
        } else if (dead.isNotEmpty()) {
            if (reason != "tick" || pr.getString("lastDeadTxt", "") != deadTxt)
                note(app, "$r: $deadTxt → " + when {
                    !auto -> "powiadomienie (tryb: tylko powiadomienie)"
                    !off -> "uruchomię przy zgaszeniu ekranu"
                    else -> "odczekuję przed kolejną próbą"
                })
            pr.edit().putString("lastDeadTxt", deadTxt).apply()
            notifyDead(app, dead)
        }
        return dead + if (manual) stale else emptyList()
    }

    private fun attemptsLastHour(ctx: Context, pkg: String): Int {
        val now = System.currentTimeMillis()
        return p(ctx).getString("tries_$pkg", "")!!.split(',').mapNotNull { it.toLongOrNull() }.count { now - it < 3600_000L }
    }

    /**
     * Uruchamia aplikacje jedna po drugiej i sprawdza, czy naprawdę wstały. Potem (back = true) wraca tam, gdzie
     * byłeś: do poprzedniej aplikacji albo na ekran główny. Telefon nie zaśnie w trakcie (blokada uśpienia).
     */
    fun launch(ctx: Context, pkgs: List<String>, back: Boolean, auto: Boolean = false) {
        val app = ctx.applicationContext
        if (pkgs.isEmpty()) return
        busyUntil = SystemClock.elapsedRealtime() + pkgs.size * 4_000L + 3_000L
        cancelNotif(app)
        val wl = try {
            (app.getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pixelwidget:guard").apply { acquire(pkgs.size * 5_000L + 5_000L) }
        } catch (_: Throwable) { null }
        val prev = if (back) previousApp(app, pkgs) else null
        launchNext(app, pkgs, 0, back, auto, prev, wl, ArrayList())
    }

    private fun launchNext(app: Context, pkgs: List<String>, i: Int, back: Boolean, auto: Boolean, prev: String?,
                           wl: PowerManager.WakeLock?, failed: ArrayList<String>) {
        if (i >= pkgs.size) {
            if (back && failed.size < pkgs.size) goBack(app, prev)   // nic nie wstało = nic się nie otworzyło, nie ma dokąd wracać
            busyUntil = SystemClock.elapsedRealtime() + 2_000L
            if (failed.isNotEmpty()) notifyDead(app, failed)
            main.postDelayed({ try { GuardWidget.refresh(app) } catch (_: Throwable) {} }, 1_500L)
            try { if (wl?.isHeld == true) wl.release() } catch (_: Throwable) {}
            return
        }
        val pkg = pkgs[i]
        val li = app.packageManager.getLaunchIntentForPackage(pkg)
        val started = System.currentTimeMillis()
        val startedUp = SystemClock.elapsedRealtime()       // do liczenia czasu oczekiwania (odporne na zmianę zegara)
        val wasStopped = forceStopped(app, pkg)
        if (li == null) {
            note(app, label(app, pkg) + ": nie ma ekranu startowego — nie da się jej uruchomić")
            launchNext(app, pkgs, i + 1, back, auto, prev, wl, failed); return
        }
        try {
            li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            app.startActivity(li)
            if (auto) record(app, pkg)
        } catch (t: Throwable) {
            note(app, label(app, pkg) + ": błąd uruchamiania (${t.javaClass.simpleName})")
            failed += pkg
            p(app).edit().putLong("failed_$pkg", System.currentTimeMillis()).apply()
            launchNext(app, pkgs, i + 1, back, auto, prev, wl, failed)
            return
        }
        val canSee = Extras.usageAllowed(app)
        fun done(ok: Boolean, waited: Long) {
            val e = p(app).edit()
            if (ok) {
                e.putLong("ok_$pkg", System.currentTimeMillis())
                note(app, label(app, pkg) + ": uruchomiona ✓ (${waited} ms)")
            } else {
                e.putLong("failed_$pkg", System.currentTimeMillis())
                val b = blockers(app)
                note(app, label(app, pkg) + ": system zablokował uruchomienie z tła" +
                    (if (b.isNotEmpty()) " — brakuje: " + b.joinToString(", ") else if (!screenOn(app)) " — spróbuję zaraz po odblokowaniu" else ""))
                failed += pkg
            }
            e.apply()
            // chwila na uruchomienie usługi w tle, zanim przełączymy dalej
            main.postDelayed({ launchNext(app, pkgs, i + 1, back, auto, prev, wl, failed) }, if (ok) 400L else 0L)
        }
        fun poll() {
            val waited = SystemClock.elapsedRealtime() - startedUp
            val ok = (wasStopped && !forceStopped(app, pkg)) || (canSee && resumedSince(app, pkg, started - 500))
            when {
                ok -> done(true, waited)
                waited >= 3_000L -> {
                    // bez danych o użyciu i bez flagi „zatrzymana” nie da się potwierdzić — zakładamy sukces;
                    // okno uruchomione za ekranem blokady bywa niewidoczne dla danych o użyciu, więc jeszcze raz
                    // sprawdzamy stan aplikacji (usługa w tle / powiadomienie) — jeśli już działa, to sukces
                    val alive = !forceStopped(app, pkg) && status(app, pkg).st != St.STOPPED
                    if ((!canSee && !wasStopped) || alive) done(true, waited) else done(false, waited)
                }
                else -> main.postDelayed({ poll() }, 150L)
            }
        }
        main.postDelayed({ poll() }, 150L)
    }

    /** Czy okno aplikacji było na wierzchu od [since] (zdarzenie ACTIVITY_RESUMED). */
    private fun resumedSince(ctx: Context, pkg: String, since: Long): Boolean = try {
        val um = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val ev = um.queryEvents(since, System.currentTimeMillis() + 1000)
        val e = UsageEvents.Event()
        var hit = false
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e)
            @Suppress("DEPRECATION")
            if (e.packageName == pkg && e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) { hit = true; break }
        }
        hit
    } catch (_: Throwable) { false }

    private fun homePackage(ctx: Context): String? = try {
        ctx.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
    } catch (_: Throwable) { null }

    /** Aplikacja, której używałeś przed uruchomieniem (żeby do niej wrócić), albo null = ekran główny. */
    private fun previousApp(ctx: Context, skip: List<String>): String? {
        if (!Extras.usageAllowed(ctx)) return null
        return try {
            val um = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val now = System.currentTimeMillis()
            val ev = um.queryEvents(now - 30 * 60_000L, now)
            val e = UsageEvents.Event()
            var last: String? = null
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e)
                @Suppress("DEPRECATION")
                if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) last = e.packageName
            }
            val home = homePackage(ctx)
            last?.takeIf { it != home && it != ctx.packageName && it !in skip && it != "com.android.systemui" && !it.contains("keyguard") }
        } catch (_: Throwable) { null }
    }

    private fun goBack(app: Context, prev: String?) {
        val i = prev?.let { app.packageManager.getLaunchIntentForPackage(it) }
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            ?: Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        try { app.startActivity(i) } catch (_: Throwable) {}
    }

    private fun record(ctx: Context, pkg: String) {
        val pr = p(ctx)
        val now = System.currentTimeMillis()
        val tries = (pr.getString("tries_$pkg", "")!!.split(',').mapNotNull { it.toLongOrNull() }.filter { now - it < 3600_000L } + now).joinToString(",")
        pr.edit().putLong("launch_$pkg", now).putString("tries_$pkg", tries).apply()
    }

    /** Wpis w dzienniku; ten sam wpis nie powtarza się częściej niż co 10 min. */
    fun note(ctx: Context, line: String) {
        val pr = p(ctx)
        val now = System.currentTimeMillis()
        if (pr.getString("lastNote", "") == line && now - pr.getLong("lastNoteAt", 0L) < 10 * 60_000L) return
        val full = SimpleDateFormat("d.MM HH:mm:ss", pl).format(Date(now)) + " · " + line
        pr.edit().putString("lastNote", line).putLong("lastNoteAt", now)
            .putString("log", JSONArray((listOf(full) + log(ctx)).take(40)).toString()).apply()
    }

    fun log(ctx: Context): List<String> = try {
        val a = JSONArray(p(ctx).getString("log", "[]"))
        (0 until a.length()).map { a.getString(it) }
    } catch (_: Throwable) { emptyList() }

    fun clearLog(ctx: Context) = p(ctx).edit().putString("log", "[]").putString("lastNote", "").apply()

    // ---------- powiadomienie ----------

    private fun notifyDead(ctx: Context, dead: List<String>) {
        val app = ctx.applicationContext
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        try {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Strażnik aplikacji", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        } catch (_: Throwable) {}
        val names = dead.joinToString(", ") { label(app, it) }
        // jedna aplikacja: dotknięcie otwiera ją bezpośrednio; kilka: nasze przezroczyste okno uruchamia wszystkie
        val tap = if (dead.size == 1) app.packageManager.getLaunchIntentForPackage(dead[0])?.let {
            PendingIntent.getActivity(app, 30, it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        } else null
        val launchAll = tap ?: PendingIntent.getActivity(app, 31, Intent(app, GuardLaunchActivity::class.java).putExtra("pkgs", dead.toTypedArray()),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val b = blockers(app)
        val text = when {
            mode(app) != "auto" -> "Dotknij, aby uruchomić"
            b.isNotEmpty() -> "Dotknij, aby uruchomić. Uruchamianie w tle blokuje: " + b.joinToString(", ")
            else -> "Uruchomię przy zgaszonym ekranie — albo dotknij teraz"
        }
        val nb = Notification.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (dead.size == 1) "$names nie działa" else "Nie działają: $names")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(launchAll)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, if (dead.size == 1) "Uruchom" else "Uruchom wszystkie", launchAll).build())
        if (b.isNotEmpty()) {
            val fix = PendingIntent.getActivity(app, 32, Intent(app, SettingsActivity::class.java).putExtra("open", "guard"),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            nb.addAction(Notification.Action.Builder(null, "Napraw uprawnienia", fix).build())
        }
        try { nm.notify(NOTIF_ID, nb.build()) } catch (_: Throwable) {}
    }

    fun cancelNotif(ctx: Context) {
        try { (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIF_ID) } catch (_: Throwable) {}
    }

    // ---------- Xiaomi ----------

    /** HyperOS/MIUI: ekran „Inne uprawnienia” Pixel Widget (okna w tle, ekran blokady). */
    fun miuiPermissionIntents(ctx: Context): List<Intent> = listOf(
        Intent("miui.intent.action.APP_PERM_EDITOR").setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity")
            .putExtra("extra_pkgname", ctx.packageName),
        Intent("miui.intent.action.APP_PERM_EDITOR").setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.AppPermissionsEditorActivity")
            .putExtra("extra_pkgname", ctx.packageName),
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + ctx.packageName)),
    )

    fun miuiAutostartIntents(): List<Intent> = listOf(
        Intent().setClassName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
        Intent("miui.intent.action.OP_AUTO_START").addCategory(Intent.CATEGORY_DEFAULT),
    )
}

/**
 * Przezroczyste okno z powiadomienia albo widgetu strażnika: uruchamia wskazane aplikacje
 * (dotknięcie użytkownika = system zawsze pozwala). Z widgetu: uruchamia niedziałające i wraca na ekran główny.
 */
class GuardLaunchActivity : android.app.Activity() {
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        val fromWidget = intent?.getBooleanExtra("fromWidget", false) == true
        if (fromWidget) {
            val all = AppGuard.watched(this).filter { AppGuard.installed(this, it) }.map { it to AppGuard.status(this, it) }
            val todo = all.filter { !AppGuard.countsAsRunning(this, it.first, it.second) || it.second.st != AppGuard.St.RUNNING }.map { it.first }
            AppGuard.note(this, "widget: " + if (todo.isEmpty()) "wszystko działa" else "uruchamiam " + todo.joinToString(", ") { AppGuard.label(this, it) })
            if (todo.isEmpty()) android.widget.Toast.makeText(this, "Wszystkie aplikacje działają ✓", android.widget.Toast.LENGTH_SHORT).show()
            else AppGuard.launch(this, todo, back = true)
            GuardWidget.update(this, all)
        } else {
            val pkgs = intent?.getStringArrayExtra("pkgs")?.toList() ?: AppGuard.watched(this)
            AppGuard.launch(this, pkgs, back = false)
        }
        finish()
    }
}
