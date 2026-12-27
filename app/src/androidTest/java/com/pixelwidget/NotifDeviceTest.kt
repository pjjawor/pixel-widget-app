package com.pixelwidget

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.os.Build
import android.service.notification.NotificationListenerService
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pixelwidget.data.device.NotificationAccess
import com.pixelwidget.data.notif.NotifHistory
import com.pixelwidget.data.notif.NotifOpts
import com.pixelwidget.data.notif.NotifRule
import com.pixelwidget.data.notif.NotifStore
import com.pixelwidget.nav.Screen
import com.pixelwidget.system.notif.NotifAlert
import com.pixelwidget.system.notif.NotifRunner
import java.util.concurrent.atomic.AtomicReference
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Reguły na prawdziwych powiadomieniach Androida (tylko wersja pełna, z włączonym dostępem — patrz tools/emulator/run.sh). */
@RunWith(AndroidJUnit4::class)
class NotifDeviceTest {
    private val app get() = Device.app
    private val nm get() = app.getSystemService(NotificationManager::class.java)
    private val hist get() = NotifHistory.get(app)

    @Before fun start() {
        assertTrue("wersja pełna", NotificationAccess.declared(app)); assertTrue("dostęp", NotificationAccess.allowed(app))
        if (NotificationAccess.instance == null) NotificationListenerService.requestRebind(NotificationAccess.component(app))
        Device.waitFor("połączenie z powiadomieniami", 40_000) { NotificationAccess.instance != null }
        nm.createNotificationChannel(NotificationChannel("test", "Test", NotificationManager.IMPORTANCE_DEFAULT))
        nm.cancelAll(); Thread.sleep(500)
        NotifRunner.includeOwn = true; NotifRunner.reset(); hist.clear()
        NotifStore.setRules(app, emptyList()); NotifStore.setReminders(app, emptyList()); NotifStore.saveOpts(app, NotifOpts(on = true))
    }
    @After fun stop() { nm.cancelAll(); NotifRunner.includeOwn = false; NotifStore.setRules(app, emptyList()); NotifStore.saveOpts(app, NotifOpts()); NotifRunner.schedule(app) }

    private fun b(title: String, text: String) = Notification.Builder(app, "test").setSmallIcon(R.drawable.ic_notification).setContentTitle(title).setContentText(text)
    /** Co jest na pasku: pytamy jako słuchacz, bo NotificationManager.activeNotifications zwraca aplikacji także jej odłożone powiadomienia. */
    private fun visible(id: Int) = NotificationAccess.instance!!.activeNotifications.any { it.packageName == app.packageName && it.id == id }
    private fun snoozed(id: Int) = NotificationAccess.instance!!.snoozedNotifications.any { it.packageName == app.packageName && it.id == id }
    private fun rows(): List<NotifHistory.Row> { NotifRunner.flush(); return hist.search() }
    private fun outcome(what: String, ms: Long = 10_000, ok: (NotifHistory.Row) -> Boolean) { Device.waitFor(what, ms) { rows().any(ok) } }

    @Test fun hidesOnlyMatching() {
        NotifStore.save(app, NotifRule("h", "Reklamy", words = "rabat", hide = true))
        nm.notify(1, b("Sklep", "Wielki RABAT").setGroup("g").build()); nm.notify(2, b("Grupa", "2 nowe").setGroup("g").setGroupSummary(true).build()); nm.notify(3, b("Bank", "Przelew").build())
        outcome("wpis o ukryciu") { it.title == "Sklep" && it.outcome == "ukryte" }; Device.waitFor("ukrycie") { !visible(1) }; Device.waitFor("usunięcie pustego nagłówka grupy") { !visible(2) }
        assertTrue("inne zostaje", visible(3)); outcome("wpis bez reguły") { it.title == "Bank" && it.rule.isEmpty() }; assertEquals("nagłówek grupy nie jest wiadomością", 2, rows().size)
        // stałego powiadomienia nie da się ukryć — ma to być widać, a nie udawać sukces
        nm.notify(4, b("Stałe", "rabat").setOngoing(true).build()); outcome("stałe") { it.title == "Stałe" && "nie da się ukryć" in it.outcome }; assertTrue(visible(4))
        Device.log("OK reguły: ukrywanie i nagłówek grupy")
    }

