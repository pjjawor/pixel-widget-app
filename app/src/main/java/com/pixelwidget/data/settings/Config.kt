package com.pixelwidget.data.settings

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color

/**
 * Ustawienia. Wygląd (motyw, kolory, co pokazywać, akcje dotknięć) jest osobny dla każdego widgetu,
 * a dane wspólne (lokalizacja, tryb niezawodny, aplikacja zegara, skróty) są jedne dla całej aplikacji.
 */
class Config {
    // ---------- wygląd: osobno dla każdego widgetu ----------
    var themeId = "goth_sweet"
    var fontId = "theme"            // "theme" = czcionka motywu, "custom" = własny plik
    var customFontPath = ""
    var customFontName = ""

    var textColor = Color.WHITE
    var accentColor = Color.WHITE
    var accent2Color = Color.WHITE
    var bgColor = Color.BLACK
    var bgAlpha = 80                 // 0..100 (%)
    var clockScale = 100             // 60..130 (%)
    var textShadow = false
    /**
     * Jak powstaje godzina: auto (domyślnie) = systemowy zegar Androida, zawsze dokładny (launcher Xiaomi pokaże go
     * swoją czcionką); drawn = rysowana w obrazku w wybranej czcionce, odświeżana co minutę.
     */
    var clockMode = "auto"
    /** animacja ikony pogody na widgecie: full, subtle, off */
    var animations = "full"

    var use24h = true
    var dateFull = false

    var showDate = true
    var showWeather = true
    var showForecast = true
    var showBattery = true
    /** baterie połączonych akcesoriów (słuchawki, zegarek) pod baterią telefonu */
    var showBtBattery = true
    var showAlarm = true
    var showEvent = true
    var showSun = true
    var showMascot = true
    var showGear = true
    var showDeco = true
    var showRain = true              // ostrzeżenie „deszcz za …”
    var showAir = true               // jakość powietrza

    /** widget zegara: godzina po prawej, pogoda po lewej */
    var clockRight = false
    /** pogoda pod zegarem („below”) albo nad nim („above”); puste = obok (wg [clockRight]) */
    var stack = ""
    /** położenie zegara w pionie w swojej części: top, center, bottom */
    var clockAlign = "center"
    /** akcje dotknięć: strona z zegarem i druga strona (widget zegara) albo całość (pozostałe) */
    var tapClock = TapAction.CLOCK
    var tapOther = TapAction.CLOCK
    /** dotknięcie temperatury / pogody (prawa górna część widgetu zegara, klocki pogody) */
    var tapWeather = TapAction.WEATHER

    /** Mochi: "theme" = wg motywu, "sweet", "goth" */
    var mochiStyle = "theme"
    /** styl kart klocków: auto (wg motywu), glass, solid, outline, none */
    var cardStyle = "auto"
    /** zaokrąglenie rogów: 0 ostre … 3 bardzo okrągłe (gładkie motywy) */
    var radius = 2
    /** wielkość tekstu i elementów w widgetach z klocków, Mochi i pogodzie (%) */
    var uiScale = 130

    // ---------- Zegar z Mochi ----------
    /** gdzie siedzi Mochi: auto, right, left, bottom */
    var mochiPos = "auto"
    /** ile miejsca zajmuje Mochi z dymkiem (% szerokości z boku albo wysokości na dole) */
    var mochiSize = 34
    /** dymek: white (komiksowy), theme (w kolorach motywu), off */
    var bubbleStyle = "white"
    /** dotknięcie Mochi */
    var tapMochi = TapAction.PET
    /** dotknięcie dymka: next = następny temat, link = otwórz źródło (artykuł / wiadomość) */
    var tapBubble = "open"

    // ---------- wspólne ----------
    var fahrenheit = false
    var keepAlive = true
    /** pakiet aplikacji zegara otwieranej po kliknięciu godziny; pusty = domyślna systemowa */
    var clockApp = ""
    var autoLocation = true
    var city = "Warszawa"
    var lat = 52.2298
    var lon = 21.0118
    /** skróty w panelu: "torch", "app:<pakiet>", "" = puste */
    var shortcuts = "torch|default:camera|default:dialer|default:sms|default:maps|default:calc"

    fun applyTheme(t: ThemeSpec) {
        themeId = t.id
        textColor = t.text
        accentColor = t.accent
        accent2Color = t.accent2
        bgColor = t.bg
        bgAlpha = t.bgAlpha
        textShadow = t.shadow
        fontId = "theme"
    }

