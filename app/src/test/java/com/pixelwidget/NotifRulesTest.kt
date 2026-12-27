package com.pixelwidget

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Icon
import android.os.Process
import android.provider.Settings
import android.service.notification.StatusBarNotification
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import com.pixelwidget.data.device.NotificationAccess
import com.pixelwidget.data.notif.NotifEvent
import com.pixelwidget.data.notif.NotifHistory
import com.pixelwidget.data.notif.NotifOpts
import com.pixelwidget.data.notif.NotifRule
import com.pixelwidget.data.notif.NotifStore
import com.pixelwidget.system.SyncStore
import com.pixelwidget.system.notif.NotifParser
import com.pixelwidget.system.notif.NotifRunner
import com.pixelwidget.ui.kit.Ui
import com.pixelwidget.ui.notif.NotifActivity
import java.io.File
import java.io.FileOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** Reguły powiadomień w aplikacji: zapis, historia, odczyt powiadomień Androida, przypomnienia, ekrany. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@org.robolectric.annotation.Config(sdk = [34], qualifiers = "pl-w360dp-h780dp-xxhdpi")
class NotifRulesTest {
    private val app: Context get() = RuntimeEnvironment.getApplication()
    private val wa = "com.whatsapp"

    @Before fun fresh() { NotifHistory.reset(); NotifRunner.reset() }
    @After fun close() { NotifRunner.flush(); NotifHistory.reset(); NotificationAccess.instance = null }

    // ---------- zapis ----------

    @Test fun rulesSurviveSaving() {
        val r = NotifRule("a1", "Moja „reguła”", false, listOf(wa, "b"), "Ania, Żółć", "x\"y", "z", 5, 1320, 420, NotifRule.OWN, "content://s/1", "double", 30, true, 15, 10, 7, "Oddzwonię\nzaraz", 90, "always")
        assertEquals(listOf(r), NotifRule.list(NotifRule.json(listOf(r))))
        assertTrue(NotifRule.list("zepsute").isEmpty()); assertTrue(NotifRule.list(null).isEmpty())
        val old = NotifRule.list("""[{"id":"q","person":"Ania","alert":"nieznane","from":9999}]""").single(); assertEquals(NotifRule.KEEP, old.alert); assertEquals(NotifRule().burst, old.burst); assertTrue(old.on)

        NotifStore.save(app, NotifRule("a")); NotifStore.save(app, NotifRule("b")); NotifStore.save(app, NotifRule("c")); fun ids() = NotifStore.rules(app).joinToString("") { it.id }
        assertEquals("nowa na górze", "cba", ids()); NotifStore.move(app, "a", -1); assertEquals("cab", ids()); NotifStore.move(app, "c", -1); assertEquals("cab", ids())
        NotifStore.save(app, NotifRule("a", name = "zmiana")); assertEquals("cab", ids()); assertEquals("zmiana", NotifStore.rule(app, "a")!!.name); NotifStore.delete(app, "c"); assertEquals("ab", ids())
        val o = NotifOpts(true, false, 3, setOf(wa), "u", "long", 5, setOf("x")); NotifStore.saveOpts(app, o); assertEquals(o, NotifStore.opts(app))
    }

    @Test fun backupHasRulesButNotHistory() {
        NotifStore.save(app, NotifRule("a", person = "Ania")); NotifStore.saveOpts(app, NotifOpts(on = true)); NotifHistory.get(app).add(NotifEvent("k", wa, "WhatsApp", "Tajny tytuł", "kod 123456"), "", "", 7)
        NotifStore.setReminders(app, listOf(NotifStore.Reminder("k", "a", 5, 1)))
        val j = SyncStore.export(app).toString(); assertTrue(j.contains("Ania")); assertFalse(j.contains("123456")); assertFalse(j.contains("reminders"))
        assertTrue("historia poza kopią Androida", File(app.noBackupFilesDir, "notif_history.db").exists())
    }

    @Test fun snoozeAndReplyMemory() {
        NotifStore.snoozed(app, "k", 100_000, 0); assertFalse("jeszcze odłożone", NotifStore.takeSnoozed(app, "k", 50_000)); assertTrue(NotifStore.takeSnoozed(app, "k", 100_100)); assertFalse("tylko raz", NotifStore.takeSnoozed(app, "k", 100_200))
        NotifStore.replied(app, "wa|ania", 7); assertEquals(7L, NotifStore.lastReply(app, "wa|ania")); assertEquals(0L, NotifStore.lastReply(app, "inna"))
    }

    // ---------- historia ----------

