package com.pixelwidget.widget.render.clock

import com.pixelwidget.core.Format
import com.pixelwidget.data.settings.Mascot
import com.pixelwidget.data.weather.Weather
import com.pixelwidget.data.weather.WeatherCodes
import com.pixelwidget.widget.render.Fonts
import com.pixelwidget.widget.render.MascotArt
import com.pixelwidget.widget.render.Mood
import com.pixelwidget.widget.render.RenderDebug
import com.pixelwidget.widget.render.Sprites
import com.pixelwidget.widget.render.WeatherArt
import com.pixelwidget.widget.render.WeatherFx
import com.pixelwidget.widget.render.WeatherIcons
import java.util.Calendar
import kotlin.math.max
import kotlin.math.min

// Kolumna pogody w widgecie zegara: teraz, opis, godziny, wschód i zachód, maskotka.

internal fun ClockScene.moonPhase(ms: Long): Double {
    val ref = 947182440000.0 // 2000-01-06 18:14 UTC
    val days = (ms - ref) / 86400000.0
    var ph = (days / 29.530588853) % 1.0
    if (ph < 0) ph += 1.0
    return ph
}

internal fun ClockScene.mood(): Mood {
    val cal = Calendar.getInstance().apply { timeInMillis = snap.nowMs }
    val hour = cal.get(Calendar.HOUR_OF_DAY)
    if (snap.battery in 0..15 && !snap.charging) return Mood.SAD
    if (hour >= 23 || hour < 6) return Mood.SLEEPY
    val w = snap.weather
    if (snap.charging) return Mood.HAPPY
    if (w != null && WeatherCodes.kind(w.code) == WeatherCodes.Kind.CLEAR && w.isDay) return Mood.HAPPY
    return Mood.NORMAL
}

/** Od góry: ikona z temperaturą i opis; od dołu: godziny, wschód/zachód i maskotka, o ile starczy miejsca. */
internal fun ClockScene.drawRight(x: Float, y: Float, w: Float, h: Float, compact: Boolean, wantMascot: Boolean, weather: Weather?) {
    RenderDebug.weatherLeft = x * scale
    var top = y
    if (cfg.showWeather) {
        top += drawNow(x, y, w, h, compact, weather) + gapSmall()
        if (!compact) top = drawDescription(x, top, w, y + h, weather)
    }
    if (!compact) drawBelow(x, top, w, y + h, wantMascot, weather)
}

/** Ikona i temperatura; zwraca wysokość wiersza. */
private fun ClockScene.drawNow(x: Float, y: Float, w: Float, h: Float, compact: Boolean, weather: Weather?): Float {
    val raw = min(w * 0.40f, h * (if (pixel) (if (compact) 0.8f else 0.36f) else if (compact) 0.75f else 0.34f))
    val icon = if (pixel) Math.floor(raw.coerceAtLeast(10f).toDouble()).toFloat() else raw
    val outline = if (pixel) 0xFF2A2140.toInt() else null
    val day = weather?.isDay ?: true
    // na nowszych telefonach ikonę animuje osobna warstwa widgetu — wtedy tu zostaje puste miejsce
    if (weather == null || !WeatherFx.claim(weather.code, day, x, y, icon, pixel, scale, outline)) {
        if (pixel) WeatherIcons.draw(c, fp, weather?.let { WeatherCodes.kind(it.code) } ?: WeatherCodes.Kind.CLOUD, day, x, y, icon, outline)
        else WeatherArt.draw(c, weather?.code ?: 3, day, x, y, icon)
    }
    val text = if (weather != null) Format.temp(weather.tempC, cfg.fahrenheit) else "--°"
    val tx = x + icon + 3f * u
    val size = fit(text, x + w - tx, icon / capBig * 0.86f, 6f, true)
    val inset = (icon - cap(size, true)) / 2f
    text(text, tx, y + inset, size, cfg.textColor, big = true)
    return max(icon, cap(size, true) + descBig * size + inset)
}

/**
 * Opis pogody w całości: najpierw mniejsza czcionka, potem krótszy wariant, na końcu wielokropek.
 * Zwraca, gdzie kończy się opis (albo [y], gdy nie ma na niego miejsca).
 */
