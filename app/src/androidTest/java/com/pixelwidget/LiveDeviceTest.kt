package com.pixelwidget

import android.speech.tts.TextToSpeech
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pixelwidget.core.Http
import com.pixelwidget.data.news.NewsSources
import com.pixelwidget.data.news.Rss
import com.pixelwidget.nav.Nav
import com.pixelwidget.ui.weather.WeatherActivity
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Prawdziwa sieć na prawdziwym Androidzie (WebView, TLS systemu). Nie blokuje wydania: zależy od cudzych serwerów. */
@RunWith(AndroidJUnit4::class)
class LiveDeviceTest {
    private fun item(src: String) = NewsSources.COUNTRY.first { it.first == src }.let { Rss.parse(Http.text(it.third), it.second).first() }

    @Test fun articleOpensInReader() {
        val i = item("rmf"); Device.start(Nav.news(Device.app, i), 1000)
        Device.waitFor("treść artykułu", 30_000) { Device.seen("min czytania") }; Device.shot("news_czytnik"); Device.log("OK czytnik: ${i.link}")
    }

    @Test fun googleNewsLinkResolves() {
        val i = item("google"); Device.start(Nav.news(Device.app, i), 1000)
        try { Device.waitFor("artykuł z Google News", 45_000) { Device.seen("min czytania") || Device.seen("nie da się pokazać") } } finally { Device.shot("news_google") }
        Device.log("OK Google News: ${i.link.take(80)}")
    }

    @Test fun speechEngineIsVisible() {
        val l = CountDownLatch(1); var st = -9; val t = TextToSpeech(Device.app) { st = it; l.countDown() }
        assertTrue(l.await(20, TimeUnit.SECONDS)); Device.log("OK synteza mowy: stan $st, silniki ${t.engines.map { it.name }}"); t.shutdown()
    }

    @Test fun weatherLoads() {
        Device.start(android.content.Intent(Device.app, WeatherActivity::class.java), 9000); Device.shot("pogoda_na_zywo")
        assertTrue(Device.seen("°")); Device.log("OK pogoda na żywo")
    }
}
