package com.pixelwidget.core

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** Jedyne miejsce, w którym aplikacja łączy się po HTTP (wszystkie wywołania blokują — poza wątkiem interfejsu). */
object Http {
    const val AGENT = "PixelWidget/1.0 (https://github.com/pjjawor/pixel-widget-app; Android widget)"
    const val JSON = "application/json; charset=utf-8"
    private const val MAX_REDIRECTS = 8

    /** Serwer odpowiedział błędem [code]; [body] — treść odpowiedzi (często z opisem błędu). */
    class StatusException(val code: Int, val body: String) : IOException("HTTP $code")

    /** Odpowiedź 2xx: [url] — adres po przekierowaniach, [size] — zapowiedziany rozmiar albo −1. */
    class Response(val url: String, val contentType: String, val size: Long, val stream: InputStream)

    /**
     * Wysyła zapytanie, przechodzi przekierowania i oddaje odpowiedź do [read]; połączenie zamyka samo.
     * [cookies] — zapamiętuj ciasteczka między przekierowaniami (strony serwisów ze zgodą na ciasteczka).
     */
    fun <T> open(
        url: String, method: String = "GET", headers: Map<String, String> = emptyMap(), body: String? = null,
        connectMs: Int = 15_000, readMs: Int = 20_000, cookies: Boolean = false, read: (Response) -> T,
    ): T {
        var u = url
        var verb = method
        var payload = body
        var hops = 0
        val jar = LinkedHashMap<String, String>()
        while (true) {
            val c = URL(u).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = connectMs
                c.readTimeout = readMs
                c.instanceFollowRedirects = false
                c.requestMethod = verb
                c.setRequestProperty("User-Agent", AGENT)
                c.setRequestProperty("Accept-Language", "pl,en;q=0.5")
                headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
                if (jar.isNotEmpty()) c.setRequestProperty("Cookie", jar.entries.joinToString("; ") { "${it.key}=${it.value}" })
                payload?.let { p -> c.doOutput = true; c.outputStream.use { it.write(p.toByteArray()) } }
                val code = c.responseCode
                if (cookies) c.headerFields.filterKeys { it.equals("Set-Cookie", true) }.values.flatten().forEach { v ->
                    val kv = v.substringBefore(';')
                    if ('=' in kv) jar[kv.substringBefore('=').trim()] = kv.substringAfter('=')
                }
                val location = c.getHeaderField("Location")
                if (code in 300..399 && location != null && hops < MAX_REDIRECTS) {
                    val next = redirect(u, location)
                    u = if (u.startsWith("https://")) next.replaceFirst(Regex("^http://"), "https://") else next
                    if (code != 307 && code != 308) { verb = "GET"; payload = null }
                    hops++
                    continue
                }
                if (code !in 200..299) throw StatusException(code, errorBody(c))
                return c.inputStream.use { read(Response(u, c.contentType ?: "", c.contentLengthLong, it)) }
            } finally {
                c.disconnect()
            }
        }
    }

    /** Treść jako tekst; kodowanie z nagłówka albo deklaracji XML, domyślnie UTF-8. */
    fun text(
        url: String, accept: String = "*/*", headers: Map<String, String> = emptyMap(),
        method: String = "GET", body: String? = null, connectMs: Int = 15_000, readMs: Int = 20_000,
    ): String = open(url, method, mapOf("Accept" to accept) + headers, body, connectMs, readMs) { decode(it.stream.readBytes(), it.contentType) }

    fun bytes(url: String, readMs: Int = 30_000): ByteArray = open(url, readMs = readMs) { it.stream.readBytes() }

    /** Strona WWW: adres końcowy i kod HTML (najwyżej [max] bajtów). */
    fun page(url: String, agent: String, max: Int): Pair<String, String> = open(
        url, headers = mapOf("User-Agent" to agent, "Accept" to "text/html,application/xhtml+xml"), readMs = 15_000, cookies = true,
    ) { r ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (out.size() < max) { val n = r.stream.read(buf); if (n < 0) break; out.write(buf, 0, n) }
        r.url to decode(out.toByteArray(), r.contentType)
    }

    /** Przyczyna błędu sieci prostymi słowami. */
    fun explain(t: Throwable): String {
        val causes = generateSequence(t) { it.cause }.take(6).toList()
        return when {
            causes.any { it is java.net.UnknownHostException } -> "brak internetu"
            causes.any { it is java.net.SocketTimeoutException } -> "serwer nie odpowiada"
            causes.any { it is java.net.ConnectException } -> "nie można połączyć się z serwerem"
            causes.any { it is java.security.cert.CertificateException || it is java.security.cert.CertPathValidatorException } -> "ten Android nie zna certyfikatu serwera (za stary system)"
            else -> t.message ?: t.javaClass.simpleName
        }
    }

    private val CHARSET = Regex("charset=[\"']?([\\w-]+)", RegexOption.IGNORE_CASE)
    private val XML_ENCODING = Regex("<\\?xml[^>]*encoding=[\"']([\\w-]+)[\"']")

    private fun decode(bytes: ByteArray, contentType: String): String {
        val head by lazy { String(bytes, 0, minOf(bytes.size, 4096), Charsets.ISO_8859_1) }
        val name = (CHARSET.find(contentType) ?: XML_ENCODING.find(head) ?: CHARSET.find(head))?.groupValues?.get(1)
        return String(bytes, try { charset(name ?: "UTF-8") } catch (_: Throwable) { Charsets.UTF_8 })
    }

    private fun errorBody(c: HttpURLConnection): String =
        try { c.errorStream?.bufferedReader()?.use { it.readText() } ?: "" } catch (_: Throwable) { "" }

    /** Adres z nagłówka Location; polskie litery bywają w nim niezakodowane i serwer odpowiadał wtedy błędem 400/404. */
    fun redirect(base: String, loc: String): String {
        val raw = loc.trim()
        val fixed = if (raw.all { it.code in 33..126 }) raw else {
            // nagłówek bywa odczytany jako ISO-8859-1 (bajty UTF-8 osobno) albo już jako tekst
            val iso = if (raw.all { it.code < 256 }) raw.toByteArray(Charsets.ISO_8859_1) else null
            val bytes = if (iso != null && !String(iso, Charsets.UTF_8).contains('\uFFFD')) iso else raw.toByteArray(Charsets.UTF_8)
            buildString { for (b in bytes) { val c = b.toInt() and 255; if (c in 33..126) append(c.toChar()) else append("%%%02X".format(c)) } }
        }
        return URL(URL(base), fixed).toString()
    }
}
