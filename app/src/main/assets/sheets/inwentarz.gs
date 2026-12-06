/**
 * Pixel Widget — inwentaryzacja sprzętu z arkusza (odczyt spisu + zmiany z telefonu + zestawienia).
 *
 * Instalacja (jednorazowo, w arkuszu ze spisem sprzętu):
 *  1. Rozszerzenia → Apps Script → wklej cały plik → Zapisz.
 *  2. Ustaw poniżej nazwy kart (puste = pierwsza karta), jeśli trzeba.
 *  3. Wdróż → Nowe wdrożenie → Aplikacja internetowa: „Wykonuj jako: Ja”, „Kto ma dostęp: Każdy” → Wdróż.
 *  4. Adres aplikacji internetowej wklej w Pixel Widget (Skaner sprzętu → Spis z arkusza).
 *
 * Spis (Twoje kolumny) rozpoznaję po nagłówkach: „Kod kreskowy”, „PN” / „Nr inwentarzowy”, „Stary kod” / „Kod KRZ”,
 * „Nazwa”, „Wartość”, „Właściciel” / „Osoba”, „Lokalizacja” / „Pokój”. Tych danych telefon NIE zmienia.
 * Telefon zapisuje tylko w swoich kolumnach (dopiszę je na końcu, jeśli ich nie ma):
 *   Uwagi · Akcja (zmiana miejsca / likwidacja) · Etap · Przenieść do · Nr protokołu · Data zmiany
 * Etapy:  zmiana miejsca: do przeniesienia → przeniesiono
 *         likwidacja:     do likwidacji → dokumenty wysłane → zlikwidowano
 * Zestawienia budowane od nowa po każdej zmianie (i z menu „Pixel Widget”):
 *   „Osoby” (rzeczy każdej osoby + co ma oddać i co do niej przyjdzie), „Przeniesienia”, „Likwidacja”.
 * Każda zmiana z telefonu ląduje też w karcie „Zmiany z telefonu” (kto, kiedy, stara i nowa wartość).
 */

var KLUCZ = '__KLUCZ__';
var KARTA_SPRZETU = '';                 // np. 'Sprzęt'; puste = pierwsza karta
var KARTA_PRACOWNIKOW = 'Pracownicy';   // lista osób (kolumna A albo kolumna z nagłówkiem „Imię i nazwisko”)
var PLIK_PRACOWNIKOW = '';              // id innego arkusza z listą osób (opcjonalnie)
var DZIENNIK = 'Zmiany z telefonu';
var ZEST = { osoby: 'Osoby', przen: 'Przeniesienia', likw: 'Likwidacja' };

var KOLUMNY = {
  barcode:  ['kod kreskowy', 'barcode', 'ean', 'kod paskowy', 'nr kodu', 'kod'],
  pn:       ['pn', 'p/n', 'p.n.', 'numer inwentarzowy', 'nr inwentarzowy', 'nr inw', 'inwentarz', 'nr ewid', 'numer ewid'],
  legacy:   ['stary kod', 'dawny kod', 'stary numer', 'kod krz', 'krz', 'symbol', 'kod kategorii', 'stary'],
  name:     ['nazwa', 'opis', 'przedmiot', 'sprzęt', 'sprzet', 'urządzenie'],
  value:    ['wartość', 'wartosc', 'cena', 'kwota'],
  target:   ['przenieść do', 'przeniesc do', 'do kogo'],
  owner:    ['właściciel', 'wlasciciel', 'osoba', 'użytkownik', 'uzytkownik', 'odpowiedzialn', 'pracownik', 'przypisan'],
  location: ['lokalizacja', 'pokój', 'pokoj', 'sala', 'pomieszczenie', 'miejsce'],
  notes:    ['uwagi', 'notatki', 'komentarz'],
  action:   ['akcja'],
  stage:    ['etap'],
  protocol: ['nr protokołu', 'nr protokolu', 'protokół', 'protokol'],
  changed:  ['data zmiany'],
  status:   ['status', 'stan']
};
var POLA = ['pn', 'legacy', 'barcode', 'name', 'value', 'target', 'owner', 'location', 'notes', 'action', 'stage', 'protocol', 'changed', 'status'];
/** Pola, które zapisuje telefon (i nagłówki nowych kolumn). */
var NOWE = { notes: 'Uwagi', action: 'Akcja', stage: 'Etap', target: 'Przenieść do', protocol: 'Nr protokołu', location: 'Lokalizacja', changed: 'Data zmiany' };
var KOL_DZ = ['seq', 'opId', 'czas', 'urządzenie', 'wiersz', 'PN', 'kod', 'nazwa', 'pole', 'było', 'jest', 'wynik'];
var ETAPY_PRZEN = ['do przeniesienia', 'przeniesiono'];
var ETAPY_LIKW = ['do likwidacji', 'dokumenty wysłane', 'zlikwidowano'];

