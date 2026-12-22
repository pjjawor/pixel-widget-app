package com.pixelwidget

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/** Pobiera pogodę (co 30 min oraz na żądanie) i przy okazji odświeża widget. */
class WeatherWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {

    override fun doWork(): Result {
        val app = applicationContext
        try { AppGuard.tick(app) } catch (_: Throwable) {}
        if (Updater.hasWidgets(app)) {
            val cfg = Config.load(app)
            try { Locator.update(app, cfg, false) } catch (_: Throwable) {}
            try { TaskRepo.sync(app) } catch (_: Throwable) {}
            WeatherRepo.fetch(app, cfg)
            // wiadomości dla Mochi (każde źródło ma własny czas odświeżania)
            // (widgety wiadomości/kursów pobierają dane także przy wyłączonym „Mochi mówi”)
            try {
                val feeds = Updater.blockTypes(app).any { it == BlockType.NEWS || it == BlockType.LOCAL_NEWS || it == BlockType.RATES || it == BlockType.TODAY && Today.usesNet(app) }
                if ((MochiTalk.on(app) || feeds) && Updater.needsNet(app)) NetFacts.refresh(app)
            } catch (_: Throwable) {}
            // rozkład ZTM co kilka dni; na danych komórkowych tylko gdy obecny się kończy
            try {
                if (Ztm.staticDue(app)) {
                    val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
                    val metered = cm.isActiveNetworkMetered
                    if (!metered || !Ztm.hasStatic(app) || Ztm.feedMissingToday(app) || Ztm.index(app)?.feedEnd?.let { it <= Ztm.ymd(System.currentTimeMillis()) + 1 } == true) Ztm.downloadStatic(app)
                }
            } catch (_: Throwable) {}
            Updater.updateAll(app)
            // WorkManager działa też po ubiciu procesu: przy okazji odtwórz alarm co minutę
            Updater.scheduleTick(app)
            if (cfg.keepAlive) Updater.startService(app)
        }
        return Result.success()
    }

    companion object {
        private const val PERIODIC = "pixelwidget_weather_periodic"
        private const val ONCE = "pixelwidget_weather_once"
        private val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun schedule(ctx: Context) {
            val req = PeriodicWorkRequestBuilder<WeatherWorker>(30, TimeUnit.MINUTES)
                .setConstraints(net)
                .build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, req)
        }

        fun runNow(ctx: Context) {
            val req = OneTimeWorkRequestBuilder<WeatherWorker>().setConstraints(net).build()
            WorkManager.getInstance(ctx).enqueueUniqueWork(ONCE, ExistingWorkPolicy.REPLACE, req)
        }

        fun cancel(ctx: Context) {
            WorkManager.getInstance(ctx).cancelUniqueWork(PERIODIC)
        }
    }
}
