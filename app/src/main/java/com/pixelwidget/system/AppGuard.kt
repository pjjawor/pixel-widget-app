package com.pixelwidget.system

import android.app.Notification
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import com.pixelwidget.core.Format
import com.pixelwidget.data.device.NotificationAccess
import com.pixelwidget.data.device.PhoneStats
import com.pixelwidget.data.device.ProcState
import com.pixelwidget.widget.GuardWidget
import com.pixelwidget.widget.WidgetTicker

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

    enum class St { RUNNING, STOPPED, UNKNOWN }
    class Status(val st: St, val why: String)

    private val main = Handler(Looper.getMainLooper())
    internal val pl = Format.PL
    internal fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ---------- ustawienia ----------

    fun enabled(ctx: Context) = p(ctx).getBoolean("on", false)
    fun setEnabled(ctx: Context, on: Boolean) {
        p(ctx).edit().putBoolean("on", on).apply()
        if (on) {
            WidgetTicker.scheduleTick(ctx); WidgetTicker.startService(ctx)
            GuardLog.note(ctx, "strażnik włączony")
            check(ctx, "settings")
        } else { GuardLog.cancelNotif(ctx); GuardLog.note(ctx, "strażnik wyłączony"); GuardWidget.update(ctx.applicationContext, null) }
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
    fun notifAccess(ctx: Context) = NotificationAccess.declared(ctx) && NotificationAccess.allowed(ctx)

    /** Co jeszcze blokuje uruchamianie z tła (pusta lista = wszystko gotowe). */
    fun blockers(ctx: Context): List<String> {
        val out = ArrayList<String>()
        if (!canStartFromBackground(ctx)) out += "zgoda „Wyświetlanie nad innymi aplikacjami”"
        if (Xiaomi.miuiAllowed(ctx, Xiaomi.MIUI_BG_START) == false) out += "Xiaomi: „Wyświetlanie wyskakujących okien w tle”"
        if (Xiaomi.miuiAllowed(ctx, Xiaomi.MIUI_LOCKSCREEN) == false) out += "Xiaomi: „Wyświetlanie na ekranie blokady”"
        return out
    }

    // ---------- uczenie się stałych powiadomień (wersja pełna) ----------

    private fun isPersistent(n: android.service.notification.StatusBarNotification) =
        n.isOngoing || (n.notification.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0

    /** Wołane z MediaListener: pilnowana aplikacja pokazała stałe powiadomienie → zapamiętaj, że takie ma. */
    fun notificationPosted(ctx: Context, sbn: android.service.notification.StatusBarNotification) {
        if (!isPersistent(sbn) || sbn.packageName !in GuardPrefs.watched(ctx)) return
        p(ctx).edit().putBoolean("notif_${sbn.packageName}", true).putBoolean("dismissed_${sbn.packageName}", false).apply()
    }

    /**
     * Stałe powiadomienie pilnowanej aplikacji zniknęło. reason z NotificationListenerService:
     * 2/3 = odsunięte przez użytkownika (wtedy to nie znaczy, że aplikacja padła), inne = system/aplikacja.
     */
    fun notificationGone(ctx: Context, sbn: android.service.notification.StatusBarNotification, reason: Int) {
        val pkg = sbn.packageName
        if (!enabled(ctx) || pkg !in GuardPrefs.watched(ctx) || !isPersistent(sbn)) return
        if (reason == 2 || reason == 3) {
            p(ctx).edit().putBoolean("dismissed_$pkg", true).apply()
            return
        }
        // daj systemowi chwilę (aplikacja może tylko podmieniać powiadomienie), potem sprawdź
        main.postDelayed({ check(ctx.applicationContext, "notif") }, 15_000L)
    }

    fun learnFromActive(ctx: Context) {
        val l = NotificationAccess.instance ?: return
        val w = GuardPrefs.watched(ctx)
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
        val listener = NotificationAccess.instance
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
        if (notifSignal) return if (recentlyFixed) Status(St.UNKNOWN, "uruchomiona ponownie o ${GuardLog.hm(okAt)}")
            else Status(St.STOPPED, "brak stałego powiadomienia")
        // 4. dane o użyciu od startu telefonu: tylko „czy w ogóle była uruchomiona od restartu”
        if (PhoneStats.usageAllowed(ctx)) {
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
                    okAt > boot -> Status(St.UNKNOWN, "uruchomiona o ${GuardLog.hm(okAt)}")
                    now - boot > 3 * 86400_000L -> Status(St.UNKNOWN, "brak danych z ostatnich dni")
                    else -> Status(St.STOPPED, "nie uruchomiona od startu telefonu (${GuardLog.hm(boot)})")
                }
                // aktywność od restartu nie mówi, czy proces wciąż żyje (ubicie nie zostawia śladu)
                val last = maxOf(okAt, pr.getLong("launch_$pkg", 0L))
                return Status(St.UNKNOWN, (if (fgsAt > 0) "usługa w tle zgłoszona o ${GuardLog.hm(fgsAt)}" else "aktywna o ${GuardLog.hm(anyAt)}") +
                    (if (last > 0) " · odświeżona o ${GuardLog.hm(last)}" else ""))
            } catch (_: Throwable) {}
        }
        // 5. bez uprawnień: tylko start telefonu
        val launched = maxOf(okAt, pr.getLong("launch_$pkg", 0L))
        return if (launched < boot) Status(St.STOPPED, "nie uruchamiana od startu telefonu")
        else Status(St.UNKNOWN, "uruchomiona o ${GuardLog.hm(launched)} (bez dostępu do danych o użyciu nie widać więcej)")
    }

    /** Czy aplikację liczyć jako działającą (ikona strażnika): pewny stan albo niedawne odświeżenie przez strażnika. */
    fun countsAsRunning(ctx: Context, pkg: String, st: Status): Boolean = when (st.st) {
        St.RUNNING -> true
        St.STOPPED -> false
        St.UNKNOWN -> System.currentTimeMillis() - maxOf(p(ctx).getLong("ok_$pkg", 0L), p(ctx).getLong("launch_$pkg", 0L)) < GuardPrefs.refreshMs(ctx) + 10 * 60_000L
    }

    // ---------- sprawdzanie i uruchamianie ----------

    private var lastCheck = 0L
    private var busyUntil = 0L

    /** Czysty stan pamięci (testy). */
    fun resetState() { lastCheck = 0L; busyUntil = 0L }

    private fun screenOn(ctx: Context) = (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive

    /** Czy na wierzchu jest ekran główny (launcher; na Xiaomi także ekran ostatnich aplikacji). */
    fun onHomeScreen(ctx: Context): Boolean {
        if (!PhoneStats.usageAllowed(ctx)) return false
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

    fun tick(ctx: Context) {
        if (!enabled(ctx)) return
        // usługa w tle odbiera zgaszenie ekranu i odblokowanie — jeśli system ją zamknął, uruchom ponownie
        if (!KeepAliveService.running) WidgetTicker.startService(ctx)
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
        if (GuardPrefs.modulesOn(app)) GuardModules.healModules(app)
        val pr = p(app)
        val now = System.currentTimeMillis()
        val all = GuardPrefs.watched(app).filter { installed(app, it) }.map { it to status(app, it) }
        GuardWidget.update(app, all)
        val dead = all.filter { it.second.st == St.STOPPED }.map { it.first }
        val manual = reason == "manual"
        // stanu nie da się sprawdzić → odświeżanie co 30 min (przy zgaszonym ekranie), ręcznie zawsze
        val stale = all.filter { (pkg, s) ->
            (s.st == St.UNKNOWN || (s.st == St.RUNNING && GuardPrefs.refreshAlways(app))) && (manual || ((s.st == St.RUNNING || GuardPrefs.refreshUnknown(app)) &&
                now - maxOf(pr.getLong("launch_$pkg", 0L), pr.getLong("ok_$pkg", 0L)) > GuardPrefs.refreshMs(app)))
        }.map { it.first }
        val r = REASON[reason] ?: reason
        if (dead.isEmpty() && stale.isEmpty()) {
            GuardLog.cancelNotif(app)
            if (reason !in setOf("tick", "unlock")) GuardLog.note(app, "$r: " + all.joinToString("; ") { label(app, it.first) + " — " + it.second.why }.ifEmpty { "brak pilnowanych aplikacji" })
            return dead
        }
        val deadTxt = all.filter { it.first in dead || it.first in stale }.joinToString("; ") {
            label(app, it.first) + (if (it.second.st == St.STOPPED) " nie działa (" else " — stan nieznany (") + it.second.why + ")"
        }
        if (SystemClock.elapsedRealtime() < busyUntil) return dead
        val off = !screenOn(app)
        // przy odblokowaniu: tylko te, których uruchomienie przy zgaszonym ekranie się nie udało (albo nie zdążyło)
        val unlockNow = reason == "unlock" && GuardPrefs.unlockFallback(app)
        // ekran główny (albo ostatnie aplikacje): świeżo zamknięte uruchom od razu — mignie na chwilę i wróci
        val homeDead = if (!off && !manual && GuardPrefs.homeNow(app) && dead.isNotEmpty() && onHomeScreen(app))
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
        val auto = GuardPrefs.mode(app) == "auto"
        if ((auto && (off || unlockNow || homeDead.isNotEmpty()) && ready.isNotEmpty()) || (manual && ready.isNotEmpty())) {
            GuardLog.note(app, "$r: $deadTxt → uruchamiam" + if (off) " (ekran zgaszony)" else if (homeDead.isNotEmpty()) " (jesteś na ekranie głównym)" else "")
            launch(app, ready, back = !manual, auto = !manual)
        } else if (dead.isNotEmpty()) {
            if (reason != "tick" || pr.getString("lastDeadTxt", "") != deadTxt)
                GuardLog.note(app, "$r: $deadTxt → " + when {
                    !auto -> "powiadomienie (tryb: tylko powiadomienie)"
                    !off -> "uruchomię przy zgaszeniu ekranu"
                    else -> "odczekuję przed kolejną próbą"
                })
            pr.edit().putString("lastDeadTxt", deadTxt).apply()
            GuardLog.notifyDead(app, dead)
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
        GuardLog.cancelNotif(app)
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
            if (failed.isNotEmpty()) GuardLog.notifyDead(app, failed)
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
            GuardLog.note(app, label(app, pkg) + ": nie ma ekranu startowego — nie da się jej uruchomić")
            launchNext(app, pkgs, i + 1, back, auto, prev, wl, failed); return
        }
        try {
            li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            app.startActivity(li)
            if (auto) record(app, pkg)
        } catch (t: Throwable) {
            GuardLog.note(app, label(app, pkg) + ": błąd uruchamiania (${t.javaClass.simpleName})")
            failed += pkg
            p(app).edit().putLong("failed_$pkg", System.currentTimeMillis()).apply()
            launchNext(app, pkgs, i + 1, back, auto, prev, wl, failed)
            return
        }
        val canSee = PhoneStats.usageAllowed(app)
        fun done(ok: Boolean, waited: Long) {
            val e = p(app).edit()
            if (ok) {
                e.putLong("ok_$pkg", System.currentTimeMillis())
                GuardLog.note(app, label(app, pkg) + ": uruchomiona ✓ (${waited} ms)")
            } else {
                e.putLong("failed_$pkg", System.currentTimeMillis())
                val b = blockers(app)
                GuardLog.note(app, label(app, pkg) + ": system zablokował uruchomienie z tła" +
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
        if (!PhoneStats.usageAllowed(ctx)) return null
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

    // ---------- powiadomienie ----------

    // ---------- Xiaomi ----------

}
