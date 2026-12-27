package com.pixelwidget

import com.pixelwidget.data.notif.NotifEngine
import com.pixelwidget.data.notif.NotifEvent
import com.pixelwidget.data.notif.NotifOpts
import com.pixelwidget.data.notif.NotifRule
import com.pixelwidget.data.notif.PhoneState
import java.util.Calendar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reguły powiadomień: dopasowanie, godziny, serie wiadomości, „Nie przeszkadzać”, odpowiedzi. */
class NotifEngineTest {
    private val wa = "com.whatsapp"
    private val on = NotifOpts(on = true)
    private fun ev(title: String = "Ania", text: String = "Hej, co robisz?", pkg: String = wa, sender: String = "", chat: String = "", group: Boolean = false, clearable: Boolean = true, canReply: Boolean = true, appSound: Boolean = false) =
        NotifEvent("k", pkg, "WhatsApp", title, text, sender, chat, group, 0L, clearable, canReply, appSound)
    /** wtorek 22.12.2026 */
    private fun at(h: Int, m: Int = 0, day: Int = 22) = Calendar.getInstance().run { clear(); set(2026, Calendar.DECEMBER, day, h, m, 0); timeInMillis }
    private fun hit(r: NotifRule, e: NotifEvent, now: Long = at(12)) = NotifEngine.matches(r, e, now)

    @Test fun people() {
        val r = NotifRule(person = "Ania, Paweł Żółć")
        assertTrue(hit(r, ev("Ania"))); assertTrue(hit(r, ev("ANIA Kowalska"))); assertTrue(hit(r, ev("Pawel Zolc")))
        assertFalse(hit(r, ev("Hania"))); assertFalse(hit(r, ev("Aniaa"))); assertFalse(hit(r, ev("Paweł")))
        assertFalse("imię w treści to nie nadawca", hit(r, ev("Marek", "Ania pisze")))
        assertTrue("nadawca w grupie", hit(r, ev("Rodzina: Ania", sender = "Ania", chat = "Rodzina", group = true)))
        assertTrue("niewidoczne znaki z WhatsAppa", hit(r, ev("\u2068Ania\u2069")))
        assertTrue(hit(NotifRule(person = "600 100 200"), ev("+48 600-100-200"))); assertFalse(hit(NotifRule(person = "600 100 200"), ev("+48 600-100-201")))
        assertFalse("krótki numer nie łapie wszystkiego", hit(NotifRule(person = "12"), ev("+48 612 100 200")))
    }

    @Test fun words() {
        val r = NotifRule(words = "faktur, -50%", notWords = "reklama")
        assertTrue(hit(r, ev("Sklep", "Twoja FAKTURA czeka"))); assertTrue(hit(r, ev("Sklep", "Dziś wszystko -50%!"))); assertFalse(hit(r, ev("Sklep", "Rabat 50%")))
        assertFalse(hit(r, ev("Sklep", "Faktura i reklama"))); assertFalse(hit(r, ev("Sklep", "Paczka w drodze")))
        assertTrue("słowo w tytule", hit(NotifRule(words = "awaria"), ev("Awaria serwera", "db01")))
        assertTrue("same przecinki = brak warunku nie blokuje", NotifEngine.phrases(" , ;").isEmpty())
        assertTrue(hit(NotifRule(apps = listOf("a", wa)), ev())); assertFalse(hit(NotifRule(apps = listOf("a")), ev()))
    }

    @Test fun hoursAndDays() {
        val day = NotifRule(from = 8 * 60, to = 16 * 60)
        assertTrue(hit(day, ev(), at(8))); assertTrue(hit(day, ev(), at(15, 59))); assertFalse(hit(day, ev(), at(16))); assertFalse(hit(day, ev(), at(7, 59)))
        val night = NotifRule(from = 22 * 60, to = 7 * 60)
        assertTrue(hit(night, ev(), at(23))); assertTrue(hit(night, ev(), at(3))); assertFalse(hit(night, ev(), at(7))); assertFalse(hit(night, ev(), at(12)))
        val tue = NotifRule(days = 2); assertTrue(hit(tue, ev(), at(12))); assertFalse(hit(tue, ev(), at(12, day = 23)))
        // noc z wtorku na środę należy do wtorku
        val tueNight = night.copy(days = 2)
        assertTrue(hit(tueNight, ev(), at(23))); assertTrue(hit(tueNight, ev(), at(3, day = 23))); assertFalse(hit(tueNight, ev(), at(3))); assertFalse(hit(tueNight, ev(), at(23, day = 23)))
        val sunNight = night.copy(days = 64); assertTrue("niedziela → poniedziałek", hit(sunNight, ev(), at(3, day = 28)))
        assertEquals(1, NotifEngine.clock(at(12)).first); assertEquals(6, NotifEngine.clock(at(12, day = 27)).first)
    }

