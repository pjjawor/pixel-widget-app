package com.pixelwidget.ui.settings.parts

import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import com.pixelwidget.data.device.NotificationAccess
import com.pixelwidget.data.device.PhoneStats
import com.pixelwidget.data.device.ProcState
import com.pixelwidget.system.AppGuard
import com.pixelwidget.system.Diagnostics
import com.pixelwidget.system.GuardLog
import com.pixelwidget.system.GuardModules
import com.pixelwidget.system.GuardPrefs
import com.pixelwidget.system.Xiaomi
import com.pixelwidget.ui.kit.Ui
import com.pixelwidget.widget.GuardWidget

/** Strażnik aplikacji. */
class GuardPart(host: SettingsHost) : SettingsPart(host) {
    private companion object {
        /** rozwinięte „Zaawansowane” strażnika (pamiętane przy przebudowie ekranu) */
        var advancedOpen = false
        val OK = Color.parseColor("#6EE7A0")
        val BAD = Color.parseColor("#FF7A8A")
        val WARN = Color.parseColor("#FFD36E")
        val MODES = listOf("auto" to "Sam, przy zgaszonym ekranie", "notify" to "Tylko powiadomienie z przyciskiem „Uruchom”")
        val PERIODS = listOf(10, 15, 30, 60).map { "$it" to "$it min" }
    }

    private lateinit var body: LinearLayout

    fun guardSection(root: LinearLayout) {
        root.addView(header("Strażnik aplikacji"))
        root.addView(note("Pilnuje, żeby wybrane aplikacje (np. Sync, aplikacja zegarka OnePlus) działały w tle. Gdy system je ubije albo po restarcie telefonu, uruchamia je ponownie."))
        body = ui.vbox()
        root.addView(switchRow("Pilnuj wybranych aplikacji", AppGuard.enabled(a)) { AppGuard.setEnabled(a, it); refresh() })
        root.addView(body)
        refresh()
    }

    private fun refresh() {
        body.removeAllViews()
        val permissions = permissions()
        readiness(permissions.count { it.ok == false })
        watchedApps()
        ownModules()
        behaviour()
        permissionList(permissions)
        homeWidget()
        report()
        log()
    }

    private fun add(v: View, top: Int = 0) = body.addView(v, if (top > 0) ui.lp(top) else v.layoutParams ?: ui.lp())
    private fun sub(t: String) = add(ui.text(t, 15f).apply { setPadding(0, dp(16), 0, dp(4)) })
    /** Otwiera pierwszy ekran systemu, który istnieje na tym telefonie. */
    private fun open(intents: List<Intent>) { for (i in intents) try { a.startActivity(i); return } catch (_: Throwable) {} }

    /** Wiersz stanu: nazwa, kolorowy opis i przyciski po prawej. */
    private fun statusRow(title: String, sub: String, color: Int, icon: View? = null, vararg actions: View) = ui.hbox().apply {
        background = ui.rounded(Ui.CARD, 12); setPadding(dp(10), dp(6), dp(4), dp(6))
        if (icon != null) addView(icon, LinearLayout.LayoutParams(dp(36), dp(36)))
        addView(ui.vbox().apply { setPadding(dp(if (icon != null) 10 else 2), 0, 0, 0); addView(ui.text(title, 15f)); addView(ui.text(sub, 12.5f, color)) }, ui.weight())
        actions.forEach { addView(it) }
    }

    // ---------- gotowość ----------

    private class Permission(val ok: Boolean?, val title: String, val why: String, val screens: List<Intent>)

