package com.pixelwidget.data.transit

import android.content.Context
import com.pixelwidget.core.Http
import java.io.File

/** Pobieranie paczek rozkładu: bieżącej, odłożonej na później i (gdy trzeba) paczki na dziś z archiwum ZTM. */
object TimetableDownload {
    private const val URL = "https://www.ztm.poznan.pl/pl/dla-deweloperow/getGTFSFile"
    /** Strony, na których ZTM publikuje listę paczek z datami (adres bywa zmieniany). */
    val LIST_URLS = listOf(
        "https://www.ztm.poznan.pl/otwarte-dane/gtfsfiles/", "https://www.ztm.poznan.pl/pl/dla-deweloperow/index",
        "https://www.ztm.poznan.pl/pl/dla-deweloperow", "https://www.ztm.poznan.pl/otwarte-dane/",
    )

    // daty rrrrmmdd; 0 = nie wiadomo / nie ma
    private const val FROM = "feedFrom"      // początek obecnej paczki
    private const val END = "feedEnd"        // koniec obecnej paczki
    private const val NEXT = "nextFrom"      // początek paczki odłożonej na później
    private const val AT = "staticAt"
    private const val ERROR = "staticErr"

    private fun prefs(ctx: Context) = ZtmPrefs.of(ctx)
    private fun today() = ServiceDay.ymd(System.currentTimeMillis())
    private fun coverage(f: File): Pair<Int, Int> = GtfsFile(f).use { it.coverage() }
    /** Prosto na dysk — paczka ma ok. 11 MB. */
    private fun fetch(url: String, to: File) = Http.open(url, readMs = 30_000) { r -> to.outputStream().use { r.stream.copyTo(it, 64 * 1024) } }
    private fun replace(from: File, to: File) { if (!from.renameTo(to)) { to.delete(); from.renameTo(to) } }

    /** Czy obecny rozkład nie obejmuje dzisiejszego dnia (wtedy odjazdy byłyby puste — trzeba pobrać właściwy). */
    fun missesToday(ctx: Context): Boolean {
        if (!Timetable.zipFile(ctx).exists()) return MyStops.all(ctx).isNotEmpty()
        var from = prefs(ctx).getInt(FROM, 0)
        if (from == 0) {
            // paczka pobrana przez starszą wersję: policz raz jej zakres dat
            from = try { coverage(Timetable.zipFile(ctx)).first } catch (_: Throwable) { -1 }
            prefs(ctx).edit().putInt(FROM, from).apply()
        }
        val to = prefs(ctx).getInt(END, 0)
        return (from > 0 && today() < from) || (to > 0 && today() > to)
    }

    /** Czy pora odświeżyć rozkład (paczka obejmuje ok. 2 tygodnie i jest wydawana co kilka dni). */
    fun isDue(ctx: Context): Boolean {
        val p = prefs(ctx)
        if (MyStops.all(ctx).isEmpty() && !p.getBoolean("planner", false)) return false
        val at = p.getLong(AT, 0L)
        return at == 0L || System.currentTimeMillis() - at > 4 * 86400_000L || p.getInt(END, 0) in 1..today() + 1 || p.getInt(NEXT, 0) in 1..today() || missesToday(ctx)
    }

    /** Pobiera i przetwarza rozkład (blokuje, do minuty); zwraca opis błędu albo null. */
    fun download(ctx: Context, progress: (String) -> Unit = {}): String? = try {
        if (switchToNext(ctx, progress)) null else downloadNewest(ctx, progress)
    } catch (t: Throwable) {
        Http.explain(t).also { prefs(ctx).edit().putString(ERROR, it).apply() }
    }

    /** Odłożona paczka właśnie zaczęła obowiązywać — przełącz bez pobierania. */
    private fun switchToNext(ctx: Context, progress: (String) -> Unit): Boolean {
        val next = Timetable.nextZipFile(ctx)
        val from = prefs(ctx).getInt(NEXT, 0)
        if (!next.exists() || from !in 1..today()) return false
        progress("Przełączam na nowy rozkład ZTM…")
        replace(next, Timetable.zipFile(ctx))
        prefs(ctx).edit().putInt(FROM, from).putInt(NEXT, 0).apply()
        return GtfsImport.run(ctx, progress) == null
    }

    private fun downloadNewest(ctx: Context, progress: (String) -> Unit): String? {
        progress("Pobieram rozkład ZTM…")
        val current = Timetable.zipFile(ctx)
        val tmp = File(Timetable.dir(ctx), "gtfs.tmp")
        fetch(URL, tmp)
        val from = coverage(tmp).first   // przy okazji sprawdza, czy to poprawny zip
        if (from > today()) {
            // nowa paczka jeszcze nie obowiązuje: odłóż ją i przełącz się na nią w dniu jej startu, a na dziś zostaw obecną…
            if (current.exists() && !missesToday(ctx)) { keepForLater(ctx, tmp, from); return null }
            // …albo weź paczkę na dziś z archiwum ZTM
            progress("Szukam rozkładu na dziś…")
            val forToday = try { fromArchive(ctx, today()) } catch (_: Throwable) { null }
            if (forToday != null) {
                keepForLater(ctx, tmp, from)
                replace(forToday, current)
                prefs(ctx).edit().putInt(FROM, coverage(current).first).apply()
                return GtfsImport.run(ctx, progress)
            }
        }
        replace(tmp, current)
        prefs(ctx).edit().putInt(FROM, from).putInt(NEXT, 0).apply()
        val err = GtfsImport.run(ctx, progress)
        if (err == null && from > today()) prefs(ctx).edit()
            .putString(ERROR, "rozkład ZTM obowiązuje dopiero od %d.%02d — dziś pokazuję rozkład z podobnego dnia".format(from % 100, from / 100 % 100)).apply()
        return err
    }

    private fun keepForLater(ctx: Context, zip: File, from: Int) {
        replace(zip, Timetable.nextZipFile(ctx))
        prefs(ctx).edit().putInt(NEXT, from).putLong(AT, System.currentTimeMillis()).remove(ERROR).apply()
    }

    /** Nazwy paczek z listy plików ZTM („20261215_20261222.zip”), które obejmują [day]; od najnowszej. */
    internal fun feedsFor(html: String, day: Int): List<String> = Regex("(20\\d{6})_(20\\d{6})\\.zip").findAll(html)
        .filter { val (a, b) = it.destructured; day in a.toInt()..b.toInt() }.map { it.value }.distinct().sortedDescending().toList()

    /** Paczka z archiwum ZTM obejmująca [day] albo null. */
    private fun fromArchive(ctx: Context, day: Int): File? {
        val names = LIST_URLS.firstNotNullOfOrNull { url -> try { feedsFor(Http.text(url), day).ifEmpty { null } } catch (_: Throwable) { null } } ?: return null
        val file = File(Timetable.dir(ctx), "gtfs_day.tmp")
        return names.take(2).firstNotNullOfOrNull { name ->
            try { fetch("$URL/?file=$name", file); coverage(file).let { (a, b) -> file.takeIf { day in a..b } } } catch (_: Throwable) { null }
        }
    }
}
