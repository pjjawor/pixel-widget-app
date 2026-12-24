package com.pixelwidget.ui.guard

import com.pixelwidget.system.AppGuard
import com.pixelwidget.system.GuardLog
import com.pixelwidget.system.GuardPrefs
import com.pixelwidget.widget.GuardWidget

/**
 * Przezroczyste okno z powiadomienia albo widgetu strażnika: uruchamia wskazane aplikacje
 * (dotknięcie użytkownika = system zawsze pozwala). Z widgetu: uruchamia niedziałające i wraca na ekran główny.
 */
class GuardLaunchActivity : android.app.Activity() {
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        val fromWidget = intent?.getBooleanExtra("fromWidget", false) == true
        if (fromWidget) {
            val all = GuardPrefs.watched(this).filter { AppGuard.installed(this, it) }.map { it to AppGuard.status(this, it) }
            val todo = all.filter { !AppGuard.countsAsRunning(this, it.first, it.second) || it.second.st != AppGuard.St.RUNNING }.map { it.first }
            GuardLog.note(this, "widget: " + if (todo.isEmpty()) "wszystko działa" else "uruchamiam " + todo.joinToString(", ") { AppGuard.label(this, it) })
            if (todo.isEmpty()) android.widget.Toast.makeText(this, "Wszystkie aplikacje działają ✓", android.widget.Toast.LENGTH_SHORT).show()
            else AppGuard.launch(this, todo, back = true)
            GuardWidget.update(this, all)
        } else {
            val pkgs = intent?.getStringArrayExtra("pkgs")?.toList() ?: GuardPrefs.watched(this)
            AppGuard.launch(this, pkgs, back = false)
        }
        finish()
    }
}
