package com.pixelwidget.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import com.pixelwidget.core.Toaster

/** Wynik instalacji: gdy system czeka na potwierdzenie, otwiera okno „Zainstaluj”. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try { ctx.startActivity(confirm) } catch (_: Throwable) {}
            }
            PackageInstaller.STATUS_SUCCESS -> {}
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "nieznany błąd"
                ctx.getSharedPreferences("pixelwidget_update", Context.MODE_PRIVATE).edit().putString("lastError", msg).apply()
                try { Toaster.show(ctx, "Instalacja się nie udała: $msg") } catch (_: Throwable) {}
            }
        }
    }
}
