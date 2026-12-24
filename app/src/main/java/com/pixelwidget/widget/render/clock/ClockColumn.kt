package com.pixelwidget.widget.render.clock

import android.graphics.Paint
import com.pixelwidget.core.Format
import com.pixelwidget.widget.render.ClockPlacement
import com.pixelwidget.widget.render.RenderDebug
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Kolumna zegara: godzina, data, pasek informacji (bateria, budzik, wydarzenie) i urządzenia Bluetooth.
 * Najpierw zbiera teksty, potem dobiera rozmiary tak, żeby wszystko się zmieściło ([fitAll]), na końcu rysuje.
 */
internal class ClockColumn(
    private val s: ClockScene, private val x: Float, private val y: Float, private val w: Float, private val h: Float, private val compact: Boolean,
) {
    private class Chip(val icon: Int, val text: String, val color: Int)

    private companion object {
        const val BATTERY = 0
        const val ALARM = 1
        const val EVENT = 2
        const val MIN_TIME = 6f
    }

    private val cfg = s.cfg
    private val snap = s.snap
    private val u = s.u

    // ---------- teksty ----------

    private val now = Calendar.getInstance().apply { timeInMillis = snap.nowMs }
    private val hour = now.get(Calendar.HOUR_OF_DAY)
    private val timeText = if (cfg.use24h) String.format(Locale.US, "%02d:%02d", hour, now.get(Calendar.MINUTE))
        else String.format(Locale.US, "%d:%02d", if (hour % 12 == 0) 12 else hour % 12, now.get(Calendar.MINUTE))
    private val suffix = if (cfg.use24h || s.nativeClock) "" else if (hour < 12) "AM" else "PM"

    /** Zapisy daty od najdłuższego; pokazujemy pierwszy, który mieści się w kolumnie. */
    private val dateFormats = when {
        !cfg.showDate -> emptyList()
        cfg.dateFull -> listOf("EEEE, d MMMM", "EEE, d MMM", "d MMM")
        else -> listOf("EEE, d MMM", "d MMM")
    }
    private val dateTexts = dateFormats.map { SimpleDateFormat(it, s.locale).format(Date(snap.nowMs)) }
    /** Natywna data zmienia się bez nas, więc mierzymy najszerszą w roku. */
    private val dateMeasure = if (s.nativeClock) dateFormats.map { widestDate(it) } else dateTexts
    private var dateIdx = 0

    private val chips = if (compact) mutableListOf() else mutableListOf<Chip>().apply {
        if (cfg.showBattery && snap.battery >= 0) add(Chip(BATTERY, "${snap.battery}%" + (if (snap.charging) "+" else ""), when {
            snap.charging -> cfg.accent2Color
            snap.battery <= 15 -> 0xFFFF4D5E.toInt()
            snap.battery <= 30 -> 0xFFFFC043.toInt()
            else -> cfg.accentColor
        }))
        if (cfg.showAlarm && snap.alarmAt > 0) {
            val day = if (Format.sameDay(snap.alarmAt, snap.nowMs)) "" else SimpleDateFormat("EEE ", s.locale).format(Date(snap.alarmAt))
            add(Chip(ALARM, day + Format.clock(snap.alarmAt, cfg.use24h), cfg.textColor))
        }
        if (cfg.showEvent && snap.eventTitle != null && snap.eventAt > 0)
            add(Chip(EVENT, Format.clock(snap.eventAt, cfg.use24h) + " " + snap.eventTitle, cfg.textColor))
    }

    private val accessories = if (!compact && cfg.showBtBattery) snap.bt.take(4) else emptyList()

    private fun widestDate(format: String): String {
        val f = SimpleDateFormat(format, s.locale)
        val day = Calendar.getInstance().apply { set(2026, 0, 1, 12, 0, 0) }
        return List(122) { f.format(day.time).also { day.add(Calendar.DAY_OF_YEAR, 3) } }.maxBy { s.width(it, 20f) }
    }

    /** Natywna godzina też zmienia się sama: najszersza możliwa (cyfry bywają różnej szerokości, np. Jersey 10). */
    private fun widestTime(): String {
        if (!s.nativeClock) return timeText
        val d = (0..9).maxBy { s.width(it.toString(), 20f, true) }
        return "$d$d:$d$d"
    }

    // ---------- rozmiary ----------

    private var timeSize = 0f
    private var dateSize = 0f
    private var chipSize = 0f
    /** Urządzenia Bluetooth w osobnym wierszu (inaczej na końcu paska z baterią). */
    private var accessoryRow = false

    private fun startTimeSize(): Float {
        val scale = cfg.clockScale / 100f
        // powyżej 100% godzina może zająć więcej wysokości (i dostaje szerszą kolumnę), poniżej — jest po prostu mniejsza
        val maxH = min(h * 0.8f, (if (chips.isEmpty()) h * 0.62f else h * 0.50f) * max(1f, scale))
        val size = s.fit(widestTime(), w * (if (suffix.isNotEmpty()) 0.82f else 1f), maxH / s.capBig, MIN_TIME, true)
        return if (scale < 1f) max(MIN_TIME, s.snapSize(size * scale, true)) else size
    }

    /** Rozmiar daty przy danej wielkości godziny; ustala też, który zapis daty pokazać. */
    private fun pickDate(time: Float): Float {
        if (dateFormats.isEmpty()) return s.minSmall
        val wanted = max(s.minSmall, min(time * 0.38f, if (s.pixel) 12f else s.H * 0.2f))
        for ((i, text) in dateMeasure.withIndex()) {
            val size = s.fit(text, w, wanted, s.minSmall)
            if (s.width(text, size) <= w + 0.5f) { dateIdx = i; return size }
        }
        dateIdx = dateFormats.lastIndex
        return s.minSmall
    }

    /** Ikona baterii jest szersza niż kwadrat (obrys + czubek): liczymy ją w całości, żeby pasek się nie ucinał. */
    private fun iconWidth(size: Float) = if (s.pixel) 7f else size * 1.1f + u

    /** Szerokość całego paska (wydarzenie liczone najwyżej jako połowa szerokości). */
    private fun chipsWidth(size: Float): Float = 5f * u * (chips.size - 1) + chips.sumOf { chip ->
        val text = s.width(chip.text, size)
        (iconWidth(size) + 2f * u + if (chip.icon == EVENT) min(text, w * 0.5f) else text).toDouble()
    }.toFloat()

    private fun pickChips(date: Float): Float {
        var size = max(s.minSmall, date * 0.92f)
        if (chips.isEmpty()) return size
        var tries = 0
        while (chipsWidth(size) > w && size > s.minSmall && tries++ < 20) size = max(s.minSmall, s.snapSize(size - 1f))
        // nadal za szeroko: budzik bez dnia tygodnia („05:30” zamiast „śr. 05:…”)
        val alarm = chips.indexOfFirst { it.icon == ALARM }
        if (alarm >= 0 && chipsWidth(size) > w) chips[alarm] = Chip(ALARM, Format.clock(snap.alarmAt, cfg.use24h), chips[alarm].color)
        return size
    }

    private fun rowHeight() = max(s.cap(chipSize), if (s.pixel) 7f else chipSize)

    private fun totalHeight(): Float {
        var sum = s.cap(timeSize, true) + s.descBig * timeSize
        if (dateFormats.isNotEmpty()) sum += s.gapSmall() + timeSize * 0.06f + s.cap(dateSize) + dateSize * 0.28f
        if (chips.isNotEmpty()) sum += s.gapSmall() + rowHeight() + 1f
        if (accessoryRow) sum += s.gapSmall() + rowHeight() + 1f
        return sum
    }

    private fun sizesFor(time: Float) { timeSize = time; dateSize = pickDate(time); chipSize = pickChips(dateSize) }

    /** Zmniejsza godzinę (a za nią resztę), aż kolumna zmieści się w wysokości. */
    private fun fitAll(start: Float) {
        sizesFor(start)
        var tries = 0
        while (totalHeight() > h && timeSize > MIN_TIME && tries++ < 10) sizesFor(s.snapSize(timeSize * 0.9f, true))
    }

    private fun measure() {
        val start = startTimeSize()
        fitAll(start)
        if (accessories.isEmpty()) return
        // osobny wiersz urządzeń nie może zbytnio zmniejszyć godziny (najważniejsza na widgecie)
        val without = timeSize
        accessoryRow = true
        fitAll(start)
        if (timeSize < without * 0.66f) { accessoryRow = false; fitAll(start) }
    }

    // ---------- rysowanie ----------

    fun draw() {
        measure()
        RenderDebug.clockColRight = (x + w) * s.scale
        RenderDebug.accShown = 0
        val free = max(0f, h - totalHeight())
        val top = y + when (cfg.clockAlign) { "top" -> 0f; "bottom" -> free; else -> free / 2f }
        val dateTop = top + s.cap(timeSize, true) + s.descBig * timeSize +
            // odstęp rośnie z wielkością godziny, żeby data nie dotykała cyfr
            (if (dateFormats.isEmpty()) 0f else s.gapSmall() + timeSize * 0.06f)
        if (s.nativeClock) placeNative(top, dateTop) else {
            val tw = s.text(timeText, x, top, timeSize, cfg.textColor, big = true)
            if (suffix.isNotEmpty()) s.text(suffix, x + tw + 2f * u, top, max(s.minSmall, s.snapSize(timeSize * 0.3f)), cfg.accentColor)
            if (dateFormats.isNotEmpty()) s.text(s.ellipsize(dateTexts[dateIdx], dateSize, w), x, dateTop, dateSize, cfg.accentColor)
        }
        var cy = if (dateFormats.isEmpty()) dateTop else dateTop + s.cap(dateSize) + dateSize * 0.28f
        if (chips.isNotEmpty()) {
            cy += s.gapSmall()
            drawChips(cy)
            cy += rowHeight() + 1f
        }
        if (accessoryRow) s.drawAccessories(accessories, x, cy + s.gapSmall(), w, chipSize)
    }

    /** Godzinę i datę narysuje system (TextClock) — podajemy tylko położenie w pikselach bitmapy. */
    private fun placeNative(timeTop: Float, dateTop: Float) {
        val k = s.scale.toFloat()
        fun top(paint: Paint, size: Float, at: Float, capRatio: Float): Int {
            paint.textSize = size * k
            return Math.round(at * k + paint.ascent() + capRatio * size * k)
        }
        val hasDate = dateFormats.isNotEmpty()
        s.placement = ClockPlacement(
            timeSizePx = timeSize * k, timeLeft = Math.round(x * k), timeTop = top(s.p, timeSize, timeTop, s.capBig),
            timeFormat = if (cfg.use24h) "HH:mm" else "h:mm", timeColor = cfg.textColor,
            dateVisible = hasDate, dateSizePx = dateSize * k,
            dateLeft = if (hasDate) Math.round(x * k) else 0, dateTop = if (hasDate) top(s.pSmall, dateSize, dateTop, s.capSmallRatio) else 0,
            dateFormat = dateFormats.getOrElse(dateIdx) { "d MMM" }, dateColor = cfg.accentColor,
        )
    }

    private fun drawChips(top: Float) {
        val rowH = rowHeight()
        val iconW = iconWidth(chipSize)
        var cx = x
        for (chip in chips) {
            val room = x + w - cx - iconW - 2f * u
            if (room < chipSize * 2f) break
            val label = s.ellipsize(chip.text, chipSize, room)
            if (label.isEmpty()) break
            s.drawChipIcon(chip.icon, cx, top, rowH, chip.color, chipSize)
            cx += iconW + 2f * u
            cx += s.text(label, cx, top + (rowH - s.cap(chipSize)) / 2f, chipSize, chip.color) + 5f * u
        }
        // brak miejsca na osobny wiersz: urządzenia na końcu paska (jeśli zmieszczą się bez nazw)
        if (!accessoryRow && accessories.isNotEmpty()) s.drawAccessories(accessories, cx + 2f * u, top, x + w - cx - 2f * u, chipSize)
    }
}
