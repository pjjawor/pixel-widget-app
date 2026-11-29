package com.pixelwidget

import android.app.Activity
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Zadania i notatki.
 *  Zadania: lista w telefonie albo Google Tasks (synchronizacja w obie strony).
 *  Notatki (można włączyć jedno albo oba):
 *   - Google Keep: przycisk zapisuje notatkę w Keep (Keep nie ma API do odczytu dla kont prywatnych),
 *   - Google Tasks: notatki jako osobna lista „Notatki”, widoczna też w Gmailu, Kalendarzu i aplikacji Tasks.
 *  Notatki zawsze są też zapisywane w telefonie, więc widget ma co pokazać.
 */
object TaskRepo {
    private const val PREFS = "pixelwidget_tasks"
    private const val SCOPE = "https://www.googleapis.com/auth/tasks"
    const val REQ_AUTH = 301

    class T(val key: String, val title: String, val done: Boolean, val due: Long = 0L, val notes: String = "")

    private fun p(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ---------- ustawienia ----------
    fun googleTasks(ctx: Context) = p(ctx).getBoolean("googleTasks", false)
    fun setGoogleTasks(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("googleTasks", on).apply()
    fun notesKeep(ctx: Context) = p(ctx).getBoolean("notesKeep", true)
    fun setNotesKeep(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("notesKeep", on).apply()
    fun notesGoogle(ctx: Context) = p(ctx).getBoolean("notesGoogle", false)
    fun setNotesGoogle(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("notesGoogle", on).apply()
    fun lastError(ctx: Context): String = p(ctx).getString("error", "")!!
    fun signedIn(ctx: Context) = p(ctx).getBoolean("signedIn", false)
    fun usesGoogle(ctx: Context) = googleTasks(ctx) || notesGoogle(ctx)

    // ---------- zadania ----------
    fun tasks(ctx: Context): List<T> {
        if (googleTasks(ctx) && signedIn(ctx)) {
            val cached = cache(ctx, "tasks")
            if (cached != null) return cached
        }
        return Todo.load(ctx).mapIndexed { i, it -> T("l:$i", it.text, it.done) }
    }

    fun toggle(ctx: Context, key: String) {
        if (key.startsWith("l:")) {
            key.removePrefix("l:").toIntOrNull()?.let { Todo.toggle(ctx, it) }
            return
        }
        // Google: od razu w pamięci podręcznej, potem w tle na serwerze
        val list = cache(ctx, "tasks")?.toMutableList() ?: return
        val i = list.indexOfFirst { it.key == key }
        if (i < 0) return
        val t = list[i]
        list[i] = T(t.key, t.title, !t.done, t.due, t.notes)
        storeCache(ctx, "tasks", list.sortedBy { it.done })
        Thread {
            try {
                val (listId, taskId) = key.removePrefix("g:").split('/', limit = 2).let { it[0] to it[1] }
                api(ctx, "PATCH", "lists/$listId/tasks/$taskId", JSONObject().put("status", if (!t.done) "completed" else "needsAction"))
            } catch (e: Throwable) {
                error(ctx, e)
            }
            Updater.updateAll(ctx)
        }.start()
    }

    fun addTask(ctx: Context, title: String) {
        if (googleTasks(ctx) && signedIn(ctx)) {
            Thread {
                try {
                    api(ctx, "POST", "lists/${taskListId(ctx)}/tasks", JSONObject().put("title", title))
                    sync(ctx)
                } catch (e: Throwable) {
                    error(ctx, e)
                }
                Updater.updateAll(ctx)
            }.start()
        } else {
            val l = Todo.load(ctx)
            l.add(0, Todo.Item(title, false))
            Todo.save(ctx, l)
        }
    }

    // ---------- notatki ----------
    fun notes(ctx: Context): List<T> {
        if (notesGoogle(ctx) && signedIn(ctx)) cache(ctx, "notes")?.let { return it }
        return localNotes(ctx)
    }

    fun localNotes(ctx: Context): List<T> = try {
        val a = JSONArray(p(ctx).getString("localNotes", "[]"))
        List(a.length()) { i -> a.getJSONObject(i).let { T("n:$i", it.optString("t"), false, it.optLong("at"), it.optString("b")) } }
    } catch (_: Throwable) {
        emptyList()
    }

    fun saveLocalNote(ctx: Context, index: Int, title: String, body: String) {
        val a = try { JSONArray(p(ctx).getString("localNotes", "[]")) } catch (_: Throwable) { JSONArray() }
        val o = JSONObject().put("t", title).put("b", body).put("at", System.currentTimeMillis())
        val out = JSONArray()
        if (index < 0) out.put(o)
        for (i in 0 until a.length()) out.put(if (i == index) o else a.getJSONObject(i))
        p(ctx).edit().putString("localNotes", out.toString()).apply()
    }

    fun deleteLocalNote(ctx: Context, index: Int) {
        val a = try { JSONArray(p(ctx).getString("localNotes", "[]")) } catch (_: Throwable) { JSONArray() }
        val out = JSONArray()
        for (i in 0 until a.length()) if (i != index) out.put(a.getJSONObject(i))
        p(ctx).edit().putString("localNotes", out.toString()).apply()
    }

    /** Wysyła notatkę do Google Tasks (lista „Notatki”) w tle. */
    fun pushNoteToGoogle(ctx: Context, title: String, body: String) {
        Thread {
            try {
                api(ctx, "POST", "lists/${notesListId(ctx)}/tasks", JSONObject().put("title", title).put("notes", body))
                sync(ctx)
            } catch (e: Throwable) {
                error(ctx, e)
            }
            Updater.updateAll(ctx)
        }.start()
    }

    /** Intent „zapisz w Google Keep” (Keep otwiera się z gotową notatką). */
    fun keepIntent(ctx: Context, title: String, body: String): Intent {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, title)
            .putExtra(Intent.EXTRA_TEXT, if (body.isEmpty()) title else body)
        val keep = "com.google.android.keep"
        return try {
            ctx.packageManager.getPackageInfo(keep, 0)
            i.setPackage(keep)
        } catch (_: Throwable) {
            Intent.createChooser(i, "Zapisz notatkę")
        }
    }

    fun openKeep(ctx: Context): Intent? = ctx.packageManager.getLaunchIntentForPackage("com.google.android.keep")

    // ---------- Google: logowanie ----------
    private fun request() = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(SCOPE))).build()

    /** Logowanie z ekranu ustawień: pokazuje okno zgody Google, jeśli trzeba. */
    fun signIn(activity: Activity, done: (Boolean, String) -> Unit) {
        Identity.getAuthorizationClient(activity).authorize(request())
            .addOnSuccessListener { r ->
                if (r.hasResolution()) {
                    try {
                        activity.startIntentSenderForResult(r.pendingIntent!!.intentSender, REQ_AUTH, null, 0, 0, 0)
                    } catch (e: Throwable) {
                        done(false, e.message ?: "błąd")
                    }
                } else {
                    p(activity).edit().putBoolean("signedIn", true).putString("error", "").apply()
                    Thread { sync(activity.applicationContext); Updater.updateAll(activity.applicationContext) }.start()
                    done(true, "")
                }
            }
            .addOnFailureListener { e ->
                val msg = e.message ?: "błąd"
                p(activity).edit().putString("error", msg).apply()
                done(false, msg)
            }
    }

    /** Wynik okna zgody (z onActivityResult). */
    fun onAuthResult(activity: Activity, data: Intent?): Boolean = try {
        val r = Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(data)
        val ok = r.accessToken != null
        if (ok) {
            p(activity).edit().putBoolean("signedIn", true).putString("error", "").apply()
            Thread { sync(activity.applicationContext); Updater.updateAll(activity.applicationContext) }.start()
        }
        ok
    } catch (e: Throwable) {
        p(activity).edit().putString("error", e.message ?: "błąd").apply()
        false
    }

    fun signOut(ctx: Context) {
        p(ctx).edit().putBoolean("signedIn", false).remove("tasks").remove("notes").remove("taskList").remove("notesList").apply()
    }

    /** Token dostępu bez okna (w tle); null = trzeba zalogować się w ustawieniach. */
    private fun token(ctx: Context): String {
        val r = com.google.android.gms.tasks.Tasks.await(Identity.getAuthorizationClient(ctx).authorize(request()), 20, TimeUnit.SECONDS)
        if (r.hasResolution() || r.accessToken == null) {
            p(ctx).edit().putBoolean("signedIn", false).apply()
            throw IllegalStateException("Zaloguj się ponownie do Google w ustawieniach")
        }
        return r.accessToken!!
    }

    private fun api(ctx: Context, method: String, path: String, body: JSONObject? = null, tok: String? = null): JSONObject {
        val t = tok ?: token(ctx)
        val url = URL("https://tasks.googleapis.com/tasks/v1/$path")
        val c = url.openConnection() as HttpURLConnection
        if (method == "PATCH") {
            c.requestMethod = "POST"
            c.setRequestProperty("X-HTTP-Method-Override", "PATCH")
        } else c.requestMethod = method
        c.connectTimeout = 15000
        c.readTimeout = 15000
        c.setRequestProperty("Authorization", "Bearer $t")
        if (body != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
        }
        val code = c.responseCode
        val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        c.disconnect()
        if (code !in 200..299) throw IllegalStateException("Google Tasks: HTTP $code ${text.take(160)}")
        return if (text.isBlank()) JSONObject() else JSONObject(text)
    }

    private fun taskListId(ctx: Context): String = p(ctx).getString("taskList", null) ?: "@default"

    private fun notesListId(ctx: Context, tok: String? = null): String {
        p(ctx).getString("notesList", null)?.let { return it }
        val lists = api(ctx, "GET", "users/@me/lists?maxResults=100", tok = tok).optJSONArray("items") ?: JSONArray()
        for (i in 0 until lists.length()) {
            val o = lists.getJSONObject(i)
            if (o.optString("title").equals("Notatki", true)) {
                p(ctx).edit().putString("notesList", o.getString("id")).apply()
                return o.getString("id")
            }
        }
        val created = api(ctx, "POST", "users/@me/lists", JSONObject().put("title", "Notatki"), tok)
        p(ctx).edit().putString("notesList", created.getString("id")).apply()
        return created.getString("id")
    }

    /** Pobiera zadania i notatki z Google (wywoływać poza wątkiem UI). */
    fun sync(ctx: Context) {
        if (!usesGoogle(ctx) || !signedIn(ctx)) return
        try {
            val tok = token(ctx)
            if (googleTasks(ctx)) storeCache(ctx, "tasks", fetch(ctx, taskListId(ctx), tok, true))
            if (notesGoogle(ctx)) storeCache(ctx, "notes", fetch(ctx, notesListId(ctx, tok), tok, false))
            p(ctx).edit().putString("error", "").putLong("syncAt", System.currentTimeMillis()).apply()
        } catch (e: Throwable) {
            error(ctx, e)
        }
    }

    private fun fetch(ctx: Context, listId: String, tok: String, withDone: Boolean): List<T> {
        val q = "lists/" + URLEncoder.encode(listId, "UTF-8") + "/tasks?maxResults=100&showHidden=false&showCompleted=$withDone"
        val items = api(ctx, "GET", q, tok = tok).optJSONArray("items") ?: JSONArray()
        val out = ArrayList<T>()
        for (i in 0 until items.length()) {
            val o = items.getJSONObject(i)
            if (o.optString("title").isBlank()) continue
            if (o.has("parent")) continue  // podzadania pomijamy
            val due = try { java.time.Instant.parse(o.optString("due")).toEpochMilli() } catch (_: Throwable) { 0L }
            out.add(T("g:$listId/${o.getString("id")}", o.getString("title"), o.optString("status") == "completed", due, o.optString("notes")))
        }
        return out.sortedWith(compareBy({ it.done }, { if (it.due == 0L) Long.MAX_VALUE else it.due }))
    }

    private fun storeCache(ctx: Context, key: String, list: List<T>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("k", it.key).put("t", it.title).put("d", it.done).put("u", it.due).put("n", it.notes)) }
        p(ctx).edit().putString(key, a.toString()).apply()
    }

    private fun cache(ctx: Context, key: String): List<T>? {
        val s = p(ctx).getString(key, null) ?: return null
        return try {
            val a = JSONArray(s)
            List(a.length()) { i -> a.getJSONObject(i).let { T(it.getString("k"), it.getString("t"), it.optBoolean("d"), it.optLong("u"), it.optString("n")) } }
        } catch (_: Throwable) {
            null
        }
    }

    private fun error(ctx: Context, e: Throwable) {
        p(ctx).edit().putString("error", e.message ?: e.javaClass.simpleName).apply()
    }
}
