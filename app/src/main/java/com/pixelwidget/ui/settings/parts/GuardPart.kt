package com.pixelwidget.ui.settings.parts

import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.pixelwidget.data.device.NotificationAccess
import com.pixelwidget.data.device.PhoneStats
import com.pixelwidget.data.device.ProcState
import com.pixelwidget.system.AppGuard
import com.pixelwidget.system.Diagnostics
import com.pixelwidget.widget.GuardWidget

/** Strażnik aplikacji. */
class GuardPart(host: SettingsHost) : SettingsPart(host) {
    private companion object {
        /** rozwinięte „Zaawansowane” strażnika (pamiętane przy przebudowie ekranu) */
        var guardAdvOpen = false
    }

    fun guardSection(root: LinearLayout) {
        root.addView(header("Strażnik aplikacji"))
        root.addView(note("Pilnuje, żeby wybrane aplikacje (np. Sync, aplikacja zegarka OnePlus) działały w tle. Gdy system je ubije albo po restarcie telefonu, uruchamia je ponownie."))
        val body = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        fun refresh() {
            body.removeAllViews()
            guardBody(body) { refresh() }
        }
        root.addView(switchRow("Pilnuj wybranych aplikacji", AppGuard.enabled(a)) { AppGuard.setEnabled(a, it); refresh() })
        root.addView(body)
        refresh()
    }

