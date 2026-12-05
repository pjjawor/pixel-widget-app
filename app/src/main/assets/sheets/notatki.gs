/**
 * Pixel Widget — synchronizacja notatek i zadań z tym arkuszem.
 *
 * Jak zainstalować (jednorazowo):
 *  1. W arkuszu: Rozszerzenia → Apps Script. Usuń przykładowy kod i wklej cały ten plik. Zapisz.
 *  2. Wdróż → Nowe wdrożenie → typ „Aplikacja internetowa”.
 *     Wykonuj jako: Ja.  Kto ma dostęp: Każdy.  → Wdróż → zezwól na dostęp do arkusza.
 *  3. Skopiuj „URL aplikacji internetowej” i wklej go w Pixel Widget (Narzędzia → Notatki / Zadania → Arkusz Google).
 *
 * Jak to działa:
 *  - Każda zmiana z telefonu to osobna operacja z unikalnym identyfikatorem (wysłana dwa razy — zapisze się raz).
 *  - Zmiany dotyczą pojedynczych pól (tytuł, treść, zrobione, kolejność), wygrywa późniejsza — szybkie zmiany
 *    na dwóch urządzeniach nie nadpisują sobie nawzajem innych pól.
 *  - Usunięcie jest ostateczne (późniejsza edycja nie przywraca usuniętego wpisu).
 *  - Karta „Zmiany” to pełny dziennik; karty „Zadania” i „Notatki” są z niego budowane od nowa.
 *  - Możesz edytować karty „Zadania” i „Notatki” ręcznie: zmiana trafi do telefonów. Nowy wiersz bez id dostanie id.
 *    Żeby usunąć wpis z arkusza, wpisz cokolwiek w kolumnie „usuń”.
 */

var KLUCZ = '__KLUCZ__';   // ten sam klucz jest w aplikacji — chroni arkusz przed obcymi
var ZMIANY = 'Zmiany';
var KARTY = { todo: 'Zadania', note: 'Notatki' };
var POLA = {
  todo: ['title', 'done', 'order'],
  note: ['title', 'body', 'order']
};
var NAGLOWKI = {
  todo: ['id', 'zadanie', 'zrobione', 'kolejność', 'zmieniono', 'usuń'],
  note: ['id', 'tytuł', 'treść', 'kolejność', 'zmieniono', 'usuń']
};
var KOL_ZMIAN = ['seq', 'opId', 'id', 'rodzaj', 'pole', 'wartość', 'ts', 'urządzenie', 'czas serwera'];

function doGet(e) {
  return wyjscie({ ok: true, app: 'pixelwidget-notatki', wersja: 2 });
}

function doPost(e) {
  var req;
  try { req = JSON.parse(e.postData.contents); } catch (err) { return wyjscie({ ok: false, error: 'zły format' }); }
  if (KLUCZ && req.key !== KLUCZ) return wyjscie({ ok: false, error: 'zły klucz' });
  var lock = LockService.getScriptLock();
  lock.waitLock(30000);
  try {
    return wyjscie(synchronizuj(req));
  } finally {
    lock.releaseLock();
  }
}

/** Rdzeń: przyjmuje operacje klienta (idempotentnie), oddaje zmiany od `since`. */
function synchronizuj(req) {
  var ss = SpreadsheetApp.getActiveSpreadsheet();
  var log = kartaZmian(ss);
  var rows = wiersze(log);
  var znane = {};
  var seq = 0;
  for (var i = 0; i < rows.length; i++) { znane[rows[i][1]] = true; seq = Math.max(seq, Number(rows[i][0]) || 0); }
  var applied = [];
  var nowe = [];
  var teraz = new Date().getTime();
  var ops = req.ops || [];
  for (var j = 0; j < ops.length; j++) {
    var o = ops[j];
    if (!o || !o.opId || !o.id || !o.kind || !o.field) continue;
    if (!KARTY[o.kind]) continue;
    if (!znane[o.opId]) {
      seq++;
      var r = [seq, String(o.opId), String(o.id), String(o.kind), String(o.field), o.value == null ? '' : String(o.value), Number(o.ts) || teraz, String(req.device || ''), teraz];
      nowe.push(r);
      rows.push(r);
      znane[o.opId] = true;
    }
    applied.push(o.opId);   // także powtórki — klient może je usunąć z kolejki
  }
  if (nowe.length) {
    log.getRange(log.getLastRow() + 1, 1, nowe.length, KOL_ZMIAN.length).setValues(nowe);
    przebuduj(ss, rows);
  }
  var since = Number(req.since) || 0;
  var changes = [];
  for (var k = 0; k < rows.length; k++) {
    var w = rows[k];
    if (Number(w[0]) > since) changes.push({ seq: Number(w[0]), opId: String(w[1]), id: String(w[2]), kind: String(w[3]), field: String(w[4]), value: String(w[5]), ts: Number(w[6]), device: String(w[7]) });
  }
  return { ok: true, applied: applied, seq: seq, changes: changes };
}

