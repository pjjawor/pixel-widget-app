"""Generuje układy widgetów (res/layout). Uruchom: python3 tools/gen_layouts.py

Każda czcionka natywnego zegara (TextClock) potrzebuje osobnego układu, bo RemoteViews nie pozwalają
zmienić czcionki w locie. Wagi stref dotyku muszą zgadzać się z podziałem w PanelRenderer.SECTIONS.
"""
import os

OUT = os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "res", "layout")
# id czcionki -> (rodzina godziny, rodzina daty)
FONTS = {
    "pixelify": ("@font/pixelify", "@font/pixelify"),
    "pressstart2p": ("@font/pressstart2p", "@font/pressstart2p"),
    "vt323": ("@font/vt323", "@font/pixelify"),
    "jersey10": ("@font/jersey10", "@font/jersey10"),
    "jacquard12": ("@font/jacquard12", "@font/pixelify"),
    "pirataone": ("@font/pirataone", "@font/pixelify"),
    "mochipixel": ("@font/mochipixel", "@font/mochipixel"),
    "sys_light": ("sans-serif-light", "sans-serif-light"),
    "sys_medium": ("sans-serif-medium", "sans-serif-medium"),
    "sys_condensed": ("sans-serif-condensed", "sans-serif-condensed"),
    "sys_mono": ("monospace", "monospace"),
    "sys_serif": ("serif", "serif"),
}
NS = 'xmlns:android="http://schemas.android.com/apk/res/android"'


def clocks(tf, df):
    def one(i, fmt, size, fam):
        return f'''    <TextClock
        android:id="@+id/{i}"
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:layout_gravity="top|start"
        android:format12Hour="{fmt}"
        android:format24Hour="{fmt}"
        android:fontFamily="{fam}"
        android:includeFontPadding="false"
        android:maxLines="1"
        android:shadowColor="#66000000"
        android:shadowDx="0"
        android:shadowDy="1"
        android:shadowRadius="2"
        android:textColor="#FFFFFFFF"
        android:textSize="{size}" />
'''
    return one("clock_time", "HH:mm", "20sp", tf) + "\n" + one("clock_date", "EEE, d MMM", "12sp", df)


def zone(i, w="0dp", h="match_parent", weight=None, extra=""):
    wt = f'\n            android:layout_weight="{weight}"' if weight is not None else ""
    return f'''<FrameLayout
            android:id="@+id/{i}"
            android:layout_width="{w}"
            android:layout_height="{h}"{wt}{extra} />'''


def img():
    return '''    <ImageView
        android:id="@+id/img"
        android:layout_width="match_parent"
        android:layout_height="match_parent"
        android:contentDescription="@string/widget_description"
        android:scaleType="fitXY" />
'''


def flipper():
    frames = "\n".join(f'''            <ImageView
                android:id="@+id/mochi_f{i}"
                android:layout_width="match_parent"
                android:layout_height="match_parent"
                android:scaleType="fitXY" />''' for i in range(4))
    return f'''        <ViewFlipper
            android:id="@+id/mochi_flip"
            android:layout_width="match_parent"
            android:layout_height="match_parent"
            android:autoStart="true"
            android:flipInterval="600">
{frames}
        </ViewFlipper>'''


def fx_box():
    """Animowana ikona pogody: klatki w ViewFlipper, położenie i rozmiar ustawiane z kodu (Android 12+)."""
    frames = "\n".join(f'''            <ImageView
                android:id="@+id/fx_f{i}"
                android:layout_width="match_parent"
                android:layout_height="match_parent"
                android:scaleType="fitXY" />''' for i in range(6))
    return f'''    <FrameLayout
        android:id="@+id/fx_box"
        android:layout_width="0dp"
        android:layout_height="0dp"
        android:layout_gravity="top|start"
        android:visibility="gone">
        <ViewFlipper
            android:id="@+id/fx_flip"
            android:layout_width="match_parent"
            android:layout_height="match_parent"
            android:autoStart="true"
            android:flipInterval="170">
{frames}
        </ViewFlipper>
    </FrameLayout>
'''


GEAR = '''    <FrameLayout
        android:id="@+id/zone_gear"
        android:layout_width="36dp"
        android:layout_height="36dp"
        android:layout_gravity="top|end" />
'''


