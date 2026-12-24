#!/usr/bin/env python3
"""Generuje warianty ikony aplikacji (po jednym na motyw) + activity-alias w manifeście.

Kolory brane są z Themes.kt (tekst, akcent, akcent 2, tło). Uruchom z katalogu repo: python3 tools/gen_icons.py
"""
import re, os
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "app/src/main/res")
themes_src = open(os.path.join(ROOT, "app/src/main/java/com/pixelwidget/data/settings/Themes.kt")).read()
specs = re.findall(r'ThemeSpec\(\s*"([a-z_]+)",\s*"([^"]+)",[^)]*?c\("(#[0-9A-Fa-f]{6})"\),\s*c\("(#[0-9A-Fa-f]{6})"\),\s*c\("(#[0-9A-Fa-f]{6})"\),\s*c\("(#[0-9A-Fa-f]{6})"\)', themes_src, re.S)

def lum(h):
    r, g, b = (int(h[i:i + 2], 16) / 255 for i in (1, 3, 5))
    return 0.2126 * r + 0.7152 * g + 0.0722 * b

FG = """<?xml version="1.0" encoding="utf-8"?>
<!-- wygenerowane przez tools/gen_icons.py — nie edytuj ręcznie -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">
    <path android:fillColor="#FF{frame}" android:pathData="M30,34h48v4h-48z M30,70h48v4h-48z M30,38h4v32h-4z M74,38h4v32h-4z" />
    <path android:fillColor="#FF{hands}" android:pathData="M52,42h4v14h-4z M52,52h14v4h-14z" />
    <path android:fillColor="#FF{bells}" android:pathData="M26,30h8v4h-8z M74,30h8v4h-8z" />
</vector>
"""
MONO = """<?xml version="1.0" encoding="utf-8"?>
<!-- wygenerowane przez tools/gen_icons.py — warstwa do ikon motywowych Androida 13+ -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">
    <path android:fillColor="#FF000000" android:pathData="M30,34h48v4h-48z M30,70h48v4h-48z M30,38h4v32h-4z M74,38h4v32h-4z M52,42h4v14h-4z M52,52h14v4h-14z M26,30h8v4h-8z M74,30h8v4h-8z" />
</vector>
"""
ADAPTIVE = """<?xml version="1.0" encoding="utf-8"?>
<!-- wygenerowane przez tools/gen_icons.py -->
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/{bg}" />
    <foreground android:drawable="@drawable/{fg}" />
    <monochrome android:drawable="@drawable/ic_launcher_mono" />
</adaptive-icon>
"""
open(os.path.join(RES, "drawable/ic_launcher_mono.xml"), "w").write(MONO)
# domyślna ikona też dostaje warstwę monochromatyczną
open(os.path.join(RES, "mipmap-anydpi-v26/ic_launcher.xml"), "w").write(ADAPTIVE.format(bg="icon_bg", fg="ic_launcher_foreground"))

colors = ['<?xml version="1.0" encoding="utf-8"?>', "<!-- wygenerowane przez tools/gen_icons.py -->", "<resources>"]
aliases = []
for tid, name, text, acc, acc2, bg in specs:
    if lum(bg) > 0.75 and lum(text) > 0.75:   # jasne tło i jasny tekst (motyw „szkło”) — ikona na ciemnym tle
        bg = "#202534"
    hands = text if abs(lum(text) - lum(bg)) > 0.3 else ("#FFFFFF" if lum(bg) < 0.5 else "#202020")
    open(os.path.join(RES, f"drawable/ic_launcher_fg_{tid}.xml"), "w").write(FG.format(frame=acc[1:].upper(), hands=hands[1:].upper(), bells=acc2[1:].upper()))
    open(os.path.join(RES, f"mipmap-anydpi-v26/ic_launcher_{tid}.xml"), "w").write(ADAPTIVE.format(bg=f"icon_bg_{tid}", fg=f"ic_launcher_fg_{tid}"))
    colors.append(f'    <color name="icon_bg_{tid}">#FF{bg[1:].upper()}</color>')
    aliases.append(f"""        <activity-alias
            android:name=".Icon_{tid}"
            android:enabled="false"
            android:exported="true"
            android:icon="@mipmap/ic_launcher_{tid}"
            android:label="@string/app_name"
            android:targetActivity=".ui.settings.SettingsActivity">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity-alias>""")
colors.append("</resources>")
open(os.path.join(RES, "values/icon_colors.xml"), "w").write("\n".join(colors) + "\n")

man_path = os.path.join(ROOT, "app/src/main/AndroidManifest.xml")
man = open(man_path).read()
block = "        <!-- ICON-ALIASES-START (tools/gen_icons.py) -->\n" + "\n".join(aliases) + "\n        <!-- ICON-ALIASES-END -->"
man = re.sub(r"        <!-- ICON-ALIASES-START.*?ICON-ALIASES-END -->", lambda m: block, man, flags=re.S)
open(man_path, "w").write(man)
print("motywy:", [s[0] for s in specs])
