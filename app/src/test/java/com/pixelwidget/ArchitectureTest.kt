package com.pixelwidget

import com.pixelwidget.nav.Screen
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pilnuje porządku w kodzie (opis: docs/ARCHITEKTURA.md): warstwy zależą tylko „w dół”, ekrany nie znają się nawzajem,
 * a nazwy klas zapamiętane przez Androida (widgety na pulpicie, dostęp do powiadomień, skróty) się nie zmieniają.
 */
class ArchitectureTest {
    private val src = File("src/main/java/com/pixelwidget")
    private val files = src.walkTopDown().filter { it.extension == "kt" }.toList()
    private val manifest = File("src/main/AndroidManifest.xml").readText()

    private val rank = mapOf("core" to 0, "data" to 1, "domain" to 2, "nav" to 3, "widget" to 4, "system" to 4, "ui" to 5)
    private val import = Regex("^import com\\.pixelwidget\\.(?:((?:[a-z]\\w*\\.)*[a-z]\\w*)\\.)?([A-Z]\\w*)", RegexOption.MULTILINE)

    private fun pkg(f: File) = f.parentFile!!.relativeTo(src).path.replace(File.separatorChar, '.')

    @Test fun layersDependOnlyDownwards() {
        val bad = ArrayList<String>()
        for (f in files) {
            val from = pkg(f)
            if (from.isEmpty()) continue
            for (m in import.findAll(f.readText())) {
                val (to, cls) = m.destructured
                if (cls == "R" || to == "shell") continue
                if (to.isEmpty()) { bad += "${f.name} ($from) → klasa główna $cls"; continue }
                if (rank.getValue(to.substringBefore('.')) > rank.getValue(from.substringBefore('.'))) bad += "${f.name} ($from) → $to.$cls"
                // ekran może używać: wspólnego ui.kit, swoich podpakietów i pakietu, którego jest częścią
                if (from.startsWith("ui.") && to.startsWith("ui.") && to != "ui.kit" && !to.startsWith(from) && !from.startsWith(to)) bad += "${f.name}: ekran $from → ekran $to"
            }
        }
        assertEquals("Zależności pod prąd:\n" + bad.joinToString("\n"), 0, bad.size)
    }

    @Test fun onlyOnePlaceTalksToTheInternet() {
        val bad = files.filter { it.name != "Http.kt" && "openConnection(" in it.readText() }
        assertTrue("Użyj core.Http: " + bad.joinToString { it.name }, bad.isEmpty())
    }

    @Test fun rootPackageHoldsOnlyNamesKnownToAndroid() =
        assertEquals(setOf("App.kt", "MediaListener.kt", "TileServices.kt", "WeatherWorker.kt", "WidgetProviders.kt"), files.filter { pkg(it).isEmpty() }.map { it.name }.toSet())

    /** Android pamięta te nazwy: zmiana = widgety znikają z pulpitu, zgoda na powiadomienia przepada. */
    @Test fun namesRememberedByAndroidStay() {
        val names = listOf(
            "WidgetProvider", "ClockMochiWidgetProvider", "PanelWidgetProvider", "MochiWidgetProvider", "WeatherWidgetProvider", "DayWidgetProvider", "WeekWidgetProvider",
            "TasksWidgetProvider", "BatteryWidgetProvider", "MusicWidgetProvider", "TilesWidgetProvider", "TileWidgetProvider", "GuardWidgetProvider",
        )
        val code = files.filter { pkg(it).isEmpty() }.joinToString("\n") { it.readText() }
        for (n in names + listOf("DictTileService", "ScreenRecTileService")) {
            assertTrue("Brak klasy com.pixelwidget.$n", Regex("class $n\\b").containsMatchIn(code))
            assertTrue("Brak w manifeście: .$n", "\".$n\"" in manifest)
        }
        // dostęp do powiadomień jest tylko w wersji pełnej, z osobnym manifestem
        assertTrue(Regex("class MediaListener\\b").containsMatchIn(code) && ".MediaListener\"" in File("src/full/AndroidManifest.xml").readText())
        assertTrue(Regex("class WeatherWorker\\b").containsMatchIn(code))
    }

    @Test fun everyScreenExistsAndIsRegistered() {
        for (s in com.pixelwidget.nav.Screen.values()) {
            val path = s.className.removePrefix("com.pixelwidget.")
            assertTrue("Brak pliku: $path", File(src, path.replace('.', '/') + ".kt").exists())
            assertTrue("Brak w manifeście: $path", "\".$path\"" in manifest)
        }
    }
}