def clock_layout(fid):
    tf, df = FONTS[fid]
    return f'''<?xml version="1.0" encoding="utf-8"?>
<!-- Wygenerowane przez tools/gen_layouts.py. Widget zegara, czcionka natywnego zegara: {fid}.
     zones_a: zegar po lewej (29:21), zones_b: zegar po prawej (21:29); widoczny jest jeden z nich. -->
<FrameLayout {NS}
    android:id="@+id/root"
    android:layout_width="match_parent"
    android:layout_height="match_parent">

{img()}
{clocks(tf, df)}
{fx_box()}
    <LinearLayout
        android:id="@+id/zones_a"
        android:layout_width="match_parent"
        android:layout_height="match_parent"
        android:orientation="horizontal">
        {zone("zone_l_a", weight=29)}
        {zone("zone_r_a", weight=21)}
    </LinearLayout>

    <LinearLayout
        android:id="@+id/zones_b"
        android:layout_width="match_parent"
        android:layout_height="match_parent"
        android:orientation="horizontal"
        android:visibility="gone">
        {zone("zone_l_b", weight=21)}
        {zone("zone_r_b", weight=29)}
    </LinearLayout>

    <!-- prawa górna ćwiartka (temperatura) → szczegóły pogody; puste FrameLayouty nie łapią dotyku -->
    <LinearLayout
        android:id="@+id/wx_a"
        android:layout_width="match_parent"
        android:layout_height="match_parent"
        android:orientation="vertical">
        <LinearLayout
            android:layout_width="match_parent"
            android:layout_height="0dp"
            android:layout_weight="1"
            android:orientation="horizontal">
            <FrameLayout
                android:layout_width="0dp"
                android:layout_height="match_parent"
                android:layout_weight="29" />
            {zone("zone_wx_a", weight=21)}
        </LinearLayout>
        <FrameLayout
            android:layout_width="match_parent"
            android:layout_height="0dp"
            android:layout_weight="1" />
    </LinearLayout>

    <LinearLayout
        android:id="@+id/wx_b"
        android:layout_width="match_parent"
        android:layout_height="match_parent"
        android:orientation="vertical"
        android:visibility="gone">
        <LinearLayout
            android:layout_width="match_parent"
            android:layout_height="0dp"
            android:layout_weight="1"
            android:orientation="horizontal">
            {zone("zone_wx_b", weight=21)}
            <FrameLayout
                android:layout_width="0dp"
                android:layout_height="match_parent"
                android:layout_weight="29" />
        </LinearLayout>
        <FrameLayout
            android:layout_width="match_parent"
            android:layout_height="0dp"
            android:layout_weight="1" />
    </LinearLayout>

{GEAR}</FrameLayout>
'''


def row(weight, children, orient="horizontal"):
    return f'''        <LinearLayout
            android:layout_width="match_parent"
            android:layout_height="0dp"
            android:layout_weight="{weight}"
            android:orientation="{orient}">
{children}
        </LinearLayout>'''


def z(i, weight, orient="horizontal"):
    if orient == "horizontal":
        return "            " + zone(i, w="0dp", h="match_parent", weight=weight)
    return "            " + zone(i, w="match_parent", h="0dp", weight=weight)


def panel_layout(fid):
    tf, df = FONTS[fid]
    # wagi = PanelRenderer.SECTIONS * 100 (28, 17, 21, 10, 15, 9)
    header = f'''        <LinearLayout
            android:layout_width="match_parent"
            android:layout_height="0dp"
            android:layout_weight="28"
            android:orientation="horizontal">
            {zone("zone_clock", weight=52)}
            <FrameLayout
                android:layout_width="0dp"
                android:layout_height="match_parent"
                android:layout_weight="48">
{flipper()}
                {zone("zone_mochi", w="match_parent", h="match_parent")}
                {zone("zone_feed", w="56dp", h="44dp", extra=chr(10) + '            android:layout_gravity="bottom|end"')}
            </FrameLayout>
        </LinearLayout>'''
    weather = '        ' + zone("zone_weather", w="match_parent", h="0dp", weight=17)
    info = row(21, z("zone_agenda", 55) + "\n" + z("zone_stats", 45))
    music = row(10, "\n".join([z("zone_music", 64), z("zone_prev", 12), z("zone_play", 12), z("zone_next", 12)]))
    todo = row(15, "\n".join([z("zone_todo_h", 1, "v")] + [z(f"zone_todo{i}", 1, "v") for i in range(4)]), "vertical")
    sc = row(9, "\n".join(z(f"zone_sc{i}", 1) for i in range(6)))
    return f'''<?xml version="1.0" encoding="utf-8"?>
<!-- Wygenerowane przez tools/gen_layouts.py. Panel z Mochi, czcionka natywnego zegara: {fid}.
     Sekcje (wagi): nagłówek 28 | pogoda 17 | plan+statystyki 21 | muzyka 10 | zadania 15 | skróty 9. -->
<FrameLayout {NS}
    android:id="@+id/root"
    android:layout_width="match_parent"
    android:layout_height="match_parent">

{img()}
{clocks(tf, df)}
    <LinearLayout
        android:layout_width="match_parent"
        android:layout_height="match_parent"
        android:orientation="vertical">
{header}
{weather}
{info}
{music}
{todo}
{sc}
    </LinearLayout>

{GEAR}</FrameLayout>
'''


