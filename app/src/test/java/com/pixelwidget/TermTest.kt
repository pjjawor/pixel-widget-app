package com.pixelwidget

import com.pixelwidget.core.terminal.Term
import com.pixelwidget.core.terminal.TermKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Emulator terminala: zawijanie, zmiana szerokości, kolory, ekran alternatywny, klawisze. */
class TermTest {
    @Test fun textAndScroll() {
        val t = Term(10, 3); t.feed("ala\r\nma\r\nkota\r\nżółw")
        assertEquals("ma\nkota\nżółw", t.screenText()); assertEquals("ala\nma\nkota\nżółw", t.allText())
    }
    @Test fun resizeKeepsText() {
        val t = Term(20, 4); t.feed("0123456789ABCDEFGHIJabc\r\n\$ ")
        t.resize(10, 4); assertTrue(t.allText(), t.allText().replace("\n", "").startsWith("0123456789ABCDEFGHIJabc"))
        t.resize(40, 4); assertTrue(t.allText(), t.allText().startsWith("0123456789ABCDEFGHIJabc\n"))
    }
    @Test fun alternateScreenComesBack() {
        val t = Term(20, 4); t.feed("przed"); t.feed("\u001b[?1049h\u001b[2J\u001b[Hvim"); assertEquals("vim", t.screenText()); t.feed("\u001b[?1049l"); assertEquals("przed", t.screenText())
    }
    @Test fun splitUtf8AndEscapes() {
        val t = Term(20, 2); for (b in "\u001b[31mzażółć\u001b[0m".toByteArray()) t.feed(byteArrayOf(b)); assertEquals("zażółć", t.screenText())
    }
    @Test fun repliesAndGarbage() {
        val t = Term(20, 5); val sb = StringBuilder(); t.reply = { sb.append(String(it)) }
        t.feed("ab\u001b[6n"); assertEquals("\u001b[1;3R", sb.toString())
        val r = java.util.Random(7); repeat(300) { t.feed(ByteArray(200).also { r.nextBytes(it) }); if (it % 9 == 0) t.resize(5 + r.nextInt(80), 2 + r.nextInt(40)) }
    }
    @Test fun keys() {
        assertEquals("\u001b[A", TermKeys.seq("UP", false)); assertEquals("\u001bOA", TermKeys.seq("UP", true)); assertEquals("\u001b[1;5D", TermKeys.seq("LEFT", false, ctrl = true))
        assertEquals("\u0003", TermKeys.text("c", false, true)); assertEquals("\u001bx", TermKeys.text("x", true, false))
        assertTrue(TermKeys.paste("a\nb", true).startsWith("\u001b[200~"))
    }
}
