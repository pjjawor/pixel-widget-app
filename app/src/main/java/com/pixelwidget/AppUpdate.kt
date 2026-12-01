package com.pixelwidget

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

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
    private fun apkName(ctx: Context) = if (MediaListener.declared(ctx)) "PixelWidget-pelna.apk" else "PixelWidget.apk"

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
        val c = URL(API).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 20000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("User-Agent", "PixelWidget")
        try {
            val code = c.responseCode
            if (code == 404) throw IllegalStateException("Na GitHubie nie ma jeszcze żadnego wydania")
            if (code !in 200..299) throw IllegalStateException("GitHub odpowiedział: HTTP $code")
            val o = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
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
        } finally {
            c.disconnect()
        }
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
        var url = r.apkUrl
        var c: HttpURLConnection
        var hops = 0
        while (true) {
            c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 15000
            c.readTimeout = 60000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", "PixelWidget")
            val code = c.responseCode
            if (code in 300..399 && hops < 5) {
                url = c.getHeaderField("Location") ?: throw IllegalStateException("Błędne przekierowanie")
                c.disconnect(); hops++; continue
            }
            if (code !in 200..299) { c.disconnect(); throw IllegalStateException("Pobieranie: HTTP $code") }
            break
        }
        try {
            val total = c.contentLengthLong.takeIf { it > 0 } ?: r.sizeBytes
            c.inputStream.use { input ->
                out.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    var last = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt()
                            if (pct != last) { last = pct; progress(pct) }
                        }
                    }
                }
            }
        } finally {
            c.disconnect()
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