function kartaZmian(ss) {
  var sh = ss.getSheetByName(ZMIANY);
  if (!sh) {
    sh = ss.insertSheet(ZMIANY);
    sh.getRange(1, 1, 1, KOL_ZMIAN.length).setValues([KOL_ZMIAN]);
  }
  return sh;
}

function wiersze(sh) {
  var n = sh.getLastRow();
  if (n < 2) return [];
  return sh.getRange(2, 1, n - 1, KOL_ZMIAN.length).getValues();
}

/** Stan z dziennika: pole po polu wygrywa późniejsza zmiana (ts, potem urządzenie, potem seq); usunięcie jest ostateczne. */
function stan(rows) {
  var s = { todo: {}, note: {} };
  for (var i = 0; i < rows.length; i++) {
    var r = rows[i];
    var kind = String(r[3]), id = String(r[2]), field = String(r[4]);
    if (!s[kind]) continue;
    var rec = s[kind][id] || (s[kind][id] = { id: id, f: {}, t: {}, deleted: false, last: 0 });
    var ts = Number(r[6]) || 0, dev = String(r[7]), seq = Number(r[0]);
    rec.last = Math.max(rec.last, ts);
    if (field === '_deleted') { if (String(r[5]) === '1') rec.deleted = true; continue; }
    var old = rec.t[field];
    if (!old || nowsze([ts, dev, seq], old)) { rec.f[field] = String(r[5]); rec.t[field] = [ts, dev, seq]; }
  }
  return s;
}

function nowsze(a, b) {
  if (a[0] !== b[0]) return a[0] > b[0];
  if (a[1] !== b[1]) return a[1] > b[1];
  return a[2] > b[2];
}

/** Karty „Zadania” i „Notatki” budowane od nowa ze stanu (posortowane po kolejności). */
function przebuduj(ss, rows) {
  var s = stan(rows);
  for (var kind in KARTY) {
    var sh = ss.getSheetByName(KARTY[kind]) || ss.insertSheet(KARTY[kind]);
    var lista = [];
    for (var id in s[kind]) { var rec = s[kind][id]; if (!rec.deleted) lista.push(rec); }
    lista.sort(function (a, b) { return (Number(a.f.order) || 0) - (Number(b.f.order) || 0); });
    var out = [NAGLOWKI[kind]];
    for (var i = 0; i < lista.length; i++) {
      var r = lista[i];
      var kiedy = r.last ? new Date(r.last) : '';
      if (kind === 'todo') out.push([r.id, r.f.title || '', r.f.done === '1', Number(r.f.order) || 0, kiedy, '']);
      else out.push([r.id, r.f.title || '', r.f.body || '', Number(r.f.order) || 0, kiedy, '']);
    }
    sh.clearContents();
    sh.getRange(1, 1, out.length, out[0].length).setValues(out);
  }
}

/** Ręczna edycja kart „Zadania” / „Notatki” → wpis w dzienniku (telefony dostaną ją przy synchronizacji). */
function onEdit(e) {
  if (!e || !e.range) return;
  var sh = e.range.getSheet();
  var kind = null;
  for (var k in KARTY) if (KARTY[k] === sh.getName()) kind = k;
  if (!kind) return;
  var row = e.range.getRow();
  if (row < 2) return;
  var lock = LockService.getScriptLock();
  lock.waitLock(30000);
  try {
    var vals = sh.getRange(row, 1, 1, NAGLOWKI[kind].length).getValues()[0];
    var id = String(vals[0] || '');
    var teraz = new Date().getTime();
    if (!id) { id = 'a' + Utilities.getUuid().replace(/-/g, '').substring(0, 15); sh.getRange(row, 1).setValue(id); }
    var ops = [];
    var op = function (field, value) { ops.push({ opId: 'e' + Utilities.getUuid(), id: id, kind: kind, field: field, value: value, ts: teraz }); };
    if (String(vals[5] || '') !== '') op('_deleted', '1');
    else if (kind === 'todo') { op('title', String(vals[1])); op('done', (vals[2] === true || String(vals[2]).toLowerCase() === 'true' || vals[2] === 1 || String(vals[2]) === 'x') ? '1' : '0'); op('order', String(Number(vals[3]) || row)); }
    else { op('title', String(vals[1])); op('body', String(vals[2])); op('order', String(Number(vals[3]) || row)); }
    synchronizuj({ key: KLUCZ, device: 'arkusz', since: 0, ops: ops });
  } finally {
    lock.releaseLock();
  }
}

function wyjscie(o) {
  return ContentService.createTextOutput(JSON.stringify(o)).setMimeType(ContentService.MimeType.JSON);
}