function norm(s) { return String(s == null ? '' : s).toLowerCase().replace(/\s+/g, ' ').trim(); }
function kodNorm(s) { return String(s == null ? '' : s).toUpperCase().replace(/[\s\-_.\/]/g, ''); }

function karta(ss) {
  if (KARTA_SPRZETU) { var k = ss.getSheetByName(KARTA_SPRZETU); if (k) return k; }
  var all = ss.getSheets();
  for (var i = 0; i < all.length; i++) {
    var n = all[i].getName();
    if (n !== DZIENNIK && n !== ZEST.osoby && n !== ZEST.przen && n !== ZEST.likw && n !== KARTA_PRACOWNIKOW) return all[i];
  }
  return all[0];
}

/** Numery kolumn (od 0) po nagłówkach; dokładne trafienie wygrywa z „zawiera”. */
function kolumny(head) {
  var out = {}, used = {};
  for (var pass = 0; pass < 2; pass++) {
    for (var p = 0; p < POLA.length; p++) {
      var pole = POLA[p];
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

function tekst(x) {
  if (x === null || x === undefined) return '';
  if (Object.prototype.toString.call(x) === '[object Date]') return Utilities.formatDate(x, Session.getScriptTimeZone(), 'yyyy-MM-dd HH:mm');
  return String(x);
}

/** Cały spis jako lista obiektów (wiersz, pola). */
function pozycje(sh) {
  var n = sh.getLastRow(), m = sh.getLastColumn();
  if (n < 1 || m < 1) return { c: {}, head: [], items: [] };
  var vals = sh.getRange(1, 1, n, m).getValues();
  var c = kolumny(vals[0]);
  var items = [];
  for (var r = 1; r < vals.length; r++) {
    var it = { row: r + 1 }, any = false;
    for (var pole in c) { it[pole] = tekst(vals[r][c[pole]]); if (it[pole] !== '' && pole !== 'changed') any = true; }
    if (any) items.push(it);
  }
  return { c: c, head: vals[0], items: items };
}

function doGet(e) {
  var p = (e && e.parameter) || {};
  if (p.action !== 'data') return wyjscie({ ok: true, app: 'pixelwidget-inwentarz', wersja: 2 });
  if (KLUCZ && p.key !== KLUCZ) return wyjscie({ ok: false, error: 'zły klucz' });
  var ss = SpreadsheetApp.getActiveSpreadsheet();
  var sh = karta(ss);
  var d = pozycje(sh);
  var cols = {};
  for (var k in d.c) cols[k] = String(d.head[d.c[k]]);
  return wyjscie({ ok: true, sheet: sh.getName(), cols: cols, items: d.items, people: osoby(ss, d.items) });
}

/** Lista osób: karta „Pracownicy” (albo inny plik) + wszyscy właściciele i adresaci przeniesień ze spisu. */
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
  for (var j = 0; j < items.length; j++) { dodaj(items[j].owner); dodaj(items[j].target); }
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
  function kolumna(pole) {
    if (c[pole] === undefined) { m++; sh.getRange(1, m, 1, 1).setValues([[NOWE[pole]]]); c[pole] = m - 1; }
    return c[pole];
  }
  var applied = [], results = [], wpisy = [], dotkniete = {};
  var teraz = new Date();
  var ops = req.ops || [];
  for (var j = 0; j < ops.length; j++) {
    var o = ops[j];
    if (!o || !o.opId || !o.field) continue;
    if (znane[o.opId]) { applied.push(o.opId); results.push({ opId: o.opId, ok: true, msg: 'już zapisane' }); continue; }
    var pole = String(o.field);
    if (!NOWE[pole] || pole === 'changed') { applied.push(o.opId); results.push({ opId: o.opId, ok: false, msg: 'tego pola telefon nie zmienia' }); continue; }
    var col = kolumna(pole);
    var row = znajdz(sh, c, o);
    seq++;
    if (row < 2) {
      wpisy.push([seq, o.opId, teraz, String(req.device || ''), '', o.pn || '', o.barcode || '', o.name || '', pole, '', String(o.value), 'nie znaleziono w spisie']);
      results.push({ opId: o.opId, ok: false, msg: 'nie znaleziono w spisie' });
    } else {
      var cell = sh.getRange(row, col + 1, 1, 1);
      var bylo = cell.getValues()[0][0];
      cell.setValues([[String(o.value)]]);
      if (pole === 'action' || pole === 'stage' || pole === 'target') dotkniete[row] = true;
      var nazwa = c.name !== undefined ? sh.getRange(row, c.name + 1, 1, 1).getValues()[0][0] : '';
      wpisy.push([seq, o.opId, teraz, String(req.device || ''), row, o.pn || '', o.barcode || '', String(nazwa), pole, tekst(bylo), String(o.value), 'ok']);
      results.push({ opId: o.opId, ok: true, row: row });
    }
    znane[o.opId] = true;
    applied.push(o.opId);
  }
  var stamp = Utilities.formatDate(teraz, Session.getScriptTimeZone(), 'yyyy-MM-dd HH:mm');
  var rowsTouched = Object.keys(dotkniete);
  if (rowsTouched.length) { var cc = kolumna('changed'); for (var t = 0; t < rowsTouched.length; t++) sh.getRange(Number(rowsTouched[t]), cc + 1, 1, 1).setValues([[stamp]]); }
  if (wpisy.length) dz.getRange(dz.getLastRow() + 1, 1, wpisy.length, KOL_DZ.length).setValues(wpisy);
  if (wpisy.length) zestawienia(ss);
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

// ---------- zestawienia ----------

function przenoszone(it) { return norm(it.action) === 'zmiana miejsca'; }
function likwidowane(it) { return norm(it.action) === 'likwidacja'; }
function kwota(s) { var v = parseFloat(String(s || '').replace(/\s/g, '').replace(/zł/i, '').replace(',', '.')); return isNaN(v) ? 0 : v; }
function zl(v) { return (Math.round(v * 100) / 100).toFixed(2).replace('.', ',') + ' zł'; }
function etapNr(lista, e) { var i = lista.indexOf(norm(e)); return i < 0 ? 0 : i; }

function zapiszKarte(ss, nazwa, wiersze) {
  var sh = ss.getSheetByName(nazwa) || ss.insertSheet(nazwa);
  sh.clearContents();
  var w = 0;
  for (var i = 0; i < wiersze.length; i++) w = Math.max(w, wiersze[i].length);
  for (var j = 0; j < wiersze.length; j++) while (wiersze[j].length < w) wiersze[j].push('');
  if (wiersze.length) sh.getRange(1, 1, wiersze.length, w).setValues(wiersze);
}

/** Zestawienia z bieżącego spisu: Osoby, Przeniesienia, Likwidacja. */
function zestawienia(ss) {
  ss = ss || SpreadsheetApp.getActiveSpreadsheet();
  var items = pozycje(karta(ss)).items;

  // Przeniesienia: najpierw te do zrobienia
  var pr = items.filter(przenoszone);
  pr.sort(function (a, b) { return etapNr(ETAPY_PRZEN, a.stage) - etapNr(ETAPY_PRZEN, b.stage) || String(a.target).localeCompare(String(b.target)); });
  var doZrob = pr.filter(function (x) { return etapNr(ETAPY_PRZEN, x.stage) === 0; }).length;
  var w1 = [['Do przeniesienia: ' + doZrob + ' · przeniesiono: ' + (pr.length - doZrob)],
    ['Etap', 'Nazwa', 'PN', 'Kod', 'Od (osoba)', 'Do', 'Lokalizacja', 'Uwagi', 'Data zmiany', 'Wiersz spisu']];
  pr.forEach(function (x) { w1.push([x.stage || 'do przeniesienia', x.name || '', x.pn || '', x.barcode || x.legacy || '', x.owner || '', x.target || '', x.location || '', x.notes || '', x.changed || '', x.row]); });
  zapiszKarte(ss, ZEST.przen, w1);

  // Likwidacja: etapami, z sumą wartości
  var li = items.filter(likwidowane);
  li.sort(function (a, b) { return etapNr(ETAPY_LIKW, a.stage) - etapNr(ETAPY_LIKW, b.stage) || String(a.name).localeCompare(String(b.name)); });
  var sum = ETAPY_LIKW.map(function (e) { var l = li.filter(function (x) { return etapNr(ETAPY_LIKW, x.stage) === ETAPY_LIKW.indexOf(e); }); return e + ': ' + l.length + ' (' + zl(l.reduce(function (s, x) { return s + kwota(x.value); }, 0)) + ')'; });
  var w2 = [[sum.join(' · ')], ['Etap', 'Nazwa', 'PN', 'Kod', 'Wartość', 'Osoba', 'Nr protokołu', 'Uwagi', 'Data zmiany', 'Wiersz spisu']];
  li.forEach(function (x) { w2.push([x.stage || 'do likwidacji', x.name || '', x.pn || '', x.barcode || x.legacy || '', x.value || '', x.owner || '', x.protocol || '', x.notes || '', x.changed || '', x.row]); });
  zapiszKarte(ss, ZEST.likw, w2);

  // Osoby: każda osoba z jej rzeczami + co ma oddać / co do niej przyjdzie (osoba w kolumnie A — łatwo filtrować)
  var ludzie = {};
  function grupa(n) { n = String(n || '').trim() || '(bez osoby)'; return ludzie[n] || (ludzie[n] = { mam: [], przyjdzie: [] }); }
  items.forEach(function (x) {
    grupa(x.owner).mam.push(x);
    if (przenoszone(x) && etapNr(ETAPY_PRZEN, x.stage) === 0 && x.target) grupa(x.target).przyjdzie.push(x);
  });
  var w3 = [['Osoba', 'Nazwa', 'PN', 'Kod', 'Wartość', 'Lokalizacja', 'Do zrobienia', 'Uwagi']];
  Object.keys(ludzie).sort(function (a, b) { return a.localeCompare(b); }).forEach(function (n) {
    var g = ludzie[n];
    var oddac = g.mam.filter(function (x) { return (przenoszone(x) && etapNr(ETAPY_PRZEN, x.stage) === 0) || (likwidowane(x) && etapNr(ETAPY_LIKW, x.stage) < 2); }).length;
    w3.push([n, '— ' + g.mam.length + ' poz.' + (oddac ? ', do zrobienia: ' + oddac : '') + (g.przyjdzie.length ? ', przyjdzie: ' + g.przyjdzie.length : ''), '', '', zl(g.mam.reduce(function (s, x) { return s + kwota(x.value); }, 0)), '', '', '']);
    g.mam.forEach(function (x) {
      var co = '';
      if (przenoszone(x)) co = etapNr(ETAPY_PRZEN, x.stage) === 0 ? '→ przenieść do: ' + (x.target || '?') : '✓ przeniesiono do: ' + (x.target || '?');
      else if (likwidowane(x)) co = '🗑 ' + (x.stage || 'do likwidacji');
      w3.push([n, x.name || '', x.pn || '', x.barcode || x.legacy || '', x.value || '', x.location || '', co, x.notes || '']);
    });
    g.przyjdzie.forEach(function (x) { w3.push([n, x.name || '', x.pn || '', x.barcode || x.legacy || '', x.value || '', x.location || '', '← przyjdzie od: ' + (x.owner || '?'), x.notes || '']); });
    w3.push(['', '', '', '', '', '', '', '']);
  });
  zapiszKarte(ss, ZEST.osoby, w3);
}

/** Menu w arkuszu. */
function onOpen() {
  try { SpreadsheetApp.getUi().createMenu('Pixel Widget').addItem('Odśwież zestawienia', 'zestawienia').addToUi(); } catch (err) {}
}

/** Ręczna zmiana w spisie (np. etap wpisany w arkuszu) → odśwież zestawienia. */
function onEdit(e) {
  try {
    if (!e || !e.range) return;
    var ss = SpreadsheetApp.getActiveSpreadsheet();
    if (e.range.getSheet().getName() !== karta(ss).getName()) return;
    zestawienia(ss);
  } catch (err) {}
}

function wyjscie(o) {
  return ContentService.createTextOutput(JSON.stringify(o)).setMimeType(ContentService.MimeType.JSON);
}
