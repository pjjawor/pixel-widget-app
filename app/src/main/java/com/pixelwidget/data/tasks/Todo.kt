package com.pixelwidget.data.tasks

import android.content.Context

/**
 * Lista zadań. Przechowywana w [SheetSync] (wpisy z id, gotowe do synchronizacji z Arkuszem Google);
 * ekran i widget pracują na prostej liście, a różnice zamieniają się w operacje na polach.
 */
object Todo {
    class Item(var text: String, var done: Boolean, val id: String = SyncCore.newId())

    fun load(ctx: Context): MutableList<Item> =
        SheetSync.list(ctx, "todo").map { Item(it.title, it.done, it.id) }.toMutableList()

    /** Zapis całej listy (różnice po id). Ekrany używają pojedynczych operacji niżej — nie nadpisują zmian z arkusza. */
    fun save(ctx: Context, items: List<Item>) = SheetSync.saveTodos(ctx, items)

    fun add(ctx: Context, text: String) = SheetSync.edit(ctx) { c, now, q ->
        val id = SyncCore.newId()
        val first = c.list("todo").minOfOrNull { it.order }
        c.set("todo", id, "title", text, now, q); c.set("todo", id, "done", "0", now, q)
        c.set("todo", id, "order", SyncCore.fmt(if (first == null) 0.0 else first - 1), now, q)
    }

    fun setDone(ctx: Context, id: String, done: Boolean) = SheetSync.edit(ctx) { c, now, q -> c.set("todo", id, "done", if (done) "1" else "0", now, q) }

    fun delete(ctx: Context, id: String) = SheetSync.edit(ctx) { c, now, q -> c.delete("todo", id, now, q) }

    /** Przesuwa zadanie o [by] pozycji (−1 = wyżej). */
    fun move(ctx: Context, id: String, by: Int) = SheetSync.edit(ctx) { c, now, q ->
        val ids = c.list("todo").map { it.id }.toMutableList()
        val i = ids.indexOf(id)
        if (i < 0) return@edit
        val j = (i + by).coerceIn(0, ids.size - 1)
        ids.removeAt(i); ids.add(j, id)
        c.reorder("todo", ids, now, q)
    }

    fun toggle(ctx: Context, index: Int) {
        val l = load(ctx)
        if (index in l.indices) setDone(ctx, l[index].id, !l[index].done)
    }
}
