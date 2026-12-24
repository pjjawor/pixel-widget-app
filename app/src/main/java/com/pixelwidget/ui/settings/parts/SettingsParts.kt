package com.pixelwidget.ui.settings.parts

/** Wszystkie części ustawień dla jednego ekranu; tworzone dopiero, gdy są potrzebne. */
class SettingsParts(host: SettingsHost) {
    val appearance by lazy { AppearancePart(host) }
    val content by lazy { ContentPart(host) }
    val location by lazy { LocationPart(host) }
    val system by lazy { SystemPart(host) }
    val update by lazy { UpdatePart(host) }
    val backup by lazy { BackupPart(host) }
    val style by lazy { StylePart(host) }
    val tools by lazy { ToolsPart(host) }
    val widget by lazy { WidgetPart(host) }
    val preview by lazy { LivePreview(host) }
    val guard by lazy { GuardPart(host) }
    val news by lazy { NewsPart(host) }
    val mochi by lazy { MochiPart(host) }
    val calendar by lazy { CalendarPart(host) }
    val tasks by lazy { TasksPart(host) }
    val bluetooth by lazy { BluetoothPart(host) }
    val tiles by lazy { TilesPart(host) }
    val hub by lazy { SettingsHub(host, this) }
}
