# Pixel Widget

Zestaw widgetów dla Androida w stylu pixel art (i nie tylko), w jednej aplikacji. Każdy widget ma własny motyw i ustawienia.

| Widget | Co pokazuje |
|---|---|
| **Zegar** (4×2) | godzina i data (natywny zegar, nigdy nie staje), pogoda, prognoza, ostrzeżenie „deszcz za … min”, bateria, budzik, wydarzenie, księżyc, wschód/zachód. Zegar po lewej albo po prawej, akcję dotknięcia każdej strony wybierasz sam. |
| **Panel z Mochi** (4×5, 4×6) | duży panel na osobny ekran: zegar, animowany Mochi w pokoju, pogoda na 6 godzin z jakością powietrza, plan dnia z kalendarza, bateria / kroki / czas przed ekranem / postęp dnia / tydzień, muzyka z okładką i przyciskami, lista zadań do odhaczania, latarka i 5 skrótów do aplikacji (ikony jako pixel art). |
| **Mochi** (2×2) | sam Mochi w pokoju z oknem; dotknięcie = głaskanie, miska = karmienie. |
| **Pogoda** (4×2) | teraz, odczuwalna, wiatr, wilgotność, jakość powietrza, UV, godziny i kolejne dni. |

### Widgety z klocków (nowość)

Panel, Plan dnia, Tydzień, Zadania i notatki, Baterie, Muzyka, Kafelki skrótów i Kafelek 1×1 są składane z **klocków na siatce 4×8**. W ustawieniach widgetu: „Edytuj układ” (przeciąganie, zmiana rozmiaru rogiem, usuwanie) albo „Wczytaj gotowy układ” (Panel z Mochi, Mój dzień, Tydzień, Pulpit, Minimal…). Klocki: zegar, Mochi, kartka z kalendarza, pogoda teraz / godzinowa / na dni, opady na 2 h (co 15 min), plan dnia, tydzień, zadania, notatki, statystyki, baterie (telefon + Bluetooth), muzyka, kafelki. Styl kart: szkło, pełne, obrys, brak albo wg motywu; zaokrąglenia; motyw **Material You** bierze kolory z tapety.