    @Suppress("DEPRECATION")
    @Test fun repeatsAndSeries() {
        NotifStore.save(app, NotifRule("a", person = "Ania", alert = NotifRule.OWN, burst = 60))
        fun chat(vararg t: String) = Notification.Builder(app, "test").setSmallIcon(R.drawable.ic_notification).setOnlyAlertOnce(true).setStyle(Notification.MessagingStyle("Ja").also { s -> t.forEachIndexed { i, x -> s.addMessage(x, 1000L + i, if (x == "moja") null else "Ania") } }).build()
        nm.notify(5, chat("raz")); outcome("pierwsza wiadomość") { it.text == "raz" }; Device.log("dźwięk: " + rows()[0].outcome)
        nm.notify(5, chat("raz")); Thread.sleep(1200); assertEquals("odświeżenie", 1, rows().size)
        nm.notify(5, chat("raz", "dwa")); outcome("druga wiadomość") { it.text == "dwa" && "seria" in it.outcome }
        nm.notify(5, chat("raz", "dwa", "moja")); Thread.sleep(1200); assertEquals("własna wiadomość", 2, rows().size)
        assertTrue(NotifAlert.sound(app, "")); assertTrue("zepsuty adres → domyślny dźwięk", NotifAlert.sound(app, "content://brak/1")); NotifAlert.stop()
        Device.log("OK reguły: powtórki, serie, własne wiadomości")
    }

