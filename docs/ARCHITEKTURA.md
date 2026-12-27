# Architektura Pixel Widget

Podział według [zaleceń Androida](https://developer.android.com/topic/architecture): interfejs oddzielony od danych,
jedno źródło prawdy dla każdego rodzaju danych, zależności tylko w jedną stronę. Pilnuje tego test
`ArchitectureTest` — złamanie zasady zatrzymuje wydanie.

## Warstwy

```
ui  ──────────────┐            ekrany (każdy we własnym pakiecie)
widget   system ──┤            widgety · usługi, powiadomienia, nagrywanie, strażnik
nav ──────────────┤            lista ekranów i wejść do nich
domain ───────────┤            zasady bez interfejsu: „Dziś”, wnioski z pogody, Mochi
data ─────────────┤            repozytoria: pogoda, ZTM, wiadomości, zadania, kalendarz, SSH, ustawienia
core ─────────────┘            sieć, formaty, kolory, tekst, emulator terminala
```

Pakiet może używać tylko tych, które są niżej na liście (`widget` i `system` są na tym samym poziomie).

| Pakiet | Co zawiera |
|---|---|
| `com.pixelwidget` | wyłącznie klasy, których nazwy zapamiętał Android: widgety, `MediaListener`, kafelki, `WeatherWorker`, `App` |
| `core` | `Http` (jedyny klient sieci), `Format` (daty, liczby, rozmiary), `Text`, `Colors`, `GeoFix`, `WidgetRefresh` |
| `data.weather` | `WeatherRepo` + `ForecastParser` (widgety), `WeatherDetailRepo` (ekran pogody), `Locator`, `OtherPlaces` |
| `data.transit` | `TimetableDownload` → `GtfsImport` → `Timetable`; `LiveData`; `Departures`; `Planner` + `Raptor` (trasy) |
| `data.news` | `NewsRepository`, `Rss`, `Article` (czytnik), `Wikipedia`, `DailyFacts`, `NewsSources` |
| `data.settings` | `Config`, `Themes`, układ klocków, `Arrangement` (listy „włącz i ułóż”) |
| `data.ssh`, `data.tasks`, `data.calendar`, `data.device`, `data.recording` | po jednym temacie |
| `data.notif` | reguły powiadomień: `NotifEngine` (dopasowanie i decyzja, bez Androida), `NotifStore`, `NotifHistory` (baza poza kopiami) |
| `domain` | `Today` + `TodayLines`, `WeatherFacts`; `domain.mochi`: `MochiMind` (co robi), `MochiTalk` + `MochiTopics` (co mówi) |
| `nav` | `Screen`, `Nav`, `Extra` — niższe warstwy otwierają ekrany po nazwie, nie znając ich klas |
| `widget` | `Updater` (kolejność prac), `WidgetViews` (RemoteViews), `WidgetSizes`, `WidgetTicker` |
| `widget.render` | rysowanie; `render.blocks` — jeden plik na rodzinę klocków, `render.clock` — widget zegara |
| `system` | `KeepAliveService`, `AppGuard` (strażnik), aktualizacje; `system.recording` — nagrywanie; `system.notif` — `NotifRunner` wykonuje reguły dla powiadomień z `MediaListener` |
| `ui.kit` | wspólne kontrolki: `Ui`, `Form`, okna wyboru |

## Jak zbudowany jest duży ekran

Pogoda, komunikacja i ustawienia mają tę samą budowę:

- `XState` — co ekran pokazuje (dane, wybrana zakładka),
- `XActivity` — cykl życia, uprawnienia, `build()` składający ekran ze stanu,
- `XPart` i klasy pochodne — po jednej na kartę albo widok,
- własne rysowane widoki w podpakiecie `views`.

## Gdzie co dopisać

| Chcę… | Miejsce |
|---|---|
| nowy klocek widgetu | `BlockType` + funkcja `BlockScope.nazwa()` w `widget.render.blocks` + wiersz w `BlockRenderer.draw` |
| nowe zdanie w „Dziś” | `Today.ALL` + funkcja w `TodayLines` |
| nową kategorię wypowiedzi Mochi | `TalkPrefs` + funkcja w `MochiTopics` |
| nową reakcję Mochi | funkcja w `MochiMind` i miejsce w kolejności w `decide()` |
| nową kartę pogody | `WxUi.SECTIONS` + funkcja w jednej z klas `*Cards` |
| nową grę | klasa pochodna `Game` |
| nową akcję reguły powiadomień | pole w `NotifRule` + decyzja w `NotifEngine.decide` + wykonanie w `NotifRunner.act` + kontrolka w `RuleEditor` |
| nowe źródło wiadomości | wiersz w `NewsSources` |
| nowe pobieranie z sieci | repozytorium w `data`, przez `core.Http` |

## Zasady

- **Nie zmieniać nazw klas z pakietu głównego** ani nazw plików ustawień — widgety zniknęłyby z pulpitu, a ustawienia przepadły.
- Stare nazwy ekranów są w manifeście jako `activity-alias` (przypięte skróty nadal działają).
- Sieć i pliki poza wątkiem interfejsu; funkcje, które blokują, mają to w opisie.
- Test najpierw sprawdza zasady (JVM), potem ekrany, widgety i SSH na emulatorze Androida 8 i 14, dopiero potem powstaje wydanie.