- **Kafelki skrótów:** ikona (ponad 2000 ikon Material zamienianych w pixel art, sprite'y gotyckie/kawaii, Mochi albo ikona aplikacji), akcja (aplikacja, strona, numer, SMS, mapy, ekran ustawień, własny link np. `spotify:playlist:…`, latarka, Mochi, nowa notatka/zadanie), podpis i kolor.
- **Kalendarze:** Google i Microsoft (Outlook → Ustawienia → konto → Kalendarz → „Synchronizuj kalendarze”); wybierasz, które pokazywać. Tydzień ma strzałki ‹ ›, dotknięcie dnia lub wydarzenia otwiera kalendarz.
- **Zadania:** lista w telefonie albo **Google Tasks** (odhaczanie i dodawanie z widgetu).
- **Notatki:** zapis do **Google Keep** i/lub do **Google Tasks** (lista „Notatki”) — każde można włączyć osobno. Keep nie udostępnia notatek do odczytu dla kont prywatnych, więc widget pokazuje notatki z telefonu lub z Google Tasks.
- **Baterie Bluetooth:** słuchawki zwykle podają baterię, zegarki zależnie od modelu (uprawnienie „Urządzenia w pobliżu”).

**Google Tasks — jednorazowa konfiguracja** (aplikacja jest spoza Sklepu, więc potrzebuje własnego identyfikatora): console.cloud.google.com → nowy projekt → włącz „Google Tasks API” → Ekran zgody OAuth (Zewnętrzny, dodaj swój Gmail jako użytkownika testowego) → Dane logowania → identyfikator klienta OAuth typu **Android**: pakiet `com.pixelwidget`, SHA-1 `88:DC:19:44:FA:84:1B:67:18:2E:A2:E0:28:EE:62:E1:12:89:82:98` → w aplikacji „Połącz z Google”.

**Mochi i ruch telefonu:** po włączeniu „Mochi reaguje na ruch telefonu” Mochi na widgecie zjeżdża w stronę przechylenia, odbija się od ścian, podskakuje po podrzuceniu, po potrząśnięciu ma zawroty głowy, do góry nogami trzyma się sufitu, a przy spadku telefonu krzyczy. **Pokój Mochi** w aplikacji ma pełną fizykę (60 kl./s): łapiesz go palcem i rzucasz, piłka do zabawy, jedzenie do miski, światło. **Garderoba:** imię, futerko (7 kolorów, w tym czarne gotyckie), czapka, okulary, szalik, kokardka.

**Mochi** to maskotka z projektu panelu Display (ten sam wygląd co `draw_mochi`), przeniesiona na telefon. Animuje się klatkami przełączanymi przez launcher, więc rusza się nawet wtedy, gdy aplikacja śpi. Reaguje na:
- porę dnia: rano macha, w południe je, wieczorem ziewa, w nocy śpi pod kocykiem albo mówi „Go to bed!”,
- pogodę: parasol w deszczu, szalik na mrozie, okulary w upale, kocyk przy burzy,
- muzykę: tańczy w słuchawkach, a przy rocku i metalu (ponad 1000 kapel z `mochi_bands.py`) dostaje fryzurę i strój gatunku, pokazuje rogi i macha głową,
- baterię, wydarzenia za chwilę, liczbę powiadomień, kroki i czas przed ekranem,
- święta i dni tygodnia (Mikołaj, Halloween, piątkowa imprezka, „mondays…”),
- dotyk: głaskanie (serduszka, rośnie poziom) i karmienie (głód rośnie z czasem).

Pozostałe:
- **Motywy:** Goth Sweet, Kawaii Pixel, Dark Goth Kawaii, Sakura Pixel, Pixel Retro (Game Boy), Pixel Neon, Mochi (jak panel Display, czcionka Mochi Pixel), Nowoczesny (szkło) i Podstawowy.
- **Personalizacja:** kolory, przezroczystość, rozmiar zegara, czcionka (wbudowane albo własny `.ttf`/`.otf`), wygląd Mochi (słodki / gotycki).
- **Lokalizacja pogody wykrywana automatycznie** (przybliżona, z sieci), albo ręcznie.
- **Pogoda i powietrze:** [Open-Meteo](https://open-meteo.com/), bez klucza API i bez konta.

### Narzędzia: SSH, Wiadomości, Dziś

- **SSH:** własny terminal (kolory, vim/htop/tmux, gesty, zaznaczanie), profile serwerów, szybkie połączenie (`jan@serwer:2222`), zapisane komendy z polami `{nazwa}` i przyciskiem na kafelku, klucze Ed25519/RSA, pliki (SFTP), przekierowania portów, stan serwera, budzenie przez sieć (WOL). Hasła i klucze są zaszyfrowane kluczem z Android Keystore, nie trafiają do kopii zapasowej, a przy zmianie klucza serwera aplikacja ostrzega.
- **Wiadomości:** kilka źródeł naraz, cały artykuł czytany w aplikacji (bez reklam i przekierowań), zapis na później bez internetu, czytanie na głos.
- **Dziś:** proste zdania zamiast tabelek (co ubrać, kiedy pada, najbliższy odjazd, czy w niedzielę otwarte sklepy, odliczania). Każdą informację można wyłączyć i przestawić; jest też klocek na widget.
- **Pogoda:** karty i kafelki do włączenia, wyłączenia i ułożenia, większy tekst, pogoda w innych miejscach.

### Reguły powiadomień (tylko wersja pełna)

Narzędzia → **Reguły powiadomień**. Każda reguła ma warunki (aplikacja, osoba, słowa, dni i godziny) i to, co ma się stać. Działa pierwsza pasująca od góry.

- **Dźwięk:** własny dźwięk i wibracja albo cisza; seria wiadomości z jednej rozmowy gra raz. Android odtwarza dźwięk aplikacji, zanim reguła go zobaczy, dlatego trzeba go **przejąć**: aplikację wyciszasz w systemie, a gra za nią Pixel Widget. Jeśli system go ubije, taka aplikacja milczy — ustaw autostart i baterię „Bez ograniczeń”.
- **Ukrywanie, odkładanie na później, przypominanie**, dopóki powiadomienie nie zniknie.
- **Automatyczna odpowiedź** przyciskiem „Odpowiedz” z powiadomienia; nie w grupach i nie częściej niż ustawisz. **Czytanie na głos**, domyślnie tylko na słuchawkach.
- **Historia** z wyszukiwarką: co przyszło (także skasowane), która reguła zadziałała i dlaczego. Dotknięcie wpisu tworzy z niego regułę. Baza jest tylko w telefonie, poza kopiami zapasowymi.
- Własne dźwięki, wibracje i czytanie respektują „Nie przeszkadzać”, wyciszenie telefonu i trwającą rozmowę.

### Ekran po lewej zamiast wiadomości i reklam (Xiaomi)

Przytrzymaj puste miejsce na ekranie głównym → Ustawienia ekranu głównego → wyłącz „Ekran po lewej” / „App Vault” / „Kanał Google”. Potem dodaj nową stronę ekranu z lewej i połóż na niej **Panel z Mochi**, rozciągnięty na 4×5 albo 4×6.

### Uprawnienia (wszystkie opcjonalne, przyciski w ustawieniach)

- **Lokalizacja:** pogoda tam, gdzie jesteś.
- **Kalendarz:** plan dnia i wydarzenia.
- **Muzyka:** przyciski sterują każdym odtwarzaczem (klawisze multimediów), a Mochi tańczy, gdy coś gra. Tytuł w wersji zwykłej pochodzi z rozgłoszeń odtwarzacza (w Spotify: Ustawienia → „Stan transmisji urządzenia”). W wersji pełnej, z dostępem do powiadomień, tytuł i okładka są z każdego odtwarzacza.
- **Aktywność fizyczna:** kroki (liczone, gdy włączony jest tryb niezawodny).
- **Dane o użyciu:** czas przed ekranem.

## Instalacja

1. Wejdź w **Releases** tego repozytorium, wybierz wydanie `latest` i pobierz **`PixelWidget.apk`**. Ta wersja instaluje się normalnie.
   - `PixelWidget-pelna.apk` ma dodatkowo dostęp do powiadomień: reguły powiadomień, tytuł i okładka z każdego odtwarzacza, licznik powiadomień. Play Protect blokuje instalację aplikacji spoza sklepu z tym uprawnieniem. Żeby ją zainstalować, wyłącz na chwilę Sklep Play → profil → Play Protect → ⚙ → „Skanuj aplikacje przy użyciu Play Protect”, zainstaluj i włącz z powrotem. Potem na Androidzie 13+: Informacje o aplikacji → ⋮ → „Zezwól na ustawienia z ograniczeniami”. Obie wersje instalują się na siebie.
2. Zainstaluj APK. Android poprosi o zgodę na instalację z nieznanych źródeł.
3. Przytrzymaj puste miejsce na ekranie głównym, wybierz **Widżety**, znajdź **Pixel Widget** i przeciągnij go na górę ekranu. Można go rozciągnąć.
4. Ustawienia otworzysz z ikony aplikacji, trybikiem w rogu widgetu albo długim przytrzymaniem widgetu.

Kolejne wersje instalują się na wierzch bez odinstalowywania, bo aplikacja jest zawsze podpisana tym samym kluczem (jest tylko w sekrecie CI, nie ma go w repozytorium).

## Działanie w tle (Xiaomi / Redmi / Poco)

**Godzina i data to natywne zegary Androida (TextClock)**, które odświeża sam launcher. Chodzą więc co minutę nawet wtedy, gdy system ubije aplikację, i **nie trzeba jej blokować w ostatnich**. Animację Mochi też przełącza launcher. Pogodę, baterię, nastrój Mochi i resztę odświeżają: usługa „trybu niezawodnego”, alarm co minutę, WorkManager, usługa powiadomień i sam launcher (co ok. 30 minut). Po ubiciu procesu te elementy mogą się chwilę spóźnić, ale zegar nie stanie.

Wyjątek: przy **własnej czcionce .ttf** godzina jest rysowana w obrazku (RemoteViews nie pozwalają ustawić własnej czcionki zegara), więc może stanąć po ubiciu procesu.

Dla pełnej niezawodności reszty:
1. **Autostart:** włącz dla Pixel Widget.
2. **Bateria:** „Bez ograniczeń”.
3. Zostaw włączony **tryb niezawodny** i daj **dostęp do powiadomień**.

## Budowanie

- **GitHub Actions** po każdym pushu na `main` buduje APK, uruchamia testy jednostkowe i testy na emulatorze (Android 8 i 14: aktualizacja ze starej wersji, każdy ekran, każdy widget, SSH) i dopiero gdy wszystko przejdzie, publikuje wydanie `latest`. Test `PreviewTest` renderuje też podglądy wszystkich motywów (artefakt `theme-previews`).
- **Lokalnie:** otwórz projekt w Android Studio i uruchom `app`, albo `./gradlew assembleDebug`.

## Struktura

Kod jest podzielony na warstwy: `core` → `data` → `domain` → `nav` → `widget` / `system` → `ui`. Mapa pakietów, zasady i „gdzie co dopisać”: [docs/ARCHITEKTURA.md](docs/ARCHITEKTURA.md).

## Licencje czcionek

Wbudowane czcionki pochodzą z Google Fonts i są na licencji SIL Open Font License 1.1: Press Start 2P, VT323, Pixelify Sans, Jersey 10, Jacquard 12, Pirata One.
- **Mochi Pixel** (`mochipixel.ttf`): Twoja czcionka z projektu Display (`tools/make_font.py`).
