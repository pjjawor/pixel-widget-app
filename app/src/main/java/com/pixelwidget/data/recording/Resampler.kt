package com.pixelwidget.data.recording

/**
 * Przygotowanie dźwięku dla rozpoznawania mowy: filtr dolnoprzepustowy (okienkowany sinc — bez niego zmiana
 * 48/44,1 kHz → 16 kHz daje zniekształcenia, które rozpoznawanie „słyszy” jako słowa), interpolacja liniowa
 * do 16 kHz, filtr górnoprzepustowy (buczenie, szum niskich tonów) i powolne wyrównanie głośności
 * (ciche rozmowy telefoniczne → poziom, którego oczekuje model; bez podbijania ciszy i szumu).
 */
internal class Resampler(private val outRate: Int = 16000) {
    private var rate = 0
    private var taps = FloatArray(0)
    private var ring = FloatArray(1)
    private var head = 0
    private var filled = 0
    private var pos = 0.0
    private var prev = 0f
    private var hpX = 0f
    private var hpY = 0f
    private var env = 0f
    private var gain = 1f

    private fun design(r: Int) {
        rate = r
        if (r <= outRate) { taps = floatArrayOf(1f); return }
        val fc = 0.45f * outRate / r  // cięcie tuż pod 8 kHz (względem częstotliwości źródła)
        val half = 24
        taps = FloatArray(2 * half + 1) { i ->
            val k = i - half
            val sinc = if (k == 0) 2 * fc else (Math.sin(2 * Math.PI * fc * k) / (Math.PI * k)).toFloat()
            val w = (0.42 - 0.5 * Math.cos(2 * Math.PI * i / (2 * half)) + 0.08 * Math.cos(4 * Math.PI * i / (2 * half))).toFloat()
            sinc * w
        }
        val sum = taps.sum(); for (i in taps.indices) taps[i] /= sum
    }

    fun push(x: FloatArray, srcRate: Int, out: (Int) -> Unit) {
        if (srcRate != rate) { design(srcRate); ring = FloatArray(taps.size); head = 0; filled = 0; pos = 0.0 }
        val step = srcRate.toDouble() / outRate
        val n = taps.size
        for (v in x) {
            ring[head] = v; head = (head + 1) % n
            if (filled < n) { filled++; if (filled < n) continue }
            var y = 0f
            var j = head  // najstarsza próbka
            for (k in 0 until n) { y += taps[k] * ring[j]; j++; if (j == n) j = 0 }
            // filtrowana próbka y: interpolacja liniowa między prev a y
            while (pos < 1.0) {
                val s = prev + (y - prev) * pos.toFloat()
                out(level(s))
                pos += step
            }
            pos -= 1.0
            prev = y
        }
    }

    private fun level(s0: Float): Int {
        // górnoprzepustowy ~80 Hz
        val hp = 0.969f * (hpY + s0 - hpX); hpX = s0; hpY = hp
        // obwiednia: szybki atak, wolne opadanie
        val a = Math.abs(hp)
        env = if (a > env) env + 0.02f * (a - env) else env + 0.0002f * (a - env)
        // cel: obwiednia ~ 3000 (ok. −20 dBFS); bez podbijania ciszy (env < 150) i najwyżej ×10
        val target = if (env < 150f) gain else (3000f / env).coerceIn(0.5f, 10f)
        gain += 0.0005f * (target - gain)
        val v = hp * gain
        // miękkie ograniczenie zamiast przesterowania
        val lim = 32000f * Math.tanh((v / 32000f).toDouble()).toFloat()
        return lim.toInt().coerceIn(-32768, 32767)
    }
}
