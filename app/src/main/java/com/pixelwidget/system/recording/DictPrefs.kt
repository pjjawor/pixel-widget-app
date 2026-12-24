package com.pixelwidget.system.recording

import android.content.Context
import org.json.JSONArray

/** Ustawienia dyktafonu. */
object DictPrefs {
    private fun p(ctx: Context) = ctx.getSharedPreferences("pixelwidget_dict", Context.MODE_PRIVATE)
    val QUALITY = listOf("speech" to "Mowa", "high" to "Wysoka")
    fun quality(ctx: Context) = p(ctx).getString("quality", "speech")!!
    fun format(ctx: Context) = p(ctx).getString("format", "m4a")!!
    fun autoTranscribe(ctx: Context) = p(ctx).getBoolean("autoText", false)
    fun set(ctx: Context, k: String, v: Any) { val e = p(ctx).edit(); when (v) { is String -> e.putString(k, v); is Boolean -> e.putBoolean(k, v) }; e.apply() }
    fun marks(ctx: Context, name: String): List<Long> = p(ctx).getString("marks_$name", null)?.let { s ->
        try { JSONArray(s).let { a -> (0 until a.length()).map { a.getLong(it) } } } catch (_: Throwable) { null }
    } ?: emptyList()
    fun setMarks(ctx: Context, name: String, m: List<Long>) = p(ctx).edit().putString("marks_$name", JSONArray(m).toString()).apply()
}