    private fun permissions(): List<Permission> = buildList {
        add(Permission(AppGuard.canStartFromBackground(a), "Wyświetlanie nad innymi aplikacjami", "bez tego Android nie pozwala uruchamiać aplikacji z tła",
            listOf(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + a.packageName)))))
        if (Xiaomi.isXiaomi()) {
            val screens = Xiaomi.miuiPermissionIntents(a)
            add(Permission(Xiaomi.miuiAllowed(a, Xiaomi.MIUI_BG_START), "Xiaomi: Wyświetlanie wyskakujących okien w tle", "Xiaomi blokuje bez tego każde uruchomienie z tła (po cichu)", screens))
            add(Permission(Xiaomi.miuiAllowed(a, Xiaomi.MIUI_LOCKSCREEN), "Xiaomi: Wyświetlanie na ekranie blokady", "potrzebne, żeby uruchamiać przy zgaszonym ekranie", screens))
            add(Permission(null, "Xiaomi: Autostart dla Pixel Widget", "żeby strażnik sam wstawał po restarcie i nie był ubijany", Xiaomi.miuiAutostartIntents()))
        }
        add(Permission(PhoneStats.usageAllowed(a), "Dostęp do danych o użyciu", "wykrywa ubite aplikacje i sprawdza, czy uruchomienie się udało", listOf(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))))
        if (NotificationAccess.declared(a)) add(Permission(NotificationAccess.allowed(a), "Dostęp do powiadomień", "najszybciej zauważa ubicie (znika stałe powiadomienie)",
            listOf(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))))
    }

    private fun readiness(missing: Int) {
        val (text, color) = when {
            !AppGuard.enabled(a) -> "Strażnik wyłączony" to Ui.DIM
            missing == 0 -> "✓ Gotowe — strażnik pilnuje aplikacji" to OK
            else -> "⚠ Brakuje uprawnień: $missing — bez nich uruchamianie w tle może nie działać" to WARN
        }
        add(ui.text(text, 14.5f, color).apply { background = ui.rounded(Ui.CARD, 12); setPadding(dp(12), dp(10), dp(12), dp(10)) }, 8)
        val first = GuardPrefs.watched(a).firstOrNull() ?: return
        add(note(if (ProcState.state(a, first) != null) "Wykrywanie: stan procesu z systemu (pewne)."
            else "Wykrywanie: ten telefon nie udostępnia stanu procesów (${ProcState.method}). Strażnik wykryje wymuszone zatrzymanie i restart telefonu, a pozostałe aplikacje odświeża co ${GuardPrefs.refreshMin(a)} min przy zgaszonym ekranie."))
    }

    private fun permissionList(list: List<Permission>) {
        sub("Uprawnienia")
        for (p in list) {
            val mark = when (p.ok) { true -> "✓"; false -> "✗"; null -> "›" }
            add(button("$mark  ${p.title}") { open(p.screens) })
            add(note(p.why).apply { setPadding(dp(4), 0, 0, dp(4)) })
        }
        add(note("Dla każdej pilnowanej aplikacji ustaw też w systemie: Autostart — włączony, Bateria — „Bez ograniczeń”. Wtedy rzadziej będzie w ogóle ubijana."))
        for (pkg in GuardPrefs.watched(a)) add(button("Ustawienia systemowe: " + AppGuard.label(a, pkg)) { open(listOf(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))) })
    }

    // ---------- pilnowane aplikacje i moduły ----------

    private fun watchedApps() {
        val list = GuardPrefs.watched(a)
        sub(if (list.isEmpty()) "Nie wybrano jeszcze aplikacji" else "Pilnowane aplikacje")
        for (pkg in list) {
            val st = AppGuard.status(a, pkg)
            val (word, color) = when (st.st) {
                AppGuard.St.RUNNING -> "Działa" to OK
                AppGuard.St.STOPPED -> "Nie działa" to BAD
                AppGuard.St.UNKNOWN -> "Nie wiadomo" to WARN
            }
            add(statusRow(
                AppGuard.label(a, pkg), "● $word · ${st.why}", color,
                ImageView(a).apply { try { setImageDrawable(a.packageManager.getApplicationIcon(pkg)) } catch (_: Throwable) {} },
                ui.link("▶") { AppGuard.launch(a, listOf(pkg), back = false) }.apply { textSize = 18f; contentDescription = "Uruchom" },
                ui.link("✕", Ui.DIM) { GuardPrefs.setWatched(a, GuardPrefs.watched(a) - pkg); refresh() }.apply { textSize = 18f; contentDescription = "Przestań pilnować" },
            ), 6)
        }
        add(button("Dodaj aplikację…") { pickApp() })
        if (list.isNotEmpty()) add(button("Sprawdź teraz i uruchom, co nie działa") { checkNow() })
    }

    private fun pickApp() {
        val apps = AppGuard.launcherApps(a).filter { it.first !in GuardPrefs.watched(a) }
        val names = apps.map { (if (AppGuard.suggested(it.first, it.second)) "★ " else "") + it.second }.toTypedArray()
        AlertDialog.Builder(a).setTitle("Którą aplikację pilnować?")
            .setItems(names) { _, i -> GuardPrefs.setWatched(a, GuardPrefs.watched(a) + apps[i].first); refresh() }
            .setNegativeButton("Anuluj", null).show()
    }

    private fun checkNow() {
        if (!AppGuard.enabled(a)) { toast("Najpierw włącz strażnika."); return }
        val dead = AppGuard.check(a, "manual")
        toast(if (dead.isEmpty()) "Wszystko działa ♥" else "Uruchamiam: " + dead.joinToString(", ") { AppGuard.label(a, it) })
        body.postDelayed({ refresh() }, 4000)
    }

    /** Własne usługi aplikacji (w tle, sprawdzane razem z pilnowanymi aplikacjami). */
    private fun ownModules() {
        sub("Moduły Pixel Widget")
        add(switchRow("Pilnuj też modułów aplikacji (naprawiaj same)", GuardPrefs.modulesOn(a)) { GuardPrefs.setModulesOn(a, it) })
        val box = ui.vbox().apply { addView(note("Sprawdzam…")) }
        add(box)
        Thread {
            val modules = try { GuardModules.modules(a) } catch (_: Throwable) { emptyList() }
            a.runOnUiThread { box.removeAllViews(); modules.forEach { box.addView(moduleRow(it), ui.lp(6)) } }
        }.start()
    }

    private fun moduleRow(m: GuardModules.Module): View {
        val (state, color) = when (m.ok) { true -> "● Działa · " to OK; false -> "● Nie działa · " to BAD; null -> "" to Ui.DIM }
        val fix = m.fix.takeIf { m.ok == false } ?: return statusRow(m.name, state + m.why, color)
        return statusRow(m.name, state + m.why, color, null, ui.link("↻") {
            Thread { try { fix(a.applicationContext) } catch (_: Throwable) {}; a.runOnUiThread { body.postDelayed({ refresh() }, 1500) } }.start()
        }.apply { textSize = 20f; contentDescription = "Napraw" })
    }

    // ---------- zachowanie ----------

    private fun behaviour() {
        sub("Kiedy uruchamiać")
        add(choice("Tryb", MODES, GuardPrefs.mode(a), "Co robić, gdy aplikacja nie działa") { GuardPrefs.setMode(a, it); refresh() })
        add(switchRow("Zamknięta przez pomyłkę? Na ekranie głównym uruchom od razu", GuardPrefs.homeNow(a)) { GuardPrefs.setHomeNow(a, it) })
        add(note("Gdy przesuniesz Sync albo aplikację zegarka z ostatnich aplikacji i wrócisz na ekran główny, strażnik zauważy to w ciągu minuty, uruchomi ją i wróci na ekran główny (mignie na chwilę). W innej aplikacji nic nie przerywa — uruchomi przy zgaszeniu ekranu."))
        // rzadziej zmieniane — schowane pod „Zaawansowane”
        add(ui.link((if (advancedOpen) "▴" else "▾") + " Zaawansowane") { advancedOpen = !advancedOpen; refresh() }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
        if (!advancedOpen) return
        add(switchRow("Jeśli w tle się nie uda — uruchom po odblokowaniu", GuardPrefs.unlockFallback(a)) { GuardPrefs.setUnlockFallback(a, it) })
        add(switchRow("Gdy stanu nie widać — odświeżaj przy zgaszonym ekranie", GuardPrefs.refreshUnknown(a)) { GuardPrefs.setRefreshUnknown(a, it) })
        add(switchRow("Odświeżaj zawsze, nawet gdy system mówi, że działa", GuardPrefs.refreshAlways(a)) { GuardPrefs.setRefreshAlways(a, it) })
        add(note("Na Xiaomi aplikacja potrafi wyglądać na działającą (usługa w tle), a mimo to nie synchronizować. Ta opcja co jakiś czas uruchamia ją ponownie przy zgaszonym ekranie — niewidocznie, wraca na ekran główny."))
        add(choice("Odświeżaj co", PERIODS, "${GuardPrefs.refreshMin(a)}", "Jak często odświeżać aplikacje o nieznanym stanie") { GuardPrefs.setRefreshMin(a, it.toInt()); refresh() })
        add(note("Strażnik nie przerywa używania telefonu: uruchamia przy zgaszonym ekranie (także po restarcie — przy pierwszym zgaszeniu). " +
            "Jeśli system to zablokuje, zrobi to zaraz po odblokowaniu: aplikacja mignie na ułamek sekundy i wrócisz tam, gdzie byłeś."))
    }

    // ---------- widget, raport, dziennik ----------

    private fun homeWidget() {
        sub("Ikona na ekranie głównym")
        add(note("Widget „Strażnik aplikacji”: zielony — wszystko działa, żółty — część nie działa, czerwony — nic nie działa. Dotknięcie uruchamia to, co nie działa."))
        add(button("Dodaj widget strażnika na ekran główny") {
            val widgets = AppWidgetManager.getInstance(a)
            val ok = try { widgets.isRequestPinAppWidgetSupported && widgets.requestPinAppWidget(ComponentName(a, GuardWidget.PROVIDER), null, null) } catch (_: Throwable) { false }
            if (!ok) toast("Dodaj ręcznie: przytrzymaj ekran główny → Widgety → Pixel Widget → „Strażnik aplikacji”.")
        })
    }

    private fun report() = add(button("Raport diagnostyczny (kopiuj)") {
        val r = Diagnostics.report(a)
        Diagnostics.copy(a, r)
        AlertDialog.Builder(a).setTitle("Raport skopiowany do schowka").setMessage(r.take(3500) + if (r.length > 3500) "\n…" else "").setPositiveButton("OK", null).show()
    })

    private fun log() {
        val lines = GuardLog.log(a)
        if (lines.isEmpty()) return
        sub("Dziennik strażnika")
        add(note(lines.take(20).joinToString("\n")).apply { setTextIsSelectable(true) })
        add(button("Wyczyść dziennik") { GuardLog.clearLog(a); refresh() })
    }
}
