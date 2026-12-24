package com.pixelwidget

import com.pixelwidget.data.recording.Resampler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ResamplerTest {
    private fun run(freq: Double, src: Int, seconds: Double = 2.0): IntArray {
        val n = (src * seconds).toInt()
        val x = FloatArray(n) { (8000 * Math.sin(2 * Math.PI * freq * it / src)).toFloat() }
        val out = ArrayList<Int>()
        val rs = Resampler()
        x.toList().chunked(4096).forEach { c -> rs.push(c.toFloatArray(), src) { out.add(it) } }
        return out.toIntArray()
    }

    private fun rms(a: IntArray, from: Int) = Math.sqrt(a.drop(from).map { it.toDouble() * it }.average())

    @Test fun lengthAndAliasing() {
        val speech = run(1000.0, 48000)
        assertEquals(32000.0, speech.size.toDouble(), 100.0)
        // ton 12 kHz nie może „przeskoczyć” do pasma mowy (bez filtra dałby głośny ton 4 kHz)
        val alias = run(12000.0, 48000)
        assertTrue("alias ${rms(alias, 16000)} vs mowa ${rms(speech, 16000)}", rms(alias, 16000) < rms(speech, 16000) / 30)
        // 8 kHz (rozmowa telefoniczna) → 16 kHz: dwa razy więcej próbek
        assertEquals(32000.0, run(1000.0, 8000).size.toDouble(), 100.0)
    }

    @Test fun quietSpeechIsLifted() {
        val n = 16000 * 6
        val x = FloatArray(n) { (300 * Math.sin(2 * Math.PI * 440 * it / 16000)).toFloat() }
        val out = ArrayList<Int>()
        Resampler().push(x, 16000) { out.add(it) }
        val r = rms(out.toIntArray(), n - 16000)
        assertTrue("za cicho: $r", r > 1200)
    }
}
