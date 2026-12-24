package com.pixelwidget.data.transit

import java.io.BufferedReader
import java.io.Closeable
import java.io.File
import java.io.InputStreamReader
import java.util.zip.ZipFile

/** Paczka GTFS (zip z plikami CSV). */
internal class GtfsFile(file: File) : Closeable {
    private val zip = ZipFile(file)

    override fun close() = zip.close()

    /** Bieżący wiersz tabeli: wartość kolumny po nazwie (brak = pusty tekst). */
    class Row(private val header: Map<String, Int>) {
        internal var values: List<String> = emptyList()
        operator fun get(column: String): String = header[column]?.let { values.getOrNull(it) } ?: ""
        fun int(column: String): Int? = get(column).toIntOrNull()
        fun double(column: String): Double = get(column).toDoubleOrNull() ?: 0.0

        /** Godzina „25:10:00” w sekundach od początku doby rozkładowej (może przekraczać 24 h); −1 = brak. */
        fun seconds(column: String): Int {
            val a = get(column).trim().split(':')
            if (a.size < 2) return -1
            return (a[0].toIntOrNull() ?: return -1) * 3600 + (a[1].toIntOrNull() ?: 0) * 60 + (a.getOrNull(2)?.toIntOrNull() ?: 0)
        }
    }

    /** Czyta tabelę [name] wiersz po wierszu (obiekt wiersza jest wspólny — nie przechowywać). Brak tabeli = nic. */
    fun rows(name: String, each: (Row) -> Unit) {
        val entry = zip.getEntry(name) ?: return
        BufferedReader(InputStreamReader(zip.getInputStream(entry), Charsets.UTF_8), 1 shl 16).use { reader ->
            val header = split(reader.readLine()?.removePrefix("\uFEFF") ?: return)
            val row = Row(header.withIndex().associate { (i, s) -> s.trim() to i })
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) continue
                row.values = split(line)
                each(row)
            }
        }
    }

    /** Zakres dat, w których paczka obowiązuje (rrrrmmdd); 0 = brak danych. */
    fun coverage(): Pair<Int, Int> {
        var first = Int.MAX_VALUE
        var last = 0
        rows("calendar.txt") { r ->
            r.int("start_date")?.let { first = minOf(first, it) }
            r.int("end_date")?.let { last = maxOf(last, it) }
        }
        rows("calendar_dates.txt") { r ->
            if (r["exception_type"] == "1") r.int("date")?.let { first = minOf(first, it); last = maxOf(last, it) }
        }
        return (if (first == Int.MAX_VALUE) 0 else first) to last
    }

    private fun split(line: String): List<String> {
        if ('"' !in line) return line.split(',')
        val out = ArrayList<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                quoted && ch == '"' && line.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
                ch == '"' -> quoted = !quoted
                ch == ',' && !quoted -> { out += cell.toString(); cell.setLength(0) }
                else -> cell.append(ch)
            }
            i++
        }
        out += cell.toString()
        return out
    }
}