    @Test fun orderDecides() {
        val a = NotifRule(id = "a", person = "Ania", alert = NotifRule.OWN, sound = "x"); val all = NotifRule(id = "b", apps = listOf(wa), hide = true)
        assertEquals("a", NotifEngine.find(listOf(a, all), ev(), at(12))!!.id); assertEquals("b", NotifEngine.find(listOf(all, a), ev(), at(12))!!.id)
        assertEquals("b", NotifEngine.find(listOf(a.copy(on = false), all), ev(), at(12))!!.id); assertNull(NotifEngine.find(listOf(a), ev("Marek"), at(12)))
        assertEquals("inna osoba", NotifEngine.mismatch(a, ev("Marek"), 1, 720))
    }

    private fun plan(r: NotifRule?, e: NotifEvent = ev(), o: NotifOpts = on, p: PhoneState = PhoneState(), last: Long = 0, reply: Long = 0, back: Boolean = false) = NotifEngine.decide(listOfNotNull(r), o, e, p, at(12), last, reply, back)

    @Test fun nothingWithoutRule() { val p = plan(null); assertNull(p.rule); assertNull(p.sound); assertNull(p.vib); assertFalse(p.hide || p.speak); assertNull(p.reply); assertEquals("", p.outcome) }

    @Test fun ownSound() {
        val r = NotifRule(alert = NotifRule.OWN, sound = "content://x", vib = "double", burst = 60)
        plan(r).let { assertEquals("content://x", it.sound); assertEquals("double", it.vib) }
        plan(r, last = at(12) - 59_000).let { assertNull(it.sound); assertNull(it.vib); assertTrue(it.outcome.contains("seria")) }
        assertNotNull(plan(r, last = at(12) - 60_000).sound); assertNotNull(plan(r.copy(burst = 0), last = at(12) - 1).sound)
        assertNotNull("cofnięty zegar nie wycisza na zawsze", plan(r, last = at(12) + 3_600_000).sound)
        plan(r, p = PhoneState(dnd = true)).let { assertNull(it.sound); assertNull(it.vib) }
        plan(r, p = PhoneState(ringer = 1)).let { assertNull(it.sound); assertEquals("double", it.vib) }
        plan(r, p = PhoneState(ringer = 0)).let { assertNull(it.sound); assertNull(it.vib) }
        plan(r, p = PhoneState(inCall = true)).let { assertNull(it.sound); assertEquals("double", it.vib) }
        plan(r.copy(sound = NotifRule.NO_SOUND)).let { assertNull(it.sound); assertEquals("double", it.vib) }
        assertTrue(plan(r, ev(appSound = true)).outcome.contains("wycisz ją"))
    }

    @Test fun takeover() {
        val o = on.copy(takeover = setOf(wa), sound = "s")
        assertEquals("s", plan(null, o = o).sound); assertNull(plan(null, ev(pkg = "inna"), o).sound)
        // Xiaomi nie pokazuje w danych, że aplikację wyciszono w ustawieniach — liczy się decyzja użytkownika
        assertEquals("s", plan(null, ev(appSound = true), o).sound); assertFalse(plan(NotifRule(alert = NotifRule.OWN), ev(appSound = true), o).outcome.contains("wycisz ją"))
        assertNull(plan(NotifRule(alert = NotifRule.SILENT), o = o).sound); assertEquals("x", plan(NotifRule(alert = NotifRule.OWN, sound = "x"), o = o).sound)
        assertEquals("s", plan(NotifRule(remindMin = 5), o = o).sound)
    }

