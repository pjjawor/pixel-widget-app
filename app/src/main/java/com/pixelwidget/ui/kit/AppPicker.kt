package com.pixelwidget.ui.kit

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent

/** Lista zainstalowanych aplikacji do wyboru: (pakiet, nazwa). */
object AppPicker {
    fun show(a: Activity, title: String, onPick: (String, String) -> Unit) {
        val pm = a.packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .distinctBy { it.first }.sortedBy { it.second.lowercase() }
        AlertDialog.Builder(a).setTitle(title).setItems(apps.map { it.second }.toTypedArray()) { _, i -> onPick(apps[i].first, apps[i].second) }.show()
    }
}
