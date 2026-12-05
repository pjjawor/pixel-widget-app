/**
 * Pixel Widget — inwentaryzacja sprzętu z arkusza (odczyt spisu + zmiany z telefonu).
 *
 * Instalacja (jednorazowo, w arkuszu ze spisem sprzętu):
 *  1. Rozszerzenia → Apps Script → wklej cały plik → Zapisz.
 *  2. Ustaw poniżej nazwy kart (puste = pierwsza karta), jeśli trzeba.
 *  3. Wdróż → Nowe wdrożenie → Aplikacja internetowa: „Wykonuj jako: Ja”, „Kto ma dostęp: Każdy” → Wdróż.
 *  4. Adres aplikacji internetowej wklej w Pixel Widget (Skaner sprzętu → Spis z arkusza).
 *
 * Kolumny rozpoznaję po nagłówkach (pierwszy wiersz), np.: „Kod kreskowy”, „PN” / „Nr inwentarzowy”,
 * „Stary kod” / „Kod KRZ”, „Nazwa”, „Wartość”, „Właściciel” / „Osoba”, „Lokalizacja” / „Pokój”, „Uwagi”, „Status”.
 * Brakujące kolumny na zmiany z telefonu (Lokalizacja, Uwagi, Status, Właściciel) dopiszę na końcu.
 * Każda zmiana z telefonu ląduje też w karcie „Zmiany z telefonu” (kto, kiedy, stara i nowa wartość).
 */

var KLUCZ = '__KLUCZ__';
var KARTA_SPRZETU = '';                 // np. 'Sprzęt'; puste = pierwsza karta
var KARTA_PRACOWNIKOW = 'Pracownicy';   // lista osób (kolumna A albo kolumna z nagłówkiem „Imię i nazwisko”)
var PLIK_PRACOWNIKOW = '';              // id innego arkusza z listą osób (opcjonalnie)
var DZIENNIK = 'Zmiany z telefonu';

var KOLUMNY = {
  barcode:  ['kod kreskowy', 'barcode', 'ean', 'kod paskowy', 'nr kodu', 'kod'],
  pn:       ['pn', 'p/n', 'p.n.', 'numer inwentarzowy', 'nr inwentarzowy', 'nr inw', 'inwentarz', 'nr ewid', 'numer ewid'],
  legacy:   ['stary kod', 'dawny kod', 'stary numer', 'kod krz', 'krz', 'symbol', 'kod kategorii', 'stary'],
  name:     ['nazwa', 'opis', 'przedmiot', 'sprzęt', 'sprzet', 'urządzenie'],
  value:    ['wartość', 'wartosc', 'cena', 'kwota'],
  owner:    ['właściciel', 'wlasciciel', 'osoba', 'użytkownik', 'uzytkownik', 'odpowiedzialn', 'pracownik', 'przypisan'],
  location: ['lokalizacja', 'pokój', 'pokoj', 'sala', 'pomieszczenie', 'miejsce'],
  notes:    ['uwagi', 'notatki', 'komentarz'],
  status:   ['status', 'stan', 'kasacj', 'likwidac']
};
var NOWE = { owner: 'Właściciel', location: 'Lokalizacja', notes: 'Uwagi', status: 'Status' };
var KOL_DZ = ['seq', 'opId', 'czas', 'urządzenie', 'wiersz', 'PN', 'kod', 'nazwa', 'pole', 'było', 'jest', 'wynik'];

function norm(s) {
  return String(s == null ? '' : s).toLowerCase().replace(/\s+/g, ' ').trim();
}
function kodNorm(s) {
  return String(s == null ? '' : s).toUpperCase().replace(/[\s\-_.\/]/g, '');
}

function karta(ss) {
  if (KARTA_SPRZETU) { var k = ss.getSheetByName(KARTA_SPRZETU); if (k) return k; }
  return ss.getSheets()[0];
}

