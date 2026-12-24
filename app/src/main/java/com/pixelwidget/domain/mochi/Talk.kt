package com.pixelwidget.domain.mochi

/** Jedna wypowiedź Mochi. [prio]: 3 = pilne (zawsze), 2 = ważne (co drugi raz), 1 = zwykłe. */
class Talk(
    val text: String,
    val cat: String,
    val title: String = "",
    val prio: Int = 1,
    val link: String = "",
    /** poza Mochi: umbrella, bell, read, wave, party, sleep, cold, hot, happy, music, null = jak zwykle */
    val pose: String? = null,
    /** pełna treść (gdy w dymku jest skrót) */
    val detail: String = "",
    /** skąd pochodzi informacja */
    val source: String = "",
    /** ekran aplikacji do otwarcia: weather, calendar, tasks */
    val open: String = "",
) {
    fun toJson(): org.json.JSONObject = org.json.JSONObject().put("text", text).put("cat", cat).put("title", title).put("prio", prio)
        .put("link", link).put("pose", pose ?: "").put("detail", detail).put("source", source).put("open", open)

    companion object {
        fun fromJson(o: org.json.JSONObject) = Talk(o.optString("text"), o.optString("cat"), o.optString("title"), o.optInt("prio", 1),
            o.optString("link"), o.optString("pose").ifEmpty { null }, o.optString("detail"), o.optString("source"), o.optString("open"))
    }
}