    @Test fun historySearchAndLimits() {
        val h = NotifHistory.get(app); val now = System.currentTimeMillis()
        fun add(t: String, b: String, pkg: String = wa, ago: Long = 0) = h.add(NotifEvent("k$t", pkg, pkg.substringAfterLast('.'), t, b, at = now - ago), "", "", 7)
        add("Ania", "Zażółć gęślą jaźń", ago = 3000); add("Marek", "rabat 100% dziś", "com.allegro", 2000); val id = add("Ola", "plik_1.txt", ago = 1000)
        assertEquals(listOf("Ola", "Marek", "Ania"), h.search().map { it.title })
        assertEquals("Ania", h.search("GESLA zazolc").single().title); assertEquals("Marek", h.search("100%").single().title); assertEquals("Ola", h.search("k_1").single().title); assertTrue(h.search("' OR 1=1 --").isEmpty())
        assertEquals(2, h.search(pkg = wa).size); assertEquals(wa, h.apps().first().first)
        h.append(id, "raz"); h.append(id, "dwa"); assertEquals("raz · dwa", h.search("ola").single().outcome)
        assertTrue(h.has("kOla", now - 1000)); assertFalse(h.has("kOla", now))
        add("Stare", "x", ago = 8 * 86_400_000L); h.prune(7); assertEquals(3, h.count()); h.prune(7, max = 1); assertEquals("Ola", h.search().single().title); h.clear(); assertEquals(0, h.count())
    }

    // ---------- odczyt powiadomień ----------