/** Numery kolumn (od 0) po nagłówkach; dokładne trafienie wygrywa z „zawiera”. */
function kolumny(head) {
  var out = {}, used = {};
  var pola = ['pn', 'legacy', 'barcode', 'name', 'value', 'owner', 'location', 'notes', 'status'];
  for (var pass = 0; pass < 2; pass++) {
    for (var p = 0; p < pola.length; p++) {
      var pole = pola[p];
      if (out[pole] !== undefined) continue;
      for (var i = 0; i < head.length; i++) {
        if (used[i]) continue;
        var h = norm(head[i]);
        if (!h) continue;
        var wz = KOLUMNY[pole];
        for (var w = 0; w < wz.length; w++) {
          var hit = pass === 0 ? h === wz[w] : h.indexOf(wz[w]) >= 0;
          if (hit) { out[pole] = i; used[i] = true; break; }
        }
        if (out[pole] !== undefined) break;
      }
    }
  }
  return out;
}

function doGet(e) {
  var p = (e && e.parameter) || {};
  if (p.action !== 'data') return wyjscie({ ok: true, app: 'pixelwidget-inwentarz', wersja: 1 });
  if (KLUCZ && p.key !== KLUCZ) return wyjscie({ ok: false, error: 'zły klucz' });
  var ss = SpreadsheetApp.getActiveSpreadsheet();
  var sh = karta(ss);
  var n = sh.getLastRow(), m = sh.getLastColumn();
  if (n < 1) return wyjscie({ ok: true, items: [], people: [], cols: {} });
  var vals = sh.getRange(1, 1, n, m).getValues();
  var head = vals[0];
  var c = kolumny(head);
  var items = [];
  for (var r = 1; r < vals.length; r++) {
    var v = vals[r];
    var it = { row: r + 1 };
    var any = false;
    for (var pole in c) { var x = v[c[pole]]; it[pole] = x === null || x === undefined ? '' : String(x); if (it[pole] !== '') any = true; }
    if (any) items.push(it);
  }
  var cols = {};
  for (var k in c) cols[k] = String(head[c[k]]);
  return wyjscie({ ok: true, sheet: sh.getName(), cols: cols, items: items, people: osoby(ss, items) });
}

/** Lista osób: karta „Pracownicy” (albo inny plik) + wszyscy właściciele ze spisu. */
function osoby(ss, items) {
  var set = {}, out = [];
  function dodaj(s) { s = String(s || '').trim(); if (s && !set[s.toLowerCase()]) { set[s.toLowerCase()] = true; out.push(s); } }
  try {
    var src = PLIK_PRACOWNIKOW ? SpreadsheetApp.openById(PLIK_PRACOWNIKOW) : ss;
    var sh = src.getSheetByName(KARTA_PRACOWNIKOW);
    if (sh && sh.getLastRow() > 0) {
      var vals = sh.getRange(1, 1, sh.getLastRow(), Math.max(1, sh.getLastColumn())).getValues();
      var col = 0, start = 0;
      for (var i = 0; i < vals[0].length; i++) { var h = norm(vals[0][i]); if (h.indexOf('imię') >= 0 || h.indexOf('imie') >= 0 || h.indexOf('nazwisko') >= 0 || h.indexOf('osoba') >= 0 || h.indexOf('pracownik') >= 0) { col = i; start = 1; break; } }
      for (var r = start; r < vals.length; r++) dodaj(vals[r][col]);
    }
  } catch (err) {}
  for (var j = 0; j < items.length; j++) dodaj(items[j].owner);
  out.sort(function (a, b) { return a.localeCompare(b); });
  return out;
}

function doPost(e) {
  var req;
  try { req = JSON.parse(e.postData.contents); } catch (err) { return wyjscie({ ok: false, error: 'zły format' }); }
  if (KLUCZ && req.key !== KLUCZ) return wyjscie({ ok: false, error: 'zły klucz' });
  var lock = LockService.getScriptLock();
  lock.waitLock(30000);
  try {
    return wyjscie(zastosuj(req));
  } finally {
    lock.releaseLock();
  }
}

