package com.pixelwidget

import com.pixelwidget.core.Http
import java.net.ServerSocket
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Wspólny klient HTTP na prawdziwym (lokalnym) gnieździe: przekierowania, ciasteczka, błędy, kodowanie. */
class HttpTest {
    private class Req(val method: String, val path: String, val headers: Map<String, String>, val body: String)

    private val server = ServerSocket(0)
    private val seen = ArrayList<Req>()
    private val base = "http://127.0.0.1:${server.localPort}"

    init {
        Thread {
            try { while (true) server.accept().use { s ->
                val inp = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                val (method, path) = inp.readLine().split(' ')
                val h = generateSequence { inp.readLine()?.ifEmpty { null } }.associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                val n = h["content-length"]?.toInt() ?: 0
                val body = String(CharArray(n) { inp.read().toChar() })
                seen += Req(method, path, h, body)
                s.getOutputStream().write(answer(path))
            } } catch (_: java.io.IOException) {}
        }.apply { isDaemon = true }.start()
    }

    private fun reply(status: String, body: ByteArray = ByteArray(0), vararg headers: String) =
        ("HTTP/1.1 $status\r\n" + headers.joinToString("") { "$it\r\n" } + "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n").toByteArray() + body

    private fun answer(path: String): ByteArray = when (path) {
        "/ok" -> reply("200 OK", "zażółć".toByteArray())
        "/latin2" -> reply("200 OK", "<?xml version=\"1.0\" encoding=\"ISO-8859-2\"?><t>gęś</t>".toByteArray(charset("ISO-8859-2")))
        "/post" -> reply("302 Found", ByteArray(0), "Location: /ok")
        "/cookie" -> reply("302 Found", ByteArray(0), "Location: /ok", "Set-Cookie: zgoda=tak; Path=/")
        "/loop" -> reply("302 Found", ByteArray(0), "Location: /loop")
        else -> reply("400 Bad Request", "{\"reason\":\"zła szerokość\"}".toByteArray())
    }

    @After fun close() = server.close()

    @Test fun textAndEncoding() {
        assertEquals("zażółć", Http.text("$base/ok"))
        assertTrue("gęś" in Http.text("$base/latin2"))
        assertEquals(Http.AGENT, seen[0].headers["user-agent"])
    }

    /** Apps Script: POST → 302 → GET bez treści. */
    @Test fun postRedirectBecomesGet() {
        assertEquals("zażółć", Http.text("$base/post", method = "POST", body = "{}", headers = mapOf("Content-Type" to Http.JSON)))
        assertEquals(listOf("POST /post {}", "GET /ok "), seen.map { "${it.method} ${it.path} ${it.body}" })
    }

    @Test fun cookiesOnlyWhenAsked() {
        Http.page("$base/cookie", "Przeglądarka", 1000); assertEquals("zgoda=tak", seen.last().headers["cookie"])
        Http.text("$base/cookie"); assertEquals(null, seen.last().headers["cookie"])
    }

    @Test fun errorsCarryCodeAndBody() {
        val e = assertThrows(Http.StatusException::class.java) { Http.text("$base/nic") }
        assertEquals(400, e.code); assertTrue("zła szerokość" in e.body)
        assertEquals(302, assertThrows(Http.StatusException::class.java) { Http.text("$base/loop") }.code)
    }
}
