// Atrapa usług Google Apps Script (tylko to, czego używają nasze skrypty): arkusz w pamięci.
var __ss = { sheets: {} };
function __Sheet(name) { this.name = name; this.data = []; }
__Sheet.prototype.getName = function () { return this.name; };
__Sheet.prototype.getLastRow = function () { return this.data.length; };
__Sheet.prototype.getLastColumn = function () { var m = 0; for (var i = 0; i < this.data.length; i++) m = Math.max(m, this.data[i].length); return m; };
__Sheet.prototype.clearContents = function () { this.data = []; };
__Sheet.prototype.appendRow = function (r) { this.data.push(r.slice()); };
__Sheet.prototype.getRange = function (row, col, nr, nc) { return new __Range(this, row, col, nr || 1, nc || 1); };
__Sheet.prototype.getDataRange = function () { return new __Range(this, 1, 1, Math.max(1, this.getLastRow()), Math.max(1, this.getLastColumn())); };
function __Range(sh, row, col, nr, nc) { this.sh = sh; this.row = row; this.col = col; this.nr = nr; this.nc = nc; }
__Range.prototype.getSheet = function () { return this.sh; };
__Range.prototype.getRow = function () { return this.row; };
__Range.prototype.getValues = function () {
  var out = [];
  for (var r = 0; r < this.nr; r++) { var line = []; var src = this.sh.data[this.row - 1 + r] || []; for (var c = 0; c < this.nc; c++) { var v = src[this.col - 1 + c]; line.push(v === undefined ? '' : v); } out.push(line); }
  return out;
};
__Range.prototype.setValues = function (vals) {
  if (vals.length !== this.nr || vals[0].length !== this.nc) throw new Error('setValues: zły rozmiar ' + vals.length + 'x' + vals[0].length + ' zamiast ' + this.nr + 'x' + this.nc);
  for (var r = 0; r < this.nr; r++) { var line = this.sh.data[this.row - 1 + r] || (this.sh.data[this.row - 1 + r] = []); for (var c = 0; c < this.nc; c++) line[this.col - 1 + c] = vals[r][c]; }
  for (var i = 0; i < this.sh.data.length; i++) if (!this.sh.data[i]) this.sh.data[i] = [];
};
__Range.prototype.setValue = function (v) { this.setValues([[v]]); };
var SpreadsheetApp = {
  getActiveSpreadsheet: function () { return __ssApi; },
  openById: function () { return __ssApi; }
};
var __ssApi = {
  getSheetByName: function (n) { return __ss.sheets[n] || null; },
  insertSheet: function (n) { var s = new __Sheet(n); __ss.sheets[n] = s; return s; },
  getSheets: function () { var a = []; for (var k in __ss.sheets) a.push(__ss.sheets[k]); return a; }
};
var LockService = { getScriptLock: function () { return { waitLock: function () {}, releaseLock: function () {}, tryLock: function () { return true; } }; } };
var __uuid = 0;
var Utilities = { getUuid: function () { __uuid++; return 'uuid-' + __uuid + '-0000-0000'; } };
var ContentService = { MimeType: { JSON: 'json' }, createTextOutput: function (s) { return { text: s, setMimeType: function () { return this; }, getContent: function () { return this.text; } }; } };
var CacheService = { getScriptCache: function () { var m = {}; return { get: function (k) { return m[k] || null; }, put: function (k, v) { m[k] = v; } }; } };
function __post(body) { return doPost({ postData: { contents: body } }).getContent(); }
function __get(params) { return doGet({ parameter: params || {} }).getContent(); }
function __sheet(name) { var s = __ss.sheets[name]; return s ? JSON.stringify(s.data) : null; }
function __edit(name, row, col, value) { var s = __ss.sheets[name]; s.getRange(row, col).setValue(value); onEdit({ range: s.getRange(row, col) }); }
function __setRow(name, row, values) { var s = __ss.sheets[name] || __ssApi.insertSheet(name); s.getRange(row, 1, 1, values.length).setValues([values]); }
function __setRowJson(name, row, json) { __setRow(name, row, JSON.parse(json)); }
function __getQuery(qs) {
  var p = {};
  String(qs || '').split('&').forEach(function (kv) { if (!kv) return; var i = kv.indexOf('='); p[decodeURIComponent(i < 0 ? kv : kv.substring(0, i))] = i < 0 ? '' : decodeURIComponent(kv.substring(i + 1).replace(/\+/g, ' ')); });
  return doGet({ parameter: p }).getContent();
}
function __insertRowAt(name, row, json) { var s = __ss.sheets[name]; s.data.splice(row - 1, 0, JSON.parse(json)); }
Utilities.formatDate = function (d, tz, f) { var p = function (n) { return (n < 10 ? '0' : '') + n; }; return d.getFullYear() + '-' + p(d.getMonth() + 1) + '-' + p(d.getDate()) + ' ' + p(d.getHours()) + ':' + p(d.getMinutes()); };
var Session = { getScriptTimeZone: function () { return 'Europe/Warsaw'; } };
