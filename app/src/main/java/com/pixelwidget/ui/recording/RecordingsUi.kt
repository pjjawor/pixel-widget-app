package com.pixelwidget.ui.recording

import org.json.JSONObject

/** Wspólny ekran listy nagrań z transkrypcją i wyszukiwaniem po treści (dyktafon i rozmowy). */
object RecordingsUi {
    fun meta(name: String, transcript: String?): String = transcript?.let { "\n“" + it.take(90) + (if (it.length > 90) "…" else "") + "”" } ?: ""
    @Suppress("unused") fun json(o: JSONObject) = o
}