    private fun guardBody(root: LinearLayout, again: () -> Unit) {
        val on = AppGuard.enabled(a)
        fun sub(t: String) = TextView(a).apply { text = t; textSize = 15f; setTextColor(Color.WHITE); setPadding(0, dp(16), 0, dp(4)) }
        fun open(vararg intents: Intent) { for (i in intents) try { a.startActivity(i); return } catch (_: Throwable) {} }

        // --- gotowość: co jeszcze blokuje działanie ---
        val miuiBg = AppGuard.miuiAllowed(a, AppGuard.MIUI_BG_START)
        val miuiLock = AppGuard.miuiAllowed(a, AppGuard.MIUI_LOCKSCREEN)
        class Perm(val ok: Boolean?, val title: String, val why: String, val action: () -> Unit)
        val perms = ArrayList<Perm>()
        perms += Perm(AppGuard.canStartFromBackground(a), "Wyświetlanie nad innymi aplikacjami", "bez tego Android nie pozwala uruchamiać aplikacji z tła") {
            open(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:" + a.packageName)))
        }
        if (AppGuard.isXiaomi()) {
            perms += Perm(miuiBg, "Xiaomi: Wyświetlanie wyskakujących okien w tle", "Xiaomi blokuje bez tego każde uruchomienie z tła (po cichu)") { open(*AppGuard.miuiPermissionIntents(a).toTypedArray()) }
            perms += Perm(miuiLock, "Xiaomi: Wyświetlanie na ekranie blokady", "potrzebne, żeby uruchamiać przy zgaszonym ekranie") { open(*AppGuard.miuiPermissionIntents(a).toTypedArray()) }
            perms += Perm(null, "Xiaomi: Autostart dla Pixel Widget", "żeby strażnik sam wstawał po restarcie i nie był ubijany") { open(*AppGuard.miuiAutostartIntents().toTypedArray()) }
        }
        perms += Perm(PhoneStats.usageAllowed(a), "Dostęp do danych o użyciu", "wykrywa ubite aplikacje i sprawdza, czy uruchomienie się udało") {
            open(Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }
        if (NotificationAccess.declared(a)) perms += Perm(NotificationAccess.allowed(a), "Dostęp do powiadomień", "najszybciej zauważa ubicie (znika stałe powiadomienie)") {
            open(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        val missing = perms.count { it.ok == false }
        root.addView(TextView(a).apply {
            text = when {
                !on -> "Strażnik wyłączony"
                missing == 0 -> "✓ Gotowe — strażnik pilnuje aplikacji"
                else -> "⚠ Brakuje uprawnień: $missing — bez nich uruchamianie w tle może nie działać"
            }
            textSize = 14.5f
            setTextColor(Color.parseColor(if (!on) "#B8A9CC" else if (missing == 0) "#6EE7A0" else "#FFD36E"))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply { setColor(Color.parseColor("#2A2140")); cornerRadius = dp(12).toFloat() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        // --- jak strażnik widzi aplikacje ---
        val list0 = AppGuard.watched(a)
        if (list0.isNotEmpty()) {
            val ps = ProcState.state(a, list0[0])
            root.addView(note(if (ps != null) "Wykrywanie: stan procesu z systemu (pewne)."
                else "Wykrywanie: ten telefon nie udostępnia stanu procesów (${ProcState.method}). Strażnik wykryje wymuszone zatrzymanie i restart telefonu, a pozostałe aplikacje odświeża co ${AppGuard.refreshMin(a)} min przy zgaszonym ekranie."))
        }

        // --- pilnowane aplikacje ---
        val list = AppGuard.watched(a)
        root.addView(sub(if (list.isEmpty()) "Nie wybrano jeszcze aplikacji" else "Pilnowane aplikacje"))
        for (pkg in list) {
            val st = AppGuard.status(a, pkg)
            val row = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), dp(8), dp(6), dp(8))
                background = GradientDrawable().apply { setColor(Color.parseColor("#2A2140")); cornerRadius = dp(12).toFloat() }
            }
            val icon = ImageView(a).apply { try { setImageDrawable(a.packageManager.getApplicationIcon(pkg)) } catch (_: Throwable) {} }
            row.addView(icon, LinearLayout.LayoutParams(dp(36), dp(36)))
            val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, 0, 0) }
            col.addView(TextView(a).apply { text = AppGuard.label(a, pkg); textSize = 15f; setTextColor(Color.WHITE) })
            val (word, c) = when (st.st) {
                AppGuard.St.RUNNING -> "Działa" to "#6EE7A0"
                AppGuard.St.STOPPED -> "Nie działa" to "#FF7A8A"
                AppGuard.St.UNKNOWN -> "Nie wiadomo" to "#FFD36E"
            }
            col.addView(TextView(a).apply { text = "● $word · ${st.why}"; textSize = 12.5f; setTextColor(Color.parseColor(c)) })
            row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(TextView(a).apply {
                text = "▶"; textSize = 18f; setTextColor(Color.parseColor("#FF8FB8")); setPadding(dp(10), dp(6), dp(10), dp(6))
                contentDescription = "Uruchom"
                setOnClickListener { AppGuard.launch(a, listOf(pkg), back = false) }
            })
            row.addView(TextView(a).apply {
                text = "✕"; textSize = 18f; setTextColor(Color.parseColor("#B8A9CC")); setPadding(dp(10), dp(6), dp(10), dp(6))
                contentDescription = "Przestań pilnować"
                setOnClickListener { AppGuard.setWatched(a, AppGuard.watched(a) - pkg); again() }
            })
            root.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        }
        root.addView(button("Dodaj aplikację…") {
            val apps = AppGuard.launcherApps(a).filter { it.first !in AppGuard.watched(a) }
            val names = apps.map { (if (AppGuard.suggested(it.first, it.second)) "★ " else "") + it.second }.toTypedArray()
            AlertDialog.Builder(a).setTitle("Którą aplikację pilnować?").setItems(names) { _, i ->
                AppGuard.setWatched(a, AppGuard.watched(a) + apps[i].first); again()
            }.setNegativeButton("Anuluj", null).show()
        })
        if (list.isNotEmpty()) root.addView(button("Sprawdź teraz i uruchom, co nie działa") {
            if (!on) { toast("Najpierw włącz strażnika."); return@button }
            val dead = AppGuard.check(a, "manual")
            toast(if (dead.isEmpty()) "Wszystko działa ♥" else "Uruchamiam: " + dead.joinToString(", ") { AppGuard.label(a, it) })
            root.postDelayed({ again() }, 4000)
        })

        // --- moduły Pixel Widget: własne usługi aplikacji (w tle, sprawdzane razem z aplikacjami) ---
        root.addView(sub("Moduły Pixel Widget"))
        root.addView(switchRow("Pilnuj też modułów aplikacji (naprawiaj same)", AppGuard.modulesOn(a)) { AppGuard.setModulesOn(a, it) })
        val modBox = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        root.addView(modBox)
        modBox.addView(note("Sprawdzam…"))
        Thread {
            val mods = try { AppGuard.modules(a) } catch (_: Throwable) { emptyList() }
            a.runOnUiThread {
                modBox.removeAllViews()
                for (m in mods) {
                    val row = LinearLayout(a).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), dp(8), dp(6), dp(8))
                        background = GradientDrawable().apply { setColor(Color.parseColor("#2A2140")); cornerRadius = dp(12).toFloat() }
                    }
                    val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
                    col.addView(TextView(a).apply { text = m.name; textSize = 15f; setTextColor(Color.WHITE) })
                    val (word, c) = when (m.ok) { true -> "Działa" to "#6EE7A0"; false -> "Nie działa" to "#FF7A8A"; null -> "—" to "#B8A9CC" }
                    col.addView(TextView(a).apply { text = (if (m.ok != null) "● $word · " else "") + m.why; textSize = 12.5f; setTextColor(Color.parseColor(c)) })
                    row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    if (m.ok == false && m.fix != null) row.addView(TextView(a).apply {
                        text = "↻"; textSize = 20f; setTextColor(Color.parseColor("#FF8FB8")); setPadding(dp(12), dp(6), dp(12), dp(6))
                        contentDescription = "Napraw"
                        setOnClickListener { Thread { try { m.fix.invoke(a.applicationContext) } catch (_: Throwable) {}; a.runOnUiThread { root.postDelayed({ again() }, 1500) } }.start() }
                    })
                    modBox.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
                }
            }
        }.start()