    private fun channel() = app.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("c", "Test", NotificationManager.IMPORTANCE_DEFAULT))
    private fun builder() = Notification.Builder(app, "c").setSmallIcon(R.drawable.ic_notification)
    @Suppress("DEPRECATION")
    private fun sbn(n: Notification, id: Int = 1, pkg: String = wa) = StatusBarNotification(pkg, pkg, id, null, 10_001, 1, 0, n, Process.myUserHandle(), System.currentTimeMillis())
    private fun person(n: String, key: String? = null) = Person.Builder().setName(n).setKey(key).build()
    private val me = person("Ty", "ja")
    private fun chat(vararg m: Pair<Person?, String>, group: String? = null): Notification {
        val st = Notification.MessagingStyle(me).setConversationTitle(group).setGroupConversation(group != null)
        for ((i, x) in m.withIndex()) st.addMessage(x.second, 1000L + i, x.first)
        return builder().setStyle(st).build()
    }
    private fun parse(n: Notification) = NotifParser.parse(app, sbn(n), null)

    @Test fun readsMessages() {
        channel()
        parse(chat(person("Ania") to "Pierwsza", person("Ania") to "Druga")).e!!.let { assertEquals("Ania", it.sender); assertEquals("Druga", it.text); assertFalse(it.group) }
        parse(chat(person("Ania") to "Hej", group = "Rodzina")).e!!.let { assertTrue(it.group); assertEquals("Rodzina", it.chat); assertEquals("Ania", it.sender) }
        assertNull("własna wiadomość", parse(chat(person("Ania") to "Hej", null to "moja odpowiedź")).e); assertNull(parse(chat(person("Ania") to "Hej", me to "moja")).e)
        parse(builder().setContentTitle("Tytuł").setContentText("krótko").setStyle(Notification.BigTextStyle().bigText("długo i cało")).build()).e!!.let { assertEquals("Tytuł", it.title); assertEquals("długo i cało", it.text); assertFalse(it.canReply) }
        assertNull("puste", parse(builder().build()).e)
        for (n in listOf(builder().setProgress(10, 3, false), builder().setGroup("g").setGroupSummary(true), builder().setCategory(Notification.CATEGORY_TRANSPORT), builder().setCategory(Notification.CATEGORY_CALL))) assertTrue(NotifParser.ignored(sbn(n.setContentTitle("x").build())))
        assertFalse(NotifParser.ignored(sbn(builder().setContentTitle("x").build())))
        val pi = PendingIntent.getBroadcast(app, 1, Intent("x"), PendingIntent.FLAG_MUTABLE)
        val a = Notification.Action.Builder(null as Icon?, "Odpowiedz", pi).addRemoteInput(RemoteInput.Builder("t").build()).build(); assertTrue(parse(builder().setContentTitle("x").addAction(a).build()).e!!.canReply)
        val choices = Notification.Action.Builder(null as Icon?, "Wybierz", pi).addRemoteInput(RemoteInput.Builder("t").setAllowFreeFormInput(false).build()).build(); assertFalse(parse(builder().setContentTitle("x").addAction(choices).build()).e!!.canReply)
    }

    private fun rows(): List<NotifHistory.Row> { NotifRunner.flush(); ShadowLooper.idleMainLooper(); NotifRunner.flush(); return NotifHistory.get(app).search() }

    @Test fun eachMessageCountsOnce() {
        channel(); val s = Robolectric.buildService(MediaListener::class.java).create().get(); val one = chat(person("Ania") to "Pierwsza")
        NotifRunner.posted(s, sbn(one)); assertEquals("wyłączone = nic nie zapisuje", 0, rows().size)
        NotifStore.saveOpts(app, NotifOpts(on = true)); NotifStore.save(app, NotifRule("r", person = "Ania", alert = NotifRule.OWN, remindMin = 5, remindMax = 2))
        NotifRunner.posted(s, sbn(one)); NotifRunner.posted(s, sbn(one)); assertEquals("odświeżenie to nie nowa wiadomość", 1, rows().size); assertTrue(rows()[0].outcome, rows()[0].outcome.contains("własny dźwięk")); assertEquals("Ania", rows()[0].rule)
        val two = chat(person("Ania") to "Pierwsza", person("Ania") to "Druga"); NotifRunner.posted(s, sbn(two)); assertEquals(2, rows().size); assertTrue("druga w serii cicho", rows()[0].outcome.contains("seria"))
        NotifRunner.posted(s, sbn(chat(person("Ania") to "Pierwsza", person("Ania") to "Druga", null to "ja"))); assertEquals("moja odpowiedź nic nie robi", 2, rows().size)
        NotifStore.reminders(app).single().let { assertEquals(2, it.left); assertTrue(it.next > System.currentTimeMillis() + 4 * 60_000) }
        NotifRunner.removed(s, sbn(two)); assertTrue("przeczytane = koniec przypominania", NotifStore.reminders(app).isEmpty())
        NotifStore.saveOpts(app, NotifStore.opts(app).copy(skip = setOf(wa))); NotifRunner.posted(s, sbn(chat(person("Ania") to "Trzecia"), 9)); assertEquals("pomijana w historii", 2, rows().size); assertEquals("ale reguła działa", 1, NotifStore.reminders(app).size)
        NotifRunner.switched(app, false); assertTrue(NotifStore.reminders(app).isEmpty())
    }

    @Test fun reminderWithoutAccessWaits() {
        NotifStore.saveOpts(app, NotifOpts(on = true)); val now = System.currentTimeMillis(); NotifStore.setReminders(app, listOf(NotifStore.Reminder("k", "r", now - 1, 2), NotifStore.Reminder("stare", "r", now - 2 * 3_600_000, 2)))
        NotifRunner.alarm(app, now); NotifStore.reminders(app).single().let { assertEquals("k", it.key); assertEquals(2, it.left); assertEquals(now + 60_000, it.next) }
        assertNotNull(shadowOf(app.getSystemService(android.app.AlarmManager::class.java)).nextScheduledAlarm)
    }

    // ---------- ekrany ----------

    private fun all(v: View, out: MutableList<View> = ArrayList()): MutableList<View> { out += v; if (v is ViewGroup) for (i in 0 until v.childCount) all(v.getChildAt(i), out); return out }
    private fun views(a: Activity) = all(a.findViewById(android.R.id.content)).filterIsInstance<TextView>()
    private fun texts(a: Activity) = views(a).joinToString("\n") { it.text }
    private fun tap(a: Activity, t: String) { views(a).first { it.text.toString() == t }.performClick(); ShadowLooper.idleMainLooper() }
    private fun shot(a: Activity, name: String) {
        ShadowLooper.idleMainLooper()
        val v = (all(a.findViewById(android.R.id.content)).first { it is ScrollView } as ViewGroup).getChildAt(0)
        v.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)); v.layout(0, 0, 1080, v.measuredHeight)
        val b = Bitmap.createBitmap(1080, v.measuredHeight.coerceIn(10, 9000), Bitmap.Config.ARGB_8888); Canvas(b).apply { drawColor(Ui.BG); v.draw(this) }
        File("build/previews").mkdirs(); FileOutputStream(File("build/previews", name)).use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        for (t in all(v).filterIsInstance<TextView>()) if (t.isClickable && t.isShown && t.layout != null && t.text.length < 40) for (i in 0 until t.layout.lineCount) assertEquals("$name: ucięty tekst „${t.text}”", 0, t.layout.getEllipsisCount(i))
    }
    private fun start(tab: Int = 0): NotifActivity = Robolectric.buildActivity(NotifActivity::class.java, Intent(app, NotifActivity::class.java).putExtra("tab", tab)).setup().get()

    @Test fun screens() {
        shot(start(), "notif_lite.png"); assertTrue(texts(start()).contains("Potrzebna wersja pełna"))
        shadowOf(app.packageManager).addServiceIfNotPresent(NotificationAccess.component(app)); assertTrue(NotificationAccess.declared(app))
        assertTrue(texts(start()).contains("Brakuje dostępu"))
        Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners", NotificationAccess.component(app).flattenToString())
        NotificationAccess.instance = Robolectric.buildService(MediaListener::class.java).create().get()
        start().let { a -> shot(a, "notif_off.png"); tap(a, "Włącz reguły powiadomień"); assertTrue(NotifStore.opts(app).on); assertTrue(texts(a).contains("✓ Działa")) }

        val now = System.currentTimeMillis(); val h = NotifHistory.get(app)
        h.add(NotifEvent("1", "pl.allegro", "Allegro", "Tylko dziś!", "Rabat -30% na elektronikę, sprawdź kod w aplikacji", at = now - 90_000_000), "Reklamy", "ukryte", 7)
        h.add(NotifEvent("2", wa, "WhatsApp", "Ania", "Będziesz dziś na treningu? Mam pas i magnezję, spotkajmy się pod salą o siedemnastej", "Ania", at = now - 60_000, canReply = true), "Ania", "własny dźwięk · przypomnę za 5 min", 7)
        h.add(NotifEvent("3", wa, "WhatsApp", "Rodzina (3 wiadomości)", "Kto kupuje chleb?", "Mama", "Rodzina (3 wiadomości)", true, now - 1000, canReply = true), "", "", 7)
        NotifStore.save(app, NotifRule("n", "Noc", false, from = 1320, to = 420, alert = NotifRule.SILENT)); NotifStore.save(app, NotifRule("z", "Reklamy", words = "promocja, rabat, wyprzedaż", hide = true))
        NotifStore.save(app, NotifRule("a", apps = listOf(wa), person = "Ania", alert = NotifRule.OWN, remindMin = 5, remindMax = 5)); NotifStore.saveOpts(app, NotifStore.opts(app).copy(takeover = setOf(wa), skip = setOf("com.bank")))
        shot(start(), "notif_rules.png"); assertTrue(texts(start()).contains("własny dźwięk · przypominaj co 5 min"))
        start(1).let { a -> shot(a, "notif_history.png"); assertTrue(texts(a).contains("Kto kupuje chleb?") && texts(a).contains("Reklamy: ukryte")) }
        shot(start(2), "notif_options.png")

        // edytor: podgląd dopasowania na żywo, zapis, brak zapisu błędnej reguły
        val a = start(); a.edit(NotifStore.rule(app, "a")!!, false); shot(a, "notif_edit.png"); assertTrue(texts(a).contains("Pasuje do 1 z ostatnich 3"))
        views(a).filterIsInstance<android.widget.EditText>().first { it.contentDescription == "Osoba lub grupa" }.setText("rodzina"); assertTrue(texts(a).contains("Kto kupuje chleb?")); assertTrue(a.editor!!.changed)
        tap(a, "Zapisz"); assertNull(a.editor); assertEquals("rodzina", NotifStore.rule(app, "a")!!.person); assertEquals(3, NotifStore.rules(app).size)
        a.edit(NotifRule("nowa", hide = true), true); shot(a, "notif_new.png"); tap(a, "Zapisz"); assertNotNull("ukryj wszystko = błąd", a.editor); assertNull(NotifStore.rule(app, "nowa"))
        a.edit(NotifRule("cala", apps = listOf(wa, "pl.allegro"), days = 31, from = 1320, to = 420, alert = NotifRule.OWN, snooze = 30, remindMin = 10, speak = "always", reply = "Oddzwonię"), true); shot(a, "notif_edit_full.png")
    }

    @Test fun draftSurvivesProcessDeath() {
        val c = Robolectric.buildActivity(NotifActivity::class.java, Intent(app, NotifActivity::class.java)).setup(); c.get().edit(NotifRule("d", person = "Ania"), true)
        val b = android.os.Bundle(); c.saveInstanceState(b); val n = Robolectric.buildActivity(NotifActivity::class.java, Intent(app, NotifActivity::class.java)).setup(b).get()
        assertEquals("Ania", n.editor!!.r.person); assertTrue(n.editor!!.isNew)
    }
}
