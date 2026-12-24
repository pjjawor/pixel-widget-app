package com.pixelwidget.ui.mochi.games

import android.content.Context

/** Rekordy gier Mochi. */
object GameScores {
    private fun p(ctx: Context) = ctx.getSharedPreferences("pixelwidget_games", Context.MODE_PRIVATE)
    fun best(ctx: Context, game: String) = p(ctx).getInt("best_$game", 0)
    /** Zapisuje wynik; true = nowy rekord. */
    fun submit(ctx: Context, game: String, score: Int): Boolean {
        if (score <= best(ctx, game)) return false
        p(ctx).edit().putInt("best_$game", score).apply(); return true
    }
    fun wins(ctx: Context) = p(ctx).getInt("pong_wins", 0) to p(ctx).getInt("pong_losses", 0)
    fun pongResult(ctx: Context, won: Boolean) {
        val k = if (won) "pong_wins" else "pong_losses"
        p(ctx).edit().putInt(k, p(ctx).getInt(k, 0) + 1).apply()
    }
}