private fun ClockScene.drawDescription(x: Float, y: Float, w: Float, bottom: Float, weather: Weather?): Float {
    val smallest = minDescSize()
    val variants = descVariants(weather)
    val largest = if (pixel) 10f else H * 0.13f
    val sized = variants.map { it to fit(it, w, largest, smallest) }
    val (shown, size) = sized.firstOrNull { (v, s) -> width(v, s) <= w } ?: (variants.last() to smallest)
    RenderDebug.lastDesc = null
    if (y + cap(size) + size * 0.25f > bottom) return y
    val drawn = ellipsize(shown, size, w + 1f)
    RenderDebug.lastDesc = drawn
    val rainSoon = weather != null && cfg.showRain && weather.rainInMin >= 0
    text(drawn, x, y, size, if (rainSoon) 0xFF7AB8FF.toInt() else cfg.accentColor)
    return y + cap(size) + size * 0.25f + gapSmall()
}

/** Dolny blok liczony od dołu ([end]); nic nie wchodzi wyżej niż [top]. */
private fun ClockScene.drawBelow(x: Float, top: Float, w: Float, end: Float, wantMascot: Boolean, weather: Weather?) {
    fun fits(y: Float) = y >= top - 0.5f
    val forecastH = if (pixel) 19f else H * 0.36f
    val hours = weather?.takeIf { cfg.showWeather && cfg.showForecast && it.slots.isNotEmpty() && fits(end - forecastH) }
    val art = if (wantMascot) Sprites.mascotArt(spec.mascot) else null
    val mascotW = 11f + 3f
    val beside = art != null && hours != null && w - mascotW >= 45f   // maskotka obok godzin
    var bottom = end
    if (hours != null) {
        drawForecast(hours, x, end - forecastH, if (beside) w - mascotW else w, forecastH)
        bottom = end - forecastH - gapSmall()
    }
    val sunH = if (pixel) max(7f, cap(minSmall)) else H * 0.13f
    val sunTop = bottom - sunH
    val sunW = if (cfg.showSun && fits(sunTop)) drawSunRow(weather, x, sunTop, if (wantMascot && hours == null) w - mascotW else w, sunH) else 0f
    if (art == null) return
    // bez godzin maskotka staje w rogu, obok wiersza ze słońcem
    val alone = hours == null && fits(end - art.body.h) && w - sunW >= art.body.w + 3f
    if (beside || alone) drawMascot(art, (x + w - art.body.w).toInt(), (end - art.body.h).toInt(), spec.mascot)
}

/** Pogoda w poziomym pasie (zegar nad albo pod nią): teraz z lewej, prognoza godzinowa z prawej. */
internal fun ClockScene.drawWeatherRow(x: Float, y: Float, w: Float, h: Float, weather: Weather?) {
    val fcOk = cfg.showForecast && weather != null && weather.slots.isNotEmpty()
    val gap = if (pixel) 3f else H * 0.05f
    val leftW = if (fcOk) w * 0.46f else w
    val sf = cfg.showForecast
    val ss = cfg.showSun
    cfg.showForecast = false
    if (fcOk) cfg.showSun = false
    try {
        drawRight(x, y, leftW, h, false, false, weather)
    } finally {
        cfg.showForecast = sf
        cfg.showSun = ss
    }
    if (fcOk) {
        val fh = min(h, if (pixel) 19f else H * 0.36f)
        drawForecast(weather!!, x + leftW + gap, y + (h - fh) / 2f, w - leftW - gap, fh)
    }
}

internal fun ClockScene.minDescSize(): Float = if (pixel && Fonts.gridSmall(cfg) > 0) minSmall else if (pixel) max(5.5f, minSmall * 0.7f) else minSmall * 0.8f

/** Warianty opisu pogody od najdłuższego do najkrótszego. */
internal fun ClockScene.descVariants(weather: Weather?): List<String> {
    val rain = if (weather != null && cfg.showRain) weather.rainInMin else -1
    return when {
        weather == null -> listOf("Pobieranie…")
        rain == 0 -> listOf("Pada teraz", "Pada")
        rain in 1..180 -> listOf("Deszcz za $rain min", "Deszcz: $rain min", "☂ $rain min")
        else -> listOf(WeatherCodes.describe(weather.code), WeatherCodes.short(weather.code), WeatherCodes.tiny(weather.code)).distinct()
    }
}

/** Szerokość potrzebna na najkrótszy wariant opisu w wygodnym rozmiarze (żeby niczego nie ucinać). */
internal fun ClockScene.descNeed(weather: Weather?, h: Float): Float {
    // kolumna poszerza się pod krótką nazwę („Pochmurno”); najkrótsza („Chmury”) to ostateczność
    val vs = descVariants(weather)
    val v = vs.getOrElse(1) { vs[0] }
    val size = if (pixel) max(minDescSize(), min(10f, h * 0.2f)) else max(minDescSize(), min(H * 0.13f, minSmall * 1.1f))
    return width(v, snapSize(size))
}