    @Test fun repliesOnce() {
        val got = AtomicReference<String?>(null); var n = 0
        val r = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { got.set(RemoteInput.getResultsFromIntent(i)?.getCharSequence("odp")?.toString()); n++ } }
        val f = IntentFilter("com.pixelwidget.TEST_REPLY"); if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED) else app.registerReceiver(r, f)
        try {
            NotifStore.save(app, NotifRule("o", apps = listOf(app.packageName), reply = "Oddzwonię później", replyEvery = 60))
            val pi = PendingIntent.getBroadcast(app, 9, Intent("com.pixelwidget.TEST_REPLY").setPackage(app.packageName), PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0))
            val act = Notification.Action.Builder(null as Icon?, "Odpowiedz", pi).addRemoteInput(RemoteInput.Builder("odp").setLabel("Odpowiedź").build()).build()
            nm.notify(6, b("Marek", "Zadzwoń").addAction(act).build()); Device.waitFor("odpowiedź") { got.get() == "Oddzwonię później" }
            nm.notify(6, b("Marek", "Halo?").addAction(act).build()); outcome("druga bez odpowiedzi") { it.text == "Halo?" && "już odpowiedziano" in it.outcome }; Thread.sleep(800); assertEquals(1, n)
            nm.notify(7, b("Ola", "Bez przycisku").build()); outcome("brak przycisku") { it.title == "Ola" && "brak przycisku" in it.outcome }
        } finally { app.unregisterReceiver(r) }
        Device.log("OK reguły: automatyczna odpowiedź dochodzi, tylko raz")
    }

    @Test fun snoozeReturnsOnce() {
        NotifStore.save(app, NotifRule("s", words = "później", snooze = 1))
        nm.notify(8, b("Zadanie", "na później").build()); Device.waitFor("odłożenie") { snoozed(8) && !visible(8) }; val t = System.currentTimeMillis(); outcome("wpis o odłożeniu") { "odłożone" in it.outcome }
        Device.waitFor("powrót", 150_000) { visible(8) && !snoozed(8) }; val s = (System.currentTimeMillis() - t) / 1000; assertTrue("wróciło po $s s", s >= 50)
        outcome("wpis o powrocie") { "wróciło z odłożenia" in it.outcome }; Thread.sleep(2500); assertTrue("nie odkłada w kółko", visible(8)); Device.log("OK reguły: odłożone wróciło po $s s i zostało")
    }

    @Test fun remindsUntilGone() {
        NotifStore.save(app, NotifRule("p", person = "Szef", alert = NotifRule.OWN, remindMin = 1, remindMax = 3))
        nm.notify(10, b("Szef", "Raport!").build()); Device.waitFor("przypomnienie zaplanowane") { NotifStore.reminders(app).size == 1 }
        outcome("pierwsze przypomnienie", 150_000) { "przypomnienie 1 z 3" in it.outcome }; assertEquals(2, NotifStore.reminders(app).single().left)
        nm.cancel(10); Device.waitFor("koniec przypominania") { NotifStore.reminders(app).isEmpty() }; Device.log("OK reguły: przypomnienie z budzika, kończy się po przeczytaniu")
    }

    @Test fun doNotDisturbIsRespected() {
        NotifStore.save(app, NotifRule("d", person = "Nocny", alert = NotifRule.OWN, speak = "always"))
        Device.sh("cmd notification set_dnd none"); Thread.sleep(1500)
        try {
            if (nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL) { Device.log("pominięto „Nie przeszkadzać” (ten Android nie ma polecenia)"); return }
            nm.notify(11, b("Nocny", "Śpisz?").build()); outcome("cisza") { it.title == "Nocny" }
            rows().first { it.title == "Nocny" }.let { assertTrue(it.outcome, "bez dźwięku (Nie przeszkadzać)" in it.outcome && "nie przeczytane" in it.outcome) }; Device.log("OK reguły: „Nie przeszkadzać” wycisza")
        } finally { Device.sh("cmd notification set_dnd off") }
    }

    /** Cała droga jak u użytkownika: powiadomienie → historia → „Utwórz regułę” → zapis → działa. */
    @Test fun ruleFromHistory() {
        nm.notify(12, b("Kurier", "Paczka czeka").build()); outcome("historia") { it.title == "Kurier" }
        Device.start(Screen.NOTIF_RULES.intent(app).putExtra("tab", 1)); Device.shot("reguly_historia"); assertTrue(Device.seen("Paczka czeka"))
        Device.tap("Paczka czeka"); Device.waitFor("szczegóły") { Device.seen("Utwórz regułę") }; Device.shot("reguly_szczegoly"); Device.tap("Utwórz regułę")
        Device.waitFor("edytor") { Device.seen("Nowa reguła") }; Device.waitFor("podgląd") { Device.seen("Pasuje do") || run { Device.ui.swipe(300, 1400, 300, 700, 20); false } }; Device.shot("reguly_edytor")
        repeat(8) { if (!Device.seen("Zapisz")) { Device.ui.swipe(300, 1500, 300, 500, 20); Thread.sleep(400) } }
        Device.tap("Zapisz"); Device.waitFor("zapis") { NotifStore.rules(app).size == 1 }; Thread.sleep(500); Device.shot("reguly_lista"); assertEquals(listOf(app.packageName), NotifStore.rules(app)[0].apps)
        nm.notify(12, b("Kurier", "Paczka odebrana").build()); outcome("reguła działa") { it.text == "Paczka odebrana" && it.rule.isNotEmpty() }
        NotifStore.saveOpts(app, NotifStore.opts(app).copy(on = false)); val n = rows().size; nm.notify(13, b("Po wyłączeniu", "x").build()); Thread.sleep(1500); assertEquals("wyłączony moduł nic nie zapisuje", n, rows().size); assertFalse(rows().any { it.title == "Po wyłączeniu" })
        Device.log("OK reguły: od powiadomienia w historii do działającej reguły")
    }
}
