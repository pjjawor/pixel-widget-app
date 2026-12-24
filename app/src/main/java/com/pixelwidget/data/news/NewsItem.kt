package com.pixelwidget.data.news

/** [detail] = pełna treść (do ekranu „Mochi mówi”), [source] = nazwa źródła */
class NewsItem(val text: String, val title: String = "", val link: String = "", val detail: String = "", val source: String = "", val at: Long = 0L)
