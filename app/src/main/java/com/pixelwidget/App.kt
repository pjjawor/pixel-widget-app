package com.pixelwidget

import android.app.Application
import android.content.Context
import com.pixelwidget.core.WidgetRefresh
import com.pixelwidget.widget.Updater

/** Punkt startowy procesu: łączy warstwy, które celowo o sobie nie wiedzą. */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        WidgetRefresh.handler = object : WidgetRefresh.Handler {
            override fun redraw(ctx: Context, first: Int) = Updater.updateAll(ctx, first)
            override fun fetch(ctx: Context) = WeatherWorker.runNow(ctx)
            override fun schedule(ctx: Context) = WeatherWorker.schedule(ctx)
            override fun cancel(ctx: Context) = WeatherWorker.cancel(ctx)
        }
    }
}
