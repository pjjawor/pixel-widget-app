package com.pixelwidget

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.ResolveInfo
import android.os.PowerManager
import com.pixelwidget.data.device.ProcState
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.WidgetKind
import com.pixelwidget.data.settings.WidgetMemory
import com.pixelwidget.nav.Extra
import com.pixelwidget.system.AppGuard
import com.pixelwidget.system.GuardLog
import com.pixelwidget.system.GuardPrefs
import com.pixelwidget.ui.settings.SettingsActivity
import com.pixelwidget.widget.GuardWidget
import java.util.concurrent.TimeUnit
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper

/**
 * Strażnik aplikacji na symulowanym telefonie: scenariusz „wyłączyłem aplikację, zgasiłem ekran”.
 */
@RunWith(RobolectricTestRunner::class)
class AppGuardTest {
    private val app = RuntimeEnvironment.getApplication()
    private val pkg = "com.heytap.health.international"

    private fun install(stopped: Boolean) {
        val ai = ApplicationInfo().apply {
            packageName = pkg; name = "OHealth"; enabled = true
            flags = if (stopped) ApplicationInfo.FLAG_STOPPED else 0
        }
        shadowOf(app.packageManager).installPackage(PackageInfo().apply { packageName = pkg; applicationInfo = ai })
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg)
        shadowOf(app.packageManager).removeResolveInfosForIntent(launcher, pkg)
        shadowOf(app.packageManager).addResolveInfoForIntent(launcher, ResolveInfo().apply {
            activityInfo = ActivityInfo().apply { packageName = pkg; name = "$pkg.MainActivity"; applicationInfo = ai; exported = true }
        })
    }

    private fun screen(on: Boolean) = shadowOf(app.getSystemService(Context.POWER_SERVICE) as PowerManager).setIsInteractive(on)
    private fun idle(ms: Long) = ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)
    private fun drainStarted(): List<Intent> {
        val out = ArrayList<Intent>()
        while (true) out += shadowOf(app).nextStartedActivity ?: break
        return out
    }

    @Before
    fun reset() {
        app.getSharedPreferences("pixelwidget_guard", Context.MODE_PRIVATE).edit().clear().commit()
        AppGuard.resetState()
        ProcState.testOverride = { null }      // domyślnie: telefon nie udostępnia stanu procesów
        drainStarted()
    }

    @Test
    fun settingsAndSuggestions() {
        check(!AppGuard.enabled(app))
        GuardPrefs.setWatched(app, listOf("com.example.sync", "com.example.sync", pkg))
        check(GuardPrefs.watched(app) == listOf("com.example.sync", pkg)) { GuardPrefs.watched(app).toString() }
        check(AppGuard.status(app, "com.example.sync").st == AppGuard.St.UNKNOWN)       // niezainstalowana: nigdy nie uruchamiamy
        check(AppGuard.suggested("com.heytap.health.international", "OHealth"))
        check(AppGuard.suggested("com.nutomic.syncthingandroid", "Syncthing"))
        check(!AppGuard.suggested("com.android.chrome", "Chrome"))
        GuardPrefs.setMode(app, "notify")
        check(GuardPrefs.mode(app) == "notify")
        check(AppGuard.check(app, "manual").isEmpty())                                  // wyłączony strażnik nic nie robi
    }

    /** Wymuszone zatrzymanie → zgaszenie ekranu → uruchomienie, potwierdzenie i powrót na ekran główny. */
    @Test
    fun forceStoppedAppIsRestartedWhenScreenGoesOff() {
        install(stopped = true)
        GuardPrefs.setWatched(app, listOf(pkg))
        app.getSharedPreferences("pixelwidget_guard", Context.MODE_PRIVATE).edit().putBoolean("on", true).commit()
        val st = AppGuard.status(app, pkg)
        println("stan po wymuszonym zatrzymaniu: ${st.st} · ${st.why}")
        check(st.st == AppGuard.St.STOPPED)

        // ekran włączony: tylko ciche powiadomienie, bez otwierania czegokolwiek
        screen(true)
        check(AppGuard.check(app, "tick") == listOf(pkg))
        check(drainStarted().isEmpty()) { "przy włączonym ekranie nie wolno niczego otwierać" }
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        check(shadowOf(nm).allNotifications.isNotEmpty()) { "powinno być powiadomienie" }

        // zgaszenie ekranu: uruchamia
        screen(false)
        AppGuard.check(app, "screen_off")
        val first = drainStarted()
        check(first.isNotEmpty() && (first[0].`package` == pkg || first[0].component?.packageName == pkg)) { "uruchomiono: $first" }
        install(stopped = false)            // system zdejmuje flagę „zatrzymana” po starcie aplikacji
        idle(1_000)
        val after = drainStarted()
        check(after.any { it.hasCategory(Intent.CATEGORY_HOME) }) { "po uruchomieniu powrót na ekran główny: $after" }
        val log = GuardLog.log(app)
        println(log.joinToString("\n"))
        check(log.any { it.contains("uruchomiona ✓") }) { "dziennik powinien potwierdzić uruchomienie" }
        check(shadowOf(nm).allNotifications.isEmpty()) { "powiadomienie powinno zniknąć" }
        check(AppGuard.status(app, pkg).st != AppGuard.St.STOPPED)
    }

    /** System zablokował uruchomienie przy zgaszonym ekranie → ponowna próba zaraz po odblokowaniu. */
    @Test
    fun blockedLaunchIsRetriedAfterUnlock() {
        install(stopped = true)
        GuardPrefs.setWatched(app, listOf(pkg))
        app.getSharedPreferences("pixelwidget_guard", Context.MODE_PRIVATE).edit().putBoolean("on", true).commit()
        screen(false)
        AppGuard.check(app, "screen_off")
        drainStarted()
        idle(4_000)                         // flaga nie zeszła = system zablokował
        drainStarted()
        idle(5_000)                         // użytkownik odblokowuje telefon chwilę później
        check(GuardLog.log(app).any { it.contains("zablokował") }) { GuardLog.log(app).joinToString("\n") }
        // odblokowanie: próbuje od razu, mimo odstępu między próbami
        screen(true)
        AppGuard.check(app, "unlock")
        val s = drainStarted()
        check(s.any { it.`package` == pkg || it.component?.packageName == pkg }) { "po odblokowaniu: $s" }
        install(stopped = false)
        idle(1_000)
        check(GuardLog.log(app).any { it.contains("uruchomiona ✓") })
        // ręczne uruchomienia nie liczą się do odstępów automatycznych prób
        val tries = app.getSharedPreferences("pixelwidget_guard", Context.MODE_PRIVATE).getString("tries_$pkg", "")!!.split(',').filter { it.isNotBlank() }
        AppGuard.launch(app, listOf(pkg), back = false)
        idle(1_000)
        val tries2 = app.getSharedPreferences("pixelwidget_guard", Context.MODE_PRIVATE).getString("tries_$pkg", "")!!.split(',').filter { it.isNotBlank() }
        check(tries.size == tries2.size) { "ręczne uruchomienie nie może zwiększać licznika prób" }
    }

    /** Odsunięte przez użytkownika powiadomienie nie oznacza, że aplikacja padła. */
    @Test
    fun runningAppIsLeftAlone() {
        install(stopped = false)
        GuardPrefs.setWatched(app, listOf(pkg))
        app.getSharedPreferences("pixelwidget_guard", Context.MODE_PRIVATE).edit().putBoolean("on", true).putLong("ok_$pkg", System.currentTimeMillis() + 60_000).commit()
        screen(false)
        val dead = AppGuard.check(app, "screen_off")
        println("działająca aplikacja: ${AppGuard.status(app, pkg).why} → martwe: $dead")
        check(dead.isEmpty())
        check(drainStarted().isEmpty())
    }

    /** Podgląd sekcji strażnika w ustawieniach (settings_guard.png). */
    @Test
    @org.robolectric.annotation.Config(qualifiers = "xxhdpi", sdk = [34])
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun settingsPreview() {
        install(stopped = true)
        GuardPrefs.setWatched(app, listOf(pkg))
        app.getSharedPreferences("pixelwidget_guard", Context.MODE_PRIVATE).edit().putBoolean("on", true).commit()
        GuardLog.note(app, "zgaszenie ekranu: OHealth nie działa (zamknięta przez system) → uruchamiam (ekran zgaszony)")
        GuardLog.note(app, "OHealth: uruchomiona ✓ (420 ms)")
        val act = org.robolectric.Robolectric.buildActivity(SettingsActivity::class.java, Intent(app, SettingsActivity::class.java).putExtra(Extra.OPEN, "guard")).setup().get()
        val inner = (act.findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0) as android.view.ViewGroup).getChildAt(0)
        val w = 1080
        inner.measure(android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED))
        inner.layout(0, 0, w, inner.measuredHeight)
        val bmp = android.graphics.Bitmap.createBitmap(w, minOf(inner.measuredHeight, 16000), android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        c.drawColor(0xFF1A1426.toInt())
        inner.draw(c)
        java.io.File("build/previews").mkdirs()
        java.io.FileOutputStream("build/previews/settings_guard.png").use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Stan procesu z systemu rozstrzyga: proces nie istnieje → uruchom (także bez wymuszonego zatrzymania). */
    @Test
    fun killedProcessIsDetectedAndRestarted() {
        install(stopped = false)
        GuardPrefs.setWatched(app, listOf(pkg))
        app.getSharedPreferences("pixelwidget_guard", Context.MODE_PRIVATE).edit().putBoolean("on", true).commit()
        var alive = false
        ProcState.testOverride = { if (alive) 4 else ProcState.GONE }
        check(AppGuard.status(app, pkg).st == AppGuard.St.STOPPED)
        // ręczne „Sprawdź teraz” uruchamia od razu (to był zgłoszony problem)
        val dead = AppGuard.check(app, "manual")
        check(dead == listOf(pkg)) { "martwe: $dead" }
        val s = drainStarted()
        check(s.any { it.`package` == pkg || it.component?.packageName == pkg }) { "ręczne uruchomienie: $s" }
        alive = true
        idle(4_000)
        check(AppGuard.status(app, pkg).st == AppGuard.St.RUNNING)
        check(GuardWidget.state(app, listOf(pkg to AppGuard.status(app, pkg))).color == GuardWidget.GREEN)
    }

    /** Przesunięta z ostatnich: proces wisi w pamięci bez usługi w tle → strażnik widzi, że nie działa. */
    @Test
    fun swipedAwayAppWithoutServiceIsStopped() {
        install(stopped = false)
        GuardPrefs.setWatched(app, listOf(pkg))
        app.getSharedPreferences("pixelwidget_guard", Context.MODE_PRIVATE).edit().putBoolean("on", true).commit()
        var ps = 4
        ProcState.testOverride = { ps }
        check(AppGuard.status(app, pkg).st == AppGuard.St.RUNNING)
        ps = 17
        val st = AppGuard.status(app, pkg)
        check(st.st == AppGuard.St.STOPPED) { "po zamknięciu: ${st.st} · ${st.why}" }
        ProcState.testOverride = null
    }

    /** Stanu nie widać: przy zgaszonym ekranie odświeżanie co 30 min (ustawione); ręcznie — zawsze. */
    @Test
    fun unknownAppIsRefreshedPeriodically() {
        idle(60 * 60_000L)                                      // telefon działa od godziny
        install(stopped = false)
        GuardPrefs.setWatched(app, listOf(pkg))
        val gp = app.getSharedPreferences("pixelwidget_guard", Context.MODE_PRIVATE)
        gp.edit().putBoolean("on", true).putInt("refreshMin", 30).putLong("ok_$pkg", System.currentTimeMillis() - 5 * 60_000L).commit()
        val st = AppGuard.status(app, pkg)
        println("nieznany stan: ${st.st} · ${st.why}")
        check(st.st == AppGuard.St.UNKNOWN)
        check(AppGuard.countsAsRunning(app, pkg, st))           // odświeżona 5 min temu → liczona jako działająca
        screen(false)
        AppGuard.check(app, "screen_off")
        check(drainStarted().isEmpty()) { "odświeżona 5 min temu — za wcześnie" }
        gp.edit().putLong("ok_$pkg", System.currentTimeMillis() - 45 * 60_000L).commit()
        check(!AppGuard.countsAsRunning(app, pkg, AppGuard.status(app, pkg)))
        AppGuard.check(app, "screen_off")
        check(drainStarted().any { it.component?.packageName == pkg || it.`package` == pkg }) { "po 45 min powinna być odświeżona" }
        idle(4_000)
        // ręcznie: zawsze uruchamia aplikacje o nieznanym stanie
        AppGuard.resetState()
        screen(true)
        AppGuard.check(app, "manual")
        check(drainStarted().any { it.component?.packageName == pkg || it.`package` == pkg })
    }

    /** Kolory ikony strażnika + podgląd widgetu (guard_widget.png). */
    @Test
    @org.robolectric.annotation.Config(qualifiers = "xxhdpi", sdk = [34])
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun guardWidgetColors() {
        val run = AppGuard.Status(AppGuard.St.RUNNING, "x")
        val dead = AppGuard.Status(AppGuard.St.STOPPED, "x")
        check(GuardWidget.state(app, null).color == GuardWidget.GREY)
        check(GuardWidget.state(app, listOf("a" to run, "b" to run)).color == GuardWidget.GREEN)
        check(GuardWidget.state(app, listOf("a" to run, "b" to dead)).color == GuardWidget.YELLOW)
        check(GuardWidget.state(app, listOf("a" to dead, "b" to dead)).color == GuardWidget.RED)
        val states = listOf(GuardWidget.state(app, listOf("a" to run, "b" to run)), GuardWidget.state(app, listOf("a" to run, pkg to dead)),
            GuardWidget.state(app, listOf("a" to dead, "b" to dead)), GuardWidget.state(app, null))
        val out = android.graphics.Bitmap.createBitmap(1300, 700, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(out)
        c.drawColor(0xFF39424E.toInt())
        for ((i, st) in states.withIndex()) {
            c.drawBitmap(GuardWidget.render(app, st, 220, 220), 40f + i * 300f, 30f, null)
            c.drawBitmap(GuardWidget.render(app, st, 280, 120), 10f + i * 320f, 300f, null)
            c.drawBitmap(GuardWidget.render(app, st, 180, 260), 60f + i * 300f, 440f, null)
        }
        java.io.File("build/previews").mkdirs()
        java.io.FileOutputStream("build/previews/guard_widget.png").use { out.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Nowy widget przejmuje ustawienia ostatnio ustawionego (lub usuniętego) widgetu tego rodzaju. */
    @Test
    fun newWidgetInheritsLastSettings() {
        val g = app.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE)
        g.edit().remove("seenWidgets").remove("seenInit").commit()
        WidgetMemory.adopt(app, 500)                          // pierwsze uruchomienie: istniejące widgety bez zmian
        check(app.getSharedPreferences(Config.widgetPrefs(500), Context.MODE_PRIVATE).all.isEmpty())
        app.getSharedPreferences(Config.widgetPrefs(501), Context.MODE_PRIVATE).edit()
            .putString("themeId", "goth_sweet").putString("layout", "v2|CLOCK:0,0,8,4").putInt("uiScale", 120).commit()
        WidgetMemory.remember(app, 501, WidgetKind.CLOCK)
        WidgetMemory.adopt(app, 502, WidgetKind.CLOCK)       // nowy widget
        val w = app.getSharedPreferences(Config.widgetPrefs(502), Context.MODE_PRIVATE)
        check(w.getString("themeId", null) == "goth_sweet") { w.all.toString() }
        check(w.getString("layout", null) == "v2|CLOCK:0,0,8,4")
        check(w.getInt("uiScale", 0) == 120)
        // widget, który już ma swoje ustawienia, nie jest nadpisywany
        app.getSharedPreferences(Config.widgetPrefs(503), Context.MODE_PRIVATE).edit().putString("themeId", "modern").commit()
        WidgetMemory.adopt(app, 503, WidgetKind.CLOCK)
        check(app.getSharedPreferences(Config.widgetPrefs(503), Context.MODE_PRIVATE).getString("themeId", null) == "modern")
    }
}
