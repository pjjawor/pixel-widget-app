package com.pixelwidget.data.news

/** Serwisy, z których czytamy nagłówki: id → (nazwa, adres kanału). */
object NewsSources {
    /** Źródła nagłówków z kraju i ze świata: id → (nazwa, adres RSS). Można włączyć kilka naraz. */
    val COUNTRY: List<Triple<String, String, String>> = listOf(
        Triple("rmf", "RMF24", "https://www.rmf24.pl/feed"),
        Triple("polsat", "Polsat News", "https://www.polsatnews.pl/rss/wszystkie.xml"),
        Triple("tvn24", "TVN24", "https://tvn24.pl/najnowsze.xml"),
        Triple("interia", "Interia Wydarzenia", "https://wydarzenia.interia.pl/feed"),
        Triple("bankier", "Bankier.pl (gospodarka)", "https://www.bankier.pl/rss/wiadomosci.xml"),
        Triple("spidersweb", "Spider's Web (technologia)", "https://spidersweb.pl/feed"),
        Triple("antyweb", "Antyweb (technologia)", "https://antyweb.pl/feed"),
        Triple("niebezpiecznik", "Niebezpiecznik (bezpieczeństwo)", "https://niebezpiecznik.pl/feed/"),
        Triple("nauka", "Nauka w Polsce", "https://naukawpolsce.pl/rss.xml"),
        Triple("sportowefakty", "WP SportoweFakty", "https://sportowefakty.wp.pl/rss.xml"),
        Triple("google", "Google News – Polska", "https://news.google.com/rss?hl=pl&gl=PL&ceid=PL:pl"),
        Triple("google_tech", "Google News – technologia", "https://news.google.com/rss/headlines/section/topic/TECHNOLOGY?hl=pl&gl=PL&ceid=PL:pl"),
        Triple("google_sci", "Google News – nauka", "https://news.google.com/rss/headlines/section/topic/SCIENCE?hl=pl&gl=PL&ceid=PL:pl"),
        Triple("custom", "Własny adres RSS…", ""),
    )

    /** Źródła lokalne: id → (nazwa, adres kanału albo „site:” strona, z której wykrywamy kanał RSS). */
    val LOCAL: List<Triple<String, String, String>> = listOf(
        Triple("gn_poznan", "Google News: Poznań", "https://news.google.com/rss/search?q=Pozna%C5%84&hl=pl&gl=PL&ceid=PL:pl"),
        Triple("gn_wlkp", "Google News: Wielkopolska", "https://news.google.com/rss/search?q=Wielkopolska&hl=pl&gl=PL&ceid=PL:pl"),
        Triple("epoznan", "epoznan.pl", "site:https://epoznan.pl/"),
        // serwisy bez własnego kanału RSS: nagłówki z Google News tylko z ich strony
        Triple("radiopoznan", "Radio Poznań", "https://news.google.com/rss/search?q=site:radiopoznan.fm&hl=pl&gl=PL&ceid=PL:pl"),
        Triple("glos", "Głos Wielkopolski", "site:https://gloswielkopolski.pl/"),
        Triple("tvp3", "TVP3 Poznań", "https://news.google.com/rss/search?q=site:poznan.tvp.pl&hl=pl&gl=PL&ceid=PL:pl"),
        Triple("poznanpl", "poznan.pl (miasto)", "https://news.google.com/rss/search?q=site:poznan.pl&hl=pl&gl=PL&ceid=PL:pl"),
        Triple("naszemiasto", "Poznań Nasze Miasto", "https://news.google.com/rss/search?q=site:poznan.naszemiasto.pl&hl=pl&gl=PL&ceid=PL:pl"),
        Triple("tenpoznan", "tenPoznań", "site:https://tenpoznan.pl/"),
    )
}