def grid_layout(fid):
    """Widget z klocków: tło, natywny zegar, Mochi (pozycja ustawiana w kodzie) i 8×4 stref dotyku."""
    tf, df = FONTS[fid]
    rows = []
    for r in range(8):
        cells = "\n".join(f'''            <FrameLayout
                android:id="@+id/cell_{r}_{c}"
                android:layout_width="0dp"
                android:layout_height="match_parent"
                android:layout_weight="1" />''' for c in range(4))
        rows.append(f'''        <LinearLayout
            android:layout_width="match_parent"
            android:layout_height="0dp"
            android:layout_weight="1"
            android:orientation="horizontal">
{cells}
        </LinearLayout>''')
    grid = "\n".join(rows)
    # Android 12+: strefy dotyku ustawiane dokładnie na klockach (rozmiar i położenie z kodu)
    zones = "\n".join(f'''    <FrameLayout
        android:id="@+id/z_{i}"
        android:layout_width="0dp"
        android:layout_height="0dp"
        android:layout_gravity="top|start"
        android:visibility="gone" />''' for i in range(64))
    return f'''<?xml version="1.0" encoding="utf-8"?>
<!-- Wygenerowane przez tools/gen_layouts.py. Widget z klocków, czcionka natywnego zegara: {fid}. -->
<FrameLayout {NS}
    android:id="@+id/root"
    android:layout_width="match_parent"
    android:layout_height="match_parent">

{img()}
{clocks(tf, df)}
{fx_box()}
    <FrameLayout
        android:id="@+id/mochi_box"
        android:layout_width="0dp"
        android:layout_height="0dp"
        android:layout_gravity="top|start"
        android:visibility="gone">
{flipper()}
    </FrameLayout>

    <LinearLayout
        android:id="@+id/cells"
        android:layout_width="match_parent"
        android:layout_height="match_parent"
        android:orientation="vertical">
{grid}
    </LinearLayout>

{zones}
{GEAR}</FrameLayout>
'''


def mochi_layout():
    return f'''<?xml version="1.0" encoding="utf-8"?>
<!-- Wygenerowane przez tools/gen_layouts.py. Widget Mochi: tło (pokój) + klatki animacji. -->
<FrameLayout {NS}
    android:id="@+id/root"
    android:layout_width="match_parent"
    android:layout_height="match_parent">

{img()}
    <FrameLayout
        android:layout_width="match_parent"
        android:layout_height="match_parent">
{flipper()}
    </FrameLayout>

    {zone("zone_mochi", w="match_parent", h="match_parent")}
    {zone("zone_feed", w="56dp", h="44dp", extra=chr(10) + '        android:layout_gravity="bottom|end"')}
{GEAR}</FrameLayout>
'''


def weather_layout():
    return f'''<?xml version="1.0" encoding="utf-8"?>
<!-- Wygenerowane przez tools/gen_layouts.py. Widget pogody. -->
<FrameLayout {NS}
    android:id="@+id/root"
    android:layout_width="match_parent"
    android:layout_height="match_parent">

{img()}
{fx_box()}
    {zone("zone_all", w="match_parent", h="match_parent")}
{GEAR}</FrameLayout>
'''


def main():
    for f in os.listdir(OUT):
        if f.startswith("widget_") and f.endswith(".xml") and f != "widget_guard.xml":
            os.remove(os.path.join(OUT, f))
    files = {}
    for fid in FONTS:
        files["widget_layout.xml" if fid == "pixelify" else f"widget_clock_{fid}.xml"] = clock_layout(fid)
        files["widget_grid.xml" if fid == "pixelify" else f"widget_grid_{fid}.xml"] = grid_layout(fid)
    files["widget_mochi.xml"] = mochi_layout()
    files["widget_weather.xml"] = weather_layout()
    for name, body in files.items():
        with open(os.path.join(OUT, name), "w", encoding="utf-8") as fh:
            fh.write(body)
    print(len(files), "układów")


if __name__ == "__main__":
    main()
