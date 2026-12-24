package com.pixelwidget.data.ssh

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.jcraft.jsch.Session
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Wszystkie otwarte sesje i pytania do użytkownika (ekran, który jest akurat na wierzchu, odpowiada). */
object SshManager {
    val sessions = java.util.concurrent.CopyOnWriteArrayList<SshSession>()

    fun open(ctx: Context, pr: SshStore.Profile): SshSession { val s = SshSession(ctx.applicationContext, pr); sessions += s; s.start(); return s }
    fun close(s: SshSession) { s.close(); sessions.remove(s) }
    /** Profil zapisany albo jednorazowy z szybkiego połączenia. */
    /** profil jednorazowy (szybkie połączenie bez zapisywania) */
    @Volatile var temp: SshStore.Profile? = null

    fun find(ctx: Context, id: String): SshStore.Profile? = SshStore.profile(ctx, id) ?: sessions.firstOrNull { it.profile.id == id }?.profile ?: temp?.takeIf { it.id == id }
    fun forProfile(id: String) = sessions.filter { it.profile.id == id && it.state != SshSession.State.CLOSED }

    /** Ekran odpowiadający na pytania (ustawiany w onResume). */
    @Volatile var ui: SshAskUi? = null

    val ask = object : SshAsk {
        override fun trust(host: String, type: String, fingerprint: String, old: String?): Boolean = wait { u, f -> u.askTrust(host, type, fingerprint, old) { f.complete(it) } } ?: false
        override fun secret(title: String, prompt: String, echo: Boolean, canSave: Boolean): SshAsk.Answer? = wait { u, f -> u.askSecret(title, prompt, echo, canSave) { f.complete(it) } }
    }

    private fun <T> wait(show: (SshAskUi, CompletableFuture<T?>) -> Unit): T? {
        // ekran może się właśnie przełączać — chwilę poczekaj
        var u = ui; var k = 0
        while (u == null && k++ < 30) { Thread.sleep(100); u = ui }
        val scr = u ?: return null
        val f = CompletableFuture<T?>()
        Handler(Looper.getMainLooper()).post { try { show(scr, f) } catch (_: Throwable) { f.complete(null) } }
        return try { f.get(3, TimeUnit.MINUTES) } catch (_: Throwable) { null }
    }

    /** Uruchamia [work] na połączeniu z profilem: używa otwartej sesji albo łączy się na chwilę. Blokuje. */
    fun <T> withSession(ctx: Context, pr: SshStore.Profile, work: (Session) -> T): T {
        sessions.firstOrNull { it.profile.id == pr.id && it.live() != null }?.live()?.let { return work(it) }
        val s = Ssh.connect(ctx.applicationContext, pr, ask)
        try { return work(s) } finally { try { s.disconnect() } catch (_: Throwable) {} }
    }
}

interface SshAskUi {
    fun askTrust(host: String, type: String, fingerprint: String, old: String?, done: (Boolean) -> Unit)
    fun askSecret(title: String, prompt: String, echo: Boolean, canSave: Boolean, done: (SshAsk.Answer?) -> Unit)
}
