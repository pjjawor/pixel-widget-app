package com.pixelwidget

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import com.pixelwidget.data.settings.Config
import com.pixelwidget.ui.mochi.MochiGamesActivity
import com.pixelwidget.ui.mochi.games.GameScores
import java.io.File
import java.io.FileOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

/** Gry Mochi: ekrany się rysują (podglądy), rekordy się zapisują. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@org.robolectric.annotation.Config(sdk = [34], qualifiers = "xxhdpi")
class GamesTest {
    private fun shot(v: View, w: Int, h: Int, name: String): Bitmap {
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, w, h)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        File("build/previews").mkdirs()
        FileOutputStream(File("build/previews", name)).use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        // coś faktycznie narysowano (nie jednolite tło)
        val colors = HashSet<Int>()
        for (y in 0 until h step 37) for (x in 0 until w step 29) colors += b.getPixel(x, y)
        assertTrue("$name: pusty ekran", colors.size > 4)
        return b
    }

    private fun gameView(game: String?): View {
        val i = Intent(RuntimeEnvironment.getApplication(), MochiGamesActivity::class.java)
        if (game != null) i.putExtra("game", game)
        val a = Robolectric.buildActivity(MochiGamesActivity::class.java, i).setup().get()
        return (a.window.decorView.findViewById<ViewGroup>(android.R.id.content)).getChildAt(0)
    }

    @Test fun menuAndGamesRender() {
        shot(gameView(null), 1080, 2000, "games_menu.png")
        shot(gameView("pong1"), 1080, 2200, "games_pong_solo.png")
        shot(gameView("pong2"), 2200, 1080, "games_pong_duo.png")
        val board = shot(gameView("arkanoid"), 1080, 2200, "games_arkanoid.png")
        // bez przyspieszenia nie ma błysku: tło planszy zostaje ciemne
        assertTrue("rozjaśnione tło", android.graphics.Color.luminance(board.getPixel(300, 900)) < 0.05f)
    }

    @Test fun scoresPersist() {
        val ctx = RuntimeEnvironment.getApplication()
        assertTrue(GameScores.submit(ctx, "arkanoid", 120))
        assertFalse(GameScores.submit(ctx, "arkanoid", 80))
        assertEquals(120, GameScores.best(ctx, "arkanoid"))
        GameScores.pongResult(ctx, true); GameScores.pongResult(ctx, false); GameScores.pongResult(ctx, true)
        assertEquals(2 to 1, GameScores.wins(ctx))
    }
}
