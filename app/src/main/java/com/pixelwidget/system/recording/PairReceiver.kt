package com.pixelwidget.system.recording

import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Odbiór kodu parowania wpisanego w powiadomieniu. */
class PairReceiver : BroadcastReceiver() {
    companion object { const val KEY = "code" }

    override fun onReceive(ctx: Context, i: Intent) {
        val code = RemoteInput.getResultsFromIntent(i)?.getCharSequence(KEY)?.toString()?.filter { it.isDigit() } ?: return
        val pr = goAsync()
        Thread {
            try { CallEngine.pairWithCode(ctx, code) } finally { pr.finish() }
        }.start()
    }
}
