package com.pixelwidget

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Stan czytnika wiadomości: przeczytane, zapisane na później (z treścią, działa bez internetu) i ustawienia. */
object NewsStore {
    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences("pixelwidget_news", Context.MODE_PRIVATE)
    fun key(i: NetFacts.Item) = (i.link.ifEmpty { i.text }).hashCode().toString(36)

    fun read(ctx: Context): Set<String> = (p(ctx).getString("read", "") ?: "").split(',').filter { it.isNotEmpty() }.toSet()
    fun markRead(ctx: Context, i: NetFacts.Item) { val k = key(i); val l = listOf(k) + read(ctx).filterNot { it == k }; p(ctx).edit().putString("read", l.take(400).joinToString(",")).apply() }

    /** Jak otwierać: reader = czytnik, web = strona w aplikacji, browser = przeglądarka. */
    fun openMode(ctx: Context) = p(ctx).getString("mode", "reader")!!
    fun setOpenMode(ctx: Context, m: String) = p(ctx).edit().putString("mode", m).apply()
    fun textSp(ctx: Context) = p(ctx).getFloat("text", 17f)
    fun setTextSp(ctx: Context, v: Float) = p(ctx).edit().putFloat("text", v.coerceIn(13f, 28f)).apply()

    class Saved(val item: NetFacts.Item, val article: Article?)
    fun toJson(i: NetFacts.Item): JSONObject = JSONObject().put("t", i.text).put("h", i.title).put("l", i.link).put("d", i.detail).put("s", i.source).put("a", i.at)
    fun fromJson(o: JSONObject) = NetFacts.Item(o.optString("t"), o.optString("h"), o.optString("l"), o.optString("d"), o.optString("s"), o.optLong("a"))
    fun saved(ctx: Context): List<Saved> = try { val a = JSONArray(p(ctx).getString("saved", "[]")); List(a.length()) { val o = a.getJSONObject(it); Saved(fromJson(o.getJSONObject("i")), o.optJSONObject("x")?.let { x -> Article.from(x) }) } } catch (_: Throwable) { emptyList() }
    private fun write(ctx: Context, l: List<Saved>) = p(ctx).edit().putString("saved", JSONArray().apply { l.take(60).forEach { put(JSONObject().put("i", toJson(it.item)).apply { it.article?.let { a -> put("x", a.json()) } }) } }.toString()).apply()
    fun isSaved(ctx: Context, i: NetFacts.Item) = saved(ctx).any { key(it.item) == key(i) }
    fun save(ctx: Context, i: NetFacts.Item, a: Article?) = write(ctx, listOf(Saved(i, a)) + saved(ctx).filterNot { key(it.item) == key(i) })
    fun unsave(ctx: Context, i: NetFacts.Item) = write(ctx, saved(ctx).filterNot { key(it.item) == key(i) })
}