    fun goth(): Boolean = when (mochiStyle) {
        "goth" -> true
        "sweet" -> false
        else -> themeId == "dark_goth_kawaii"
    }

    private fun writeStyle(e: SharedPreferences.Editor) {
        e.putString("themeId", themeId)
        e.putString("fontId", fontId)
        e.putString("customFontPath", customFontPath)
        e.putString("customFontName", customFontName)
        e.putInt("textColor", textColor)
        e.putInt("accentColor", accentColor)
        e.putInt("accent2Color", accent2Color)
        e.putInt("bgColor", bgColor)
        e.putInt("bgAlpha", bgAlpha)
        e.putInt("clockScale", clockScale)
        e.putBoolean("textShadow", textShadow)
        e.putString("clockMode", clockMode)
        e.putString("animations", animations)
        e.putBoolean("use24h", use24h)
        e.putBoolean("dateFull", dateFull)
        e.putBoolean("showDate", showDate)
        e.putBoolean("showWeather", showWeather)
        e.putBoolean("showForecast", showForecast)
        e.putBoolean("showBattery", showBattery)
        e.putBoolean("showBtBattery", showBtBattery)
        e.putBoolean("showAlarm", showAlarm)
        e.putBoolean("showEvent", showEvent)
        e.putBoolean("showSun", showSun)
        e.putBoolean("showMascot", showMascot)
        e.putBoolean("showGear", showGear)
        e.putBoolean("showDeco", showDeco)
        e.putBoolean("showRain", showRain)
        e.putBoolean("showAir", showAir)
        e.putBoolean("clockRight", clockRight)
        e.putString("stack", stack)
        e.putString("clockAlign", clockAlign)
        e.putString("tapClock", tapClock)
        e.putString("tapOther", tapOther)
        e.putString("tapWeather", tapWeather)
        e.putString("mochiStyle", mochiStyle)
        e.putString("cardStyle", cardStyle)
        e.putInt("radius", radius)
        e.putInt("uiScale", uiScale)
        e.putString("mochiPos", mochiPos)
        e.putInt("mochiSize", mochiSize)
        e.putString("bubbleStyle", bubbleStyle)
        e.putString("tapMochi", tapMochi)
        e.putString("tapBubble", tapBubble)
    }

    private fun readStyle(p: SharedPreferences) {
        applyTheme(Themes.byId(p.getString("themeId", themeId)!!))
        fontId = p.getString("fontId", fontId)!!
        customFontPath = p.getString("customFontPath", "")!!
        customFontName = p.getString("customFontName", "")!!
        textColor = p.getInt("textColor", textColor)
        accentColor = p.getInt("accentColor", accentColor)
        accent2Color = p.getInt("accent2Color", accent2Color)
        bgColor = p.getInt("bgColor", bgColor)
        bgAlpha = p.getInt("bgAlpha", bgAlpha)
        clockScale = p.getInt("clockScale", clockScale)
        textShadow = p.getBoolean("textShadow", textShadow)
        clockMode = p.getString("clockMode", clockMode)!!
        animations = p.getString("animations", animations)!!
        use24h = p.getBoolean("use24h", use24h)
        dateFull = p.getBoolean("dateFull", dateFull)
        showDate = p.getBoolean("showDate", showDate)
        showWeather = p.getBoolean("showWeather", showWeather)
        showForecast = p.getBoolean("showForecast", showForecast)
        showBattery = p.getBoolean("showBattery", showBattery)
        showBtBattery = p.getBoolean("showBtBattery", showBtBattery)
        showAlarm = p.getBoolean("showAlarm", showAlarm)
        showEvent = p.getBoolean("showEvent", showEvent)
        showSun = p.getBoolean("showSun", showSun)
        showMascot = p.getBoolean("showMascot", showMascot)
        showGear = p.getBoolean("showGear", showGear)
        showDeco = p.getBoolean("showDeco", showDeco)
        showRain = p.getBoolean("showRain", showRain)
        showAir = p.getBoolean("showAir", showAir)
        clockRight = p.getBoolean("clockRight", clockRight)
        stack = p.getString("stack", stack)!!
        clockAlign = p.getString("clockAlign", clockAlign)!!
        tapClock = p.getString("tapClock", tapClock)!!
        tapOther = p.getString("tapOther", tapOther)!!
        tapWeather = p.getString("tapWeather", tapWeather)!!
        mochiStyle = p.getString("mochiStyle", mochiStyle)!!
        cardStyle = p.getString("cardStyle", cardStyle)!!
        radius = p.getInt("radius", radius)
        uiScale = p.getInt("uiScale", uiScale)
        mochiPos = p.getString("mochiPos", mochiPos)!!
        mochiSize = p.getInt("mochiSize", mochiSize)
        bubbleStyle = p.getString("bubbleStyle", bubbleStyle)!!
        tapMochi = p.getString("tapMochi", tapMochi)!!
        tapBubble = p.getString("tapBubble", tapBubble)!!
    }

