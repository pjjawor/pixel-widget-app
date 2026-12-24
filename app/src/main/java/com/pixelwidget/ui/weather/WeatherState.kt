package com.pixelwidget.ui.weather

import com.pixelwidget.data.weather.WxDetail

/** Stan ekranu pogody: prognoza i zakładka startowa. */
class WeatherState {
    var detail: WxDetail? = null

    var tab = 0

    var animatedIn = false
}
