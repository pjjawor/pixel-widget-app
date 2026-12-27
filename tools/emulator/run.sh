#!/usr/bin/env bash
# Testy na emulatorze: aktualizacja ze starej wersji, każdy ekran, widgety, SSH, sieć.
# Użycie: run.sh STARY_APK NOWY_APK TEST_APK KATALOG_WYNIKÓW   (SSH_TEST=host:port:użytkownik:hasło)
set -uo pipefail
OLD=$1; NEW=$2; TEST=$3; OUT=$4; PKG=com.pixelwidget; FAIL=0; TMP=$(mktemp -d)
mkdir -p "$OUT"
say() { echo "$*" | tee -a "$OUT/podsumowanie.txt"; }

adb root >/dev/null 2>&1; adb wait-for-device; sleep 3
# polski język systemu (daty, dni tygodnia, przyciski okien)
adb shell setprop persist.sys.locale pl-PL; adb shell setprop sys.boot_completed 0; adb shell stop; sleep 2; adb shell start
for _ in $(seq 60); do [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ] && break; sleep 3; done; sleep 10
for s in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $s 0; done
adb shell settings put secure show_ime_with_hard_keyboard 1
adb shell svc power stayon true; adb shell input keyevent 82
say "Android $(adb shell getprop ro.build.version.release | tr -d '\r') (API $(adb shell getprop ro.build.version.sdk | tr -d '\r'))"

# --- aktualizacja: nowa wersja na wierzch poprzedniego wydania, ustawienia zostają ---
prefs() { adb shell "run-as $PKG ls shared_prefs" 2>/dev/null | tr -d '\r' | sort; }
if [ -s "$OLD" ] && adb install -g "$OLD" >/dev/null 2>&1; then
  adb shell am start -W -n $PKG/.SettingsActivity >/dev/null; sleep 6
  adb shell am force-stop $PKG; prefs > "$TMP/before"
  if adb install -r -g "$NEW" 2>&1 | tee "$OUT/install.txt" | grep -q Success; then
    prefs > "$TMP/after"
    if [ -z "$(comm -23 "$TMP/before" "$TMP/after")" ]; then say "OK aktualizacja: ustawienia zostały ($(wc -l < "$TMP/before") plików)"
    else say "BŁĄD aktualizacja: zniknęły ustawienia"; FAIL=1; fi
  else
    say "UWAGA nie da się zainstalować na wierzch: $(tail -1 "$OUT/install.txt")"
    [ "${HAS_KEY:-}" = true ] && FAIL=1
    adb uninstall $PKG >/dev/null; adb install -g "$NEW" >/dev/null || exit 1
  fi
else
  say "pominięto test aktualizacji (brak poprzedniego wydania)"
  adb install -r -g "$NEW" || exit 1
fi
adb shell am force-stop $PKG
say "start aplikacji: $(adb shell am start -W -n $PKG/.SettingsActivity | grep TotalTime | tr -d '\r ')"
adb install -r "$TEST" || exit 1

# run KLASA CZY_BLOKUJE
run() {
  local r; adb logcat -c; adb shell am force-stop $PKG
  r=$(timeout 900 adb shell am instrument -w -r -e class "$PKG.$1" ${SSH_TEST:+-e ssh "'$SSH_TEST'"} \
      $PKG.test/androidx.test.runner.AndroidJUnitRunner | tr -d '\r')
  # stary emulator potrafi sam zrestartować system w środku testów: poczekaj, aż wstanie, i spróbuj jeszcze raz
  if [ -z "${3:-}" ] && echo "$r" | grep -q "DeadObjectException\|DeadSystemException"; then
    say "UWAGA $1: emulator zrestartował system — powtarzam"; adb wait-for-device; sleep 40
    run "$1" "$2" retry; return
  fi
  echo "$r" | sed "s/${SSH_TEST:-@@@}/***/g" > "$OUT/$1.txt"
  adb logcat -d -v time > "$TMP/$1.logcat"; tail -4000 "$TMP/$1.logcat" > "$OUT/$1.logcat"
  if echo "$r" | grep -q '^OK ('; then say "OK $1: $(echo "$r" | grep '^OK (')"; return; fi
  if [ "$2" = 1 ]; then say "BŁĄD $1"; FAIL=1; else say "UWAGA $1 (nie blokuje)"; fi
  echo "$r" | grep -A8 -E "STATUS: stack|Process crashed|shortMsg|longMsg" | cut -c1-300 | head -70 | tee -a "$OUT/podsumowanie.txt"
  grep -A25 "FATAL EXCEPTION" "$TMP/$1.logcat" | cut -c1-240 | head -70 | tee -a "$OUT/podsumowanie.txt"
}
run ScreensDeviceTest 1
run WidgetsDeviceTest 1
run SshDeviceTest 1
run LiveDeviceTest 0

# --- wersja pełna: reguły powiadomień na prawdziwych powiadomieniach (instaluje się na wierzch zwykłej) ---
FULL="$(dirname "$NEW")/PixelWidget-pelna.apk"
if [ -s "$FULL" ] && adb install -r -g "$FULL" 2>&1 | grep -q Success; then
  L=$PKG/$PKG.MediaListener
  adb shell cmd notification allow_listener $L >/dev/null 2>&1
  # Android 8.0 nie ma tego polecenia
  [[ "$(adb shell settings get secure enabled_notification_listeners)" == *$PKG* ]] || adb shell settings put secure enabled_notification_listeners $L
  sleep 2; run NotifDeviceTest 1
else say "BŁĄD: nie da się zainstalować wersji pełnej"; FAIL=1; fi

adb pull "/sdcard/Android/data/$PKG/files/emulator" "$OUT/zrzuty" >/dev/null 2>&1
cat "$OUT/zrzuty/wyniki.txt" 2>/dev/null
if [ $FAIL = 0 ]; then say "WYNIK: wszystko działa"; else say "WYNIK: są błędy"; fi
exit $FAIL