    private fun writeGlobal(e: SharedPreferences.Editor) {
        e.putBoolean("fahrenheit", fahrenheit)
        e.putBoolean("keepAlive", keepAlive)
        e.putString("clockApp", clockApp)
        e.putBoolean("autoLocation", autoLocation)
        e.putString("city", city)
        e.putString("lat", lat.toString())
        e.putString("lon", lon.toString())
        e.putString("shortcuts", shortcuts)
    }

    private fun readGlobal(p: SharedPreferences) {
        fahrenheit = p.getBoolean("fahrenheit", fahrenheit)
        keepAlive = p.getBoolean("keepAlive", keepAlive)
        clockApp = p.getString("clockApp", clockApp)!!
        autoLocation = p.getBoolean("autoLocation", autoLocation)
        city = p.getString("city", city)!!
        lat = p.getString("lat", null)?.toDoubleOrNull() ?: lat
        lon = p.getString("lon", null)?.toDoubleOrNull() ?: lon
        shortcuts = p.getString("shortcuts", shortcuts)!!
    }

    /** Zapis: wygląd do widgetu [widgetId] (0 = domyślny wygląd nowych widgetów), dane wspólne zawsze globalnie. */
    fun save(ctx: Context, widgetId: Int = 0) {
        val g = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        writeGlobal(g)
        if (widgetId <= 0) writeStyle(g)
        g.apply()
        if (widgetId > 0) {
            val w = ctx.getSharedPreferences(widgetPrefs(widgetId), Context.MODE_PRIVATE).edit()
            writeStyle(w)
            w.commit()
            WidgetMemory.remember(ctx, widgetId)   // wzór dla kolejnych widgetów tego rodzaju
        }
    }

    /** Zapisuje tylko dane wspólne (np. po wykryciu lokalizacji w tle). */
    fun saveGlobal(ctx: Context) {
        val g = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        writeGlobal(g)
        g.apply()
    }

    companion object {
        const val PREFS = "pixelwidget_config"

        fun widgetPrefs(id: Int) = "pixelwidget_w$id"

        /** Wygląd dla nowego widgetu danego rodzaju, zanim użytkownik coś zmieni. */
        fun defaultsFor(c: Config, kind: WidgetKind) {
            when (kind) {
                WidgetKind.PANEL -> { c.bgAlpha = maxOf(c.bgAlpha, 82); c.tapOther = TapAction.REFRESH }
                WidgetKind.MOCHI -> { c.tapOther = TapAction.PET }
                WidgetKind.CLOCK_MOCHI -> { c.uiScale = 100 }
                WidgetKind.WEATHER -> { c.tapOther = TapAction.REFRESH }
                WidgetKind.TILE, WidgetKind.TILES -> { c.showGear = false; c.bgAlpha = 0 }
                WidgetKind.MUSIC, WidgetKind.BATTERY -> { c.showGear = false; c.tapOther = TapAction.REFRESH }
                WidgetKind.DAY, WidgetKind.WEEK, WidgetKind.TASKS -> { c.tapOther = TapAction.REFRESH; c.bgAlpha = maxOf(c.bgAlpha, 78) }
                else -> {}
            }
        }

        fun load(ctx: Context, widgetId: Int = 0): Config {
            val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val c = Config()
            c.applyTheme(Themes.all[0])
            if (p.contains("themeId")) c.readStyle(p)
            c.readGlobal(p)
            if (widgetId > 0) {
                val w = WidgetMemory.prefs(ctx, widgetId, null)
                if (w.contains("themeId")) c.readStyle(w)
                else defaultsFor(c, Widgets.kindOf(ctx, widgetId))
            }
            Themes.dynamic(ctx, c)
            return c
        }

        fun delete(ctx: Context, widgetId: Int) {
            ctx.getSharedPreferences(widgetPrefs(widgetId), Context.MODE_PRIVATE).edit().clear().apply()
        }
    }
}