    @Test fun hideAndSnooze() {
        val o = on.copy(takeover = setOf(wa))
        plan(NotifRule(hide = true, alert = NotifRule.OWN, remindMin = 5, speak = "always", snooze = 10), o = o).let { assertTrue(it.hide); assertNull(it.sound); assertNull(it.vib); assertEquals(0, it.remindMin); assertEquals(0, it.snoozeMin); assertFalse(it.speak) }
        assertFalse(plan(NotifRule(hide = true), ev(clearable = false)).hide)
        val s = NotifRule(snooze = 30, alert = NotifRule.OWN, reply = "ok"); plan(s).let { assertEquals(30, it.snoozeMin); assertNull(it.sound); assertEquals("ok", it.reply) }
        plan(s, back = true).let { assertEquals("nie odkładaj w kółko", 0, it.snoozeMin); assertNotNull(it.sound); assertNull("nie odpowiadaj drugi raz", it.reply) }
    }

    @Test fun replies() {
        val r = NotifRule(apps = listOf(wa), reply = " Oddzwonię ", replyEvery = 60)
        assertEquals("Oddzwonię", plan(r).reply); assertNull(plan(r, ev(canReply = false)).reply); assertNull(plan(r, ev(group = true)).reply)
        assertNull(plan(r, reply = at(12) - 59 * 60_000L).reply); assertNotNull(plan(r, reply = at(12) - 60 * 60_000L).reply)
    }

    @Test fun speaking() {
        val h = NotifRule(speak = "headphones"); val a = NotifRule(speak = "always")
        assertFalse(plan(h).speak); assertTrue(plan(h, p = PhoneState(headphones = true)).speak); assertTrue(plan(a).speak)
        assertFalse(plan(a, p = PhoneState(ringer = 1)).speak); assertFalse(plan(a, p = PhoneState(inCall = true, headphones = true)).speak); assertFalse(plan(a, p = PhoneState(dnd = true, headphones = true)).speak)
        assertEquals("Ania: Zobacz link super", NotifEngine.spoken(ev("Ania", "Zobacz https://a.pl/x?y=1 super 😀🎉")))
        assertEquals("Ania, Rodzina: Hej", NotifEngine.spoken(ev("Rodzina (3 wiadomości)", "Hej", sender = "Ania", chat = "Rodzina (3 wiadomości)", group = true)))
        assertTrue(NotifEngine.spoken(ev("A", "słowo ".repeat(200))).length < 330); assertEquals("Ania: nowe powiadomienie", NotifEngine.spoken(ev("Ania", "😀")))
    }

    @Test fun conversations() {
        assertEquals(ev(chat = "Rodzina").conversation, ev("inny", chat = "rodzina").conversation); assertFalse(ev("Ania").conversation == ev("Marek").conversation); assertFalse(ev().conversation == ev(pkg = "b").conversation)
        assertEquals("Rodzina", NotifEngine.withoutCount("Rodzina (3 wiadomości)")); assertEquals("Praca (IT)", NotifEngine.withoutCount("Praca (IT)")); assertEquals("(3)", NotifEngine.withoutCount("(3)"))
    }

    @Test fun validation() {
        assertNotNull(NotifRule(hide = true).problem()); assertNull(NotifRule(hide = true, words = "x").problem()); assertNotNull(NotifRule(reply = "x").problem()); assertNull(NotifRule(reply = "x", apps = listOf(wa)).problem())
        assertNotNull(NotifRule(from = 60, to = 60).problem()); assertNull(NotifRule().problem())
        assertEquals("WA · od: Ania · pn wt · 22:00–7:00", NotifRule(apps = listOf(wa), person = "Ania", days = 3, from = 1320, to = 420).conditions { "WA" })
        assertTrue(NotifRule(person = "x").isException); assertFalse(NotifRule(reply = "x").isException)
        assertEquals("ukryj", NotifRule(hide = true, alert = NotifRule.OWN).actions()); assertEquals("własny dźwięk · przypominaj co 5 min", NotifRule(alert = NotifRule.OWN, remindMin = 5).actions())
    }
}