/** Zmiany z telefonu: idempotentnie (opId), wiersz odszukany po PN / kodzie, gdy arkusz się przesunął. */
function zastosuj(req) {
  var ss = SpreadsheetApp.getActiveSpreadsheet();
  var sh = karta(ss);
  var dz = ss.getSheetByName(DZIENNIK);
  if (!dz) { dz = ss.insertSheet(DZIENNIK); dz.getRange(1, 1, 1, KOL_DZ.length).setValues([KOL_DZ]); }
  var znane = {}, seq = 0;
  if (dz.getLastRow() > 1) {
    var log = dz.getRange(2, 1, dz.getLastRow() - 1, 2).getValues();
    for (var i = 0; i < log.length; i++) { znane[String(log[i][1])] = true; seq = Math.max(seq, Number(log[i][0]) || 0); }
  }
  var m = sh.getLastColumn();
  var head = sh.getRange(1, 1, 1, m).getValues()[0];
  var c = kolumny(head);
  var applied = [], results = [], wpisy = [];
  var teraz = new Date();
  var ops = req.ops || [];
  for (var j = 0; j < ops.length; j++) {
    var o = ops[j];
    if (!o || !o.opId || !o.field) continue;
    if (znane[o.opId]) { applied.push(o.opId); results.push({ opId: o.opId, ok: true, msg: 'już zapisane' }); continue; }
    var pole = String(o.field);
    if (!NOWE[pole]) { applied.push(o.opId); results.push({ opId: o.opId, ok: false, msg: 'nieznane pole' }); continue; }
    if (c[pole] === undefined) {
      m++;
      sh.getRange(1, m, 1, 1).setValues([[NOWE[pole]]]);
      c[pole] = m - 1;
    }
    var row = znajdz(sh, c, o);
    seq++;
    if (row < 2) {
      wpisy.push([seq, o.opId, teraz, String(req.device || ''), '', o.pn || '', o.barcode || '', o.name || '', pole, '', String(o.value), 'nie znaleziono w spisie']);
      results.push({ opId: o.opId, ok: false, msg: 'nie znaleziono w spisie' });
    } else {
      var cell = sh.getRange(row, c[pole] + 1, 1, 1);
      var bylo = cell.getValues()[0][0];
      cell.setValues([[String(o.value)]]);
      var nazwa = c.name !== undefined ? sh.getRange(row, c.name + 1, 1, 1).getValues()[0][0] : '';
      wpisy.push([seq, o.opId, teraz, String(req.device || ''), row, o.pn || '', o.barcode || '', String(nazwa), pole, String(bylo), String(o.value), 'ok']);
      results.push({ opId: o.opId, ok: true, row: row });
    }
    znane[o.opId] = true;
    applied.push(o.opId);
  }
  if (wpisy.length) dz.getRange(dz.getLastRow() + 1, 1, wpisy.length, KOL_DZ.length).setValues(wpisy);
  return { ok: true, applied: applied, results: results };
}

function znajdz(sh, c, o) {
  var n = sh.getLastRow();
  var row = Number(o.row) || 0;
  function pasuje(r) {
    var ok = false;
    if (o.pn && c.pn !== undefined) { if (kodNorm(sh.getRange(r, c.pn + 1, 1, 1).getValues()[0][0]) !== kodNorm(o.pn)) return false; ok = true; }
    if (o.barcode && c.barcode !== undefined) { if (kodNorm(sh.getRange(r, c.barcode + 1, 1, 1).getValues()[0][0]) !== kodNorm(o.barcode)) return false; ok = true; }
    if (!ok && o.legacy && c.legacy !== undefined) { if (kodNorm(sh.getRange(r, c.legacy + 1, 1, 1).getValues()[0][0]) !== kodNorm(o.legacy)) return false; ok = true; }
    return ok;
  }
  if (row >= 2 && row <= n && pasuje(row)) return row;
  // wiersze się przesunęły (sortowanie, dopisane pozycje) — szukam po PN, potem po kodzie, potem po starym kodzie
  var keys = [['pn', o.pn], ['barcode', o.barcode], ['legacy', o.legacy]];
  for (var k = 0; k < keys.length; k++) {
    var pole = keys[k][0], val = kodNorm(keys[k][1]);
    if (!val || c[pole] === undefined || n < 2) continue;
    var col = sh.getRange(2, c[pole] + 1, n - 1, 1).getValues();
    for (var r = 0; r < col.length; r++) if (kodNorm(col[r][0]) === val) return r + 2;
  }
  return -1;
}

function wyjscie(o) {
  return ContentService.createTextOutput(JSON.stringify(o)).setMimeType(ContentService.MimeType.JSON);
}
