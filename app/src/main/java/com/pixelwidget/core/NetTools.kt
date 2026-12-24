package com.pixelwidget.core

import android.content.Context
import android.net.ConnectivityManager
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress

/** Wake‑on‑LAN i adres rozgłoszeniowy — wspólne dla narzędzi „Sieć” i „SSH”. */
object NetTools {
    fun parseMac(m: String): ByteArray? {
        val t = m.trim()
        if (!Regex("([0-9A-Fa-f]{2}[:\\-. ]?){5}[0-9A-Fa-f]{2}").matches(t)) return null
        val hex = t.replace(Regex("[^0-9A-Fa-f]"), "")
        return if (hex.length != 12) null else ByteArray(6) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    fun magic(mac: ByteArray): ByteArray { val p = ByteArray(6 + 16 * 6); for (i in 0 until 6) p[i] = 0xFF.toByte(); for (i in 0 until 16) System.arraycopy(mac, 0, p, 6 + i * 6, 6); return p }

    /** Wysyła pakiet budzący (blokuje — poza wątkiem UI). */
    fun wol(m: String, bcast: String): Boolean = try {
        val pkt = magic(parseMac(m) ?: throw IllegalArgumentException())
        DatagramSocket().use { s -> s.broadcast = true; val a = InetAddress.getByName(bcast); for (port in listOf(9, 7)) s.send(DatagramPacket(pkt, pkt.size, a, port)) }
        true
    } catch (_: Throwable) { false }

    fun broadcast(ip: ByteArray, prefix: Int): String {
        val v = ip.fold(0L) { a, b -> (a shl 8) or (b.toLong() and 255) }; val m = if (prefix <= 0) 0L else (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
        val b = (v and m) or (m.inv() and 0xFFFFFFFFL); return "${b shr 24}.${b shr 16 and 255}.${b shr 8 and 255}.${b and 255}"
    }

    fun broadcast(ctx: Context): String = try {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        cm.getLinkProperties(cm.activeNetwork)?.linkAddresses?.firstOrNull { it.address is Inet4Address }?.let { broadcast(it.address.address, it.prefixLength) } ?: "255.255.255.255"
    } catch (_: Throwable) { "255.255.255.255" }
}
