package com.pixelwidget.system

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.pixelwidget.core.Http
import com.pixelwidget.data.device.NotificationAccess
import java.io.File
import org.json.JSONObject

/**
 * Aktualizacja aplikacji z publicznego repozytorium na GitHubie (wydanie „latest”, które buduje CI).
 * Android zawsze pokazuje okno „Zainstaluj” — aplikacja spoza Sklepu Play nie może go pominąć.
 */
object AppUpdate {
    const val REPO = "pjjawor/pixel-widget-app"
    private const val API = "https://api.github.com/repos/$REPO/releases/tags/latest"
    private const val PREFS = "pixelwidget_update"

    class Release(val sha: String, val date: String, val apkUrl: String, val sizeBytes: Long)

    /** Commit, z którego zbudowano zainstalowaną wersję (wpisuje go CI). */
    fun currentSha(ctx: Context): String = try {
        ctx.getString(ctx.resources.getIdentifier("build_sha", "string", ctx.packageName)).trim()
    } catch (_: Throwable) { "" }

    fun shortSha(s: String) = if (s.length >= 7) s.take(7) else s.ifEmpty { "?" }

    /** Pełna wersja ma dostęp do powiadomień: ten sam wariant pobieramy przy aktualizacji. */
    private fun apkName(ctx: Context) = if (NotificationAccess.declared(ctx)) "PixelWidget-pelna.apk" else "PixelWidget.apk"

    private fun p(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Ostatnio sprawdzone wydanie (bez sieci). */
    fun knownNewer(ctx: Context): Boolean {
        val sha = p(ctx).getString("latestSha", "") ?: ""
        val cur = currentSha(ctx)
        return sha.isNotEmpty() && cur.isNotEmpty() && cur != "dev" && sha != cur
    }

    fun lastCheckAt(ctx: Context) = p(ctx).getLong("checkedAt", 0L)

    /** Sprawdza najnowsze wydanie. Poza wątkiem UI. */
    fun check(ctx: Context): Release {
        val o = JSONObject(try {
            Http.text(API, "application/vnd.github+json")
        } catch (e: Http.StatusException) {
            throw IllegalStateException(if (e.code == 404) "Na GitHubie nie ma jeszcze żadnego wydania" else "GitHub odpowiedział: HTTP ${e.code}")
        })
        val name = apkName(ctx)
        val assets = o.optJSONArray("assets")
        var url = ""
        var size = 0L
        if (assets != null) for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.optString("name") == name) { url = a.optString("browser_download_url"); size = a.optLong("size") }
        }
        if (url.isEmpty()) throw IllegalStateException("W wydaniu brakuje pliku $name")
        val r = Release(o.optString("target_commitish"), o.optString("published_at").take(16).replace('T', ' '), url, size)
        p(ctx).edit().putString("latestSha", r.sha).putLong("checkedAt", System.currentTimeMillis()).apply()
        return r
    }

    fun isNewer(ctx: Context, r: Release): Boolean {
        val cur = currentSha(ctx)
        return cur.isEmpty() || cur == "dev" || r.sha != cur
    }

    /** Czy wolno nam otworzyć instalator (Android 8+: „Instalowanie nieznanych aplikacji”). */
    fun canInstall(ctx: Context): Boolean = Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()

    fun askInstallPermission(a: Activity) {
        if (Build.VERSION.SDK_INT >= 26) {
            a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.packageName)))
        }
    }

    /** Pobiera APK (z postępem 0..100) do pamięci podręcznej. Poza wątkiem UI. */
    fun download(ctx: Context, r: Release, progress: (Int) -> Unit): File {
        val out = File(ctx.cacheDir, "update.apk")
        Http.open(r.apkUrl, readMs = 60_000) { resp ->
            val total = resp.size.takeIf { it > 0 } ?: r.sizeBytes
            var done = 0L
            var last = -1
            val buf = ByteArray(64 * 1024)
            out.outputStream().use { o ->
                while (true) {
                    val n = resp.stream.read(buf)
                    if (n < 0) break
                    o.write(buf, 0, n)
                    done += n
                    val pct = if (total > 0) (done * 100 / total).toInt() else 0
                    if (pct != last) { last = pct; progress(pct) }
                }
            }
        }
        return out
    }

    /** Przekazuje APK systemowemu instalatorowi; system pokaże okno „Zainstaluj”. */
    fun install(ctx: Context, apk: File) {
        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(ctx.packageName)
        val sid = pi.createSession(params)
        pi.openSession(sid).use { s ->
            s.openWrite("app.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                s.fsync(out)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pend = PendingIntent.getBroadcast(ctx, sid, Intent(ctx, UpdateReceiver::class.java), flags)
            s.commit(pend.intentSender)
        }
    }
}