internal fun ClockScene.drawMascot(art: MascotArt, x: Int, y: Int, kind: Mascot) {
    val body = when (kind) {
        Mascot.CAT -> 0xFFFFF3E6.toInt()
        Mascot.BAT -> cfg.accent2Color
        else -> 0xFFFFFFFF.toInt()
    }
    val pal = mapOf('w' to body, 'b' to body)
    Sprites.draw(c, art.body, x, y, pal, fp, outlineCol)
    val dark = 0xFF2B1B3A.toInt()
    val m = mood()
    Sprites.drawFace(c, art, x, y, m, dark, cfg.accentColor, 0xFF59BDF0.toInt(), fp)
    if (m == Mood.SLEEPY) {
        Sprites.draw(c, Sprites.ZZZ, x + art.body.w - 2, y - 3, mapOf('t' to cfg.textColor), fp)
    }
}

internal fun ClockScene.drawForecast(wx: Weather, x: Float, y: Float, w: Float, h: Float) {
    val slots = wx.slots
    val n = slots.size
    val sw = w / n
    val ls = if (pixel) 6f else H * 0.1f
    val iconS = if (pixel) 7f else h * 0.38f
    for (i in 0 until n) {
        val s = slots[i]
        val cx = x + sw * i + sw / 2f
        val label = "${s.hour}h"
        val lw = width(label, ls)
        text(label, cx - lw / 2f, y, ls, cfg.accentColor)
        val iy = y + cap(ls) + (if (pixel) 1f else h * 0.04f)
        val ix = cx - iconS / 2f
        if (pixel) WeatherIcons.draw(c, fp, WeatherCodes.kind(s.code), s.isDay, ix, iy, iconS, null)
        else WeatherArt.draw(c, s.code, s.isDay, ix, iy, iconS)
        val ts = Format.temp(s.tempC, cfg.fahrenheit)
        val tw = width(ts, ls)
        text(ts, cx - tw / 2f, iy + iconS + (if (pixel) 1f else h * 0.04f), ls, cfg.textColor)
    }
}

/** Księżyc + wschód/zachód słońca (gdy brak miejsca: tylko najbliższe z nich). Zwraca zajętą szerokość. */
internal fun ClockScene.drawSunRow(weather: Weather?, x: Float, y: Float, w: Float, h: Float): Float {
    var cx = x
    val r = if (pixel) 3f else h * 0.45f
    drawMoon(cx + r, y + h / 2f, r, moonPhase(snap.nowMs))
    cx += r * 2f + 3f * u
    if (weather == null || weather.sunriseMin < 0 || weather.sunsetMin < 0) return cx - x

    val ts = if (pixel) minSmall else h * 0.8f
    val ty = y + (h - cap(ts)) / 2f
    val tri = if (pixel) 3f else h * 0.28f
    val a = Format.clock(weather.sunriseMin, cfg.use24h)
    val b = Format.clock(weather.sunsetMin, cfg.use24h)
    val one = tri * 2f + 2f * u
    val fullNeed = one + width(a, ts) + 4f * u + one + width(b, ts)

    if (cx + fullNeed - x <= w) {
        drawTriangle(cx + tri / 2f, y + h / 2f, tri, true, 0xFFFFB938.toInt())
        cx += tri + 2f * u
        cx += text(a, cx, ty, ts, cfg.textColor) + 4f * u
        drawTriangle(cx + tri / 2f, y + h / 2f, tri, false, cfg.accent2Color)
        cx += tri + 2f * u
        cx += text(b, cx, ty, ts, cfg.textColor)
    } else {
        // tylko najbliższe zdarzenie: wschód (przed nim lub po zachodzie) albo zachód
        val cal = Calendar.getInstance().apply { timeInMillis = snap.nowMs }
        val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val sunrise = nowMin < weather.sunriseMin || nowMin >= weather.sunsetMin
        val str = if (sunrise) a else b
        if (cx + one + width(str, ts) - x <= w) {
            drawTriangle(cx + tri / 2f, y + h / 2f, tri, sunrise, if (sunrise) 0xFFFFB938.toInt() else cfg.accent2Color)
            cx += tri + 2f * u
            cx += text(str, cx, ty, ts, cfg.textColor)
        }
    }
    return cx - x
}