        // --- zachowanie ---
        root.addView(sub("Kiedy uruchamiać"))
        val modes = listOf("auto" to "Sam, przy zgaszonym ekranie", "notify" to "Tylko powiadomienie z przyciskiem „Uruchom”")
        root.addView(button("Tryb: " + modes.first { it.first == AppGuard.mode(a) }.second) {
            AlertDialog.Builder(a).setTitle("Co robić, gdy aplikacja nie działa").setItems(modes.map { it.second }.toTypedArray()) { _, i -> AppGuard.setMode(a, modes[i].first); again() }.show()
        })
        root.addView(switchRow("Zamknięta przez pomyłkę? Na ekranie głównym uruchom od razu", AppGuard.homeNow(a)) { AppGuard.setHomeNow(a, it) })
        root.addView(note("Gdy przesuniesz Sync albo aplikację zegarka z ostatnich aplikacji i wrócisz na ekran główny, strażnik zauważy to w ciągu minuty, uruchomi ją i wróci na ekran główny (mignie na chwilę). W innej aplikacji nic nie przerywa — uruchomi przy zgaszeniu ekranu."))
        // rzadziej zmieniane — schowane pod „Zaawansowane”
        val adv = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; visibility = if (guardAdvOpen) View.VISIBLE else View.GONE }
        root.addView(ui.link((if (guardAdvOpen) "▴" else "▾") + " Zaawansowane") { guardAdvOpen = !guardAdvOpen; again() }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
        root.addView(adv)
        adv.addView(switchRow("Jeśli w tle się nie uda — uruchom po odblokowaniu", AppGuard.unlockFallback(a)) { AppGuard.setUnlockFallback(a, it) })
        adv.addView(switchRow("Gdy stanu nie widać — odświeżaj przy zgaszonym ekranie", AppGuard.refreshUnknown(a)) { AppGuard.setRefreshUnknown(a, it) })
        adv.addView(switchRow("Odświeżaj zawsze, nawet gdy system mówi, że działa", AppGuard.refreshAlways(a)) { AppGuard.setRefreshAlways(a, it) })
        adv.addView(note("Na Xiaomi aplikacja potrafi wyglądać na działającą (usługa w tle), a mimo to nie synchronizować. Ta opcja co jakiś czas uruchamia ją ponownie przy zgaszonym ekranie — niewidocznie, wraca na ekran główny."))
        val periods = listOf(10, 15, 30, 60)
        adv.addView(button("Odświeżaj co ${AppGuard.refreshMin(a)} min") {
            AlertDialog.Builder(a).setTitle("Jak często odświeżać aplikacje o nieznanym stanie")
                .setItems(periods.map { "co $it min" }.toTypedArray()) { _, i -> AppGuard.setRefreshMin(a, periods[i]); again() }.show()
        })
        adv.addView(note("Strażnik nie przerywa używania telefonu: uruchamia przy zgaszonym ekranie (także po restarcie — przy pierwszym zgaszeniu). " +
            "Jeśli system to zablokuje, zrobi to zaraz po odblokowaniu: aplikacja mignie na ułamek sekundy i wrócisz tam, gdzie byłeś."))

        // --- uprawnienia ---
        root.addView(sub("Uprawnienia"))
        for (pm in perms) {
            val mark = when (pm.ok) { true -> "✓"; false -> "✗"; null -> "›" }
            root.addView(button("$mark  ${pm.title}") { pm.action() })
            root.addView(note(pm.why).apply { setPadding(dp(4), 0, 0, dp(4)) })
        }
        root.addView(note("Dla każdej pilnowanej aplikacji ustaw też w systemie: Autostart — włączony, Bateria — „Bez ograniczeń”. Wtedy rzadziej będzie w ogóle ubijana."))
        for (pkg in list) root.addView(button("Ustawienia systemowe: " + AppGuard.label(a, pkg)) {
            open(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$pkg")))
        })

        // --- widget na ekranie głównym ---
        root.addView(sub("Ikona na ekranie głównym"))
        root.addView(note("Widget „Strażnik aplikacji”: zielony — wszystko działa, żółty — część nie działa, czerwony — nic nie działa. Dotknięcie uruchamia to, co nie działa."))
        root.addView(button("Dodaj widget strażnika na ekran główny") {
            val mgr = android.appwidget.AppWidgetManager.getInstance(a)
            val cn = android.content.ComponentName(a, GuardWidget.PROVIDER)
            val ok = try { Build.VERSION.SDK_INT >= 26 && mgr.isRequestPinAppWidgetSupported && mgr.requestPinAppWidget(cn, null, null) } catch (_: Throwable) { false }
            if (!ok) toast("Dodaj ręcznie: przytrzymaj ekran główny → Widgety → Pixel Widget → „Strażnik aplikacji”.")
        })

        // --- raport ---
        root.addView(button("Raport diagnostyczny (kopiuj)") {
            val r = Diagnostics.report(a)
            Diagnostics.copy(a, r)
            AlertDialog.Builder(a).setTitle("Raport skopiowany do schowka")
                .setMessage(r.take(3500) + if (r.length > 3500) "\n…" else "")
                .setPositiveButton("OK", null).show()
        })

        // --- dziennik ---
        val log = AppGuard.log(a)
        if (log.isNotEmpty()) {
            root.addView(sub("Dziennik strażnika"))
            root.addView(note(log.take(20).joinToString("\n")).apply { setTextIsSelectable(true) })
            root.addView(button("Wyczyść dziennik") { AppGuard.clearLog(a); again() })
        }
    }
}
