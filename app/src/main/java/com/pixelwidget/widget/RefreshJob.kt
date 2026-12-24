package com.pixelwidget.widget

import android.content.Context
import com.pixelwidget.data.news.NewsRepository
import com.pixelwidget.data.settings.BlockType
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.TalkPrefs
import com.pixelwidget.data.settings.Widgets
import com.pixelwidget.data.tasks.TaskRepo
import com.pixelwidget.data.transit.ServiceDay
import com.pixelwidget.data.transit.Timetable
import com.pixelwidget.data.transit.TimetableDownload
import com.pixelwidget.data.weather.Locator
import com.pixelwidget.data.weather.WeatherRepo
import com.pixelwidget.domain.Today
import com.pixelwidget.system.AppGuard

/** Jedno odświeżenie w tle: lokalizacja, zadania, pogoda, wiadomości, rozkład ZTM, potem rysowanie widgetów. */
object RefreshJob {
    fun run(app: Context) {
        try { AppGuard.tick(app) } catch (_: Throwable) {}
        if (Widgets.any(app)) {
            val cfg = Config.load(app)
            try { Locator.update(app, cfg, false) } catch (_: Throwable) {}
            try { TaskRepo.sync(app) } catch (_: Throwable) {}
            WeatherRepo.fetch(app, cfg)
            // wiadomości dla Mochi (każde źródło ma własny czas odświeżania)
            // (widgety wiadomości/kursów pobierają dane także przy wyłączonym „Mochi mówi”)
            try {
                val feeds = Widgets.blockTypes(app).any { it == BlockType.NEWS || it == BlockType.LOCAL_NEWS || it == BlockType.RATES || it == BlockType.TODAY && Today.usesNet(app) }
                if ((TalkPrefs.on(app) || feeds) && Updater.needsNet(app)) NewsRepository.refresh(app)
            } catch (_: Throwable) {}
            // rozkład ZTM co kilka dni; na danych komórkowych tylko gdy obecny się kończy
            try {
                if (TimetableDownload.isDue(app)) {
                    val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
                    val metered = cm.isActiveNetworkMetered
                    if (!metered || !Timetable.isDownloaded(app) || TimetableDownload.missesToday(app) || Timetable.index(app)?.feedEnd?.let { it <= ServiceDay.ymd(System.currentTimeMillis()) + 1 } == true) TimetableDownload.download(app)
                }
            } catch (_: Throwable) {}
            Updater.updateAll(app)
            // WorkManager działa też po ubiciu procesu: przy okazji odtwórz alarm co minutę
            WidgetTicker.scheduleTick(app)
            if (cfg.keepAlive) WidgetTicker.startService(app)
        }
    }
}
