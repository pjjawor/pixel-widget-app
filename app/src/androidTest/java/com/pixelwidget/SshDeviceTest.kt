package com.pixelwidget

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pixelwidget.data.ssh.SshManager
import com.pixelwidget.data.ssh.SshSession
import com.pixelwidget.data.ssh.SshStore
import com.pixelwidget.data.ssh.Vault
import com.pixelwidget.nav.Nav
import com.pixelwidget.ui.ssh.SshActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Klient SSH na prawdziwym Androidzie: sejf w Android Keystore, kryptografia, klawiatura, blokada ekranu. */
@RunWith(AndroidJUnit4::class)
class SshDeviceTest {
    private val app get() = Device.app
    private class Srv(val host: String, val port: Int, val user: String, val pass: String)
    /** -e ssh host:port:użytkownik:hasło */
    private val srv: Srv? get() = Device.arg("ssh")?.split(':', limit = 4)?.let { Srv(it[0], it[1].toInt(), it[2], it[3]) }

    @Before fun clean() { Vault.testKey = null; SshStore.p(app).edit().clear().commit() }
    @After fun close() { for (s in SshManager.sessions.toList()) SshManager.close(s) }

    @Test fun vaultUsesAndroidKeystore() {
        assertTrue(Vault.put(app, "t", "Zażółć-hasło")); assertEquals("Zażółć-hasło", Vault.text(app, "t"))
        val raw = app.getSharedPreferences("pixelwidget_vault", 0).all.toString(); assertFalse(raw.contains("Zażółć"))
        Vault.put(app, "t", null as String?); assertEquals(null, Vault.text(app, "t"))
        Device.log("OK sejf haseł: Android Keystore")
    }

    @Test fun realServer() {
        val s = srv; assumeTrue(s != null)
        SshChecks.run(app, s!!.host, s.port, s.user, s.pass, realVault = true) { Device.log("OK SSH $it") }
    }

    @Test fun typingInTerminal() {
        val s = srv; assumeTrue(s != null)
        val p = SshStore.Profile(id = "ui", name = "Emulator", host = s!!.host, port = s.port, user = s.user)
        SshStore.saveProfile(app, p); Vault.put(app, p.secretId, s.pass)
        Device.start(Nav.sshTerminal(app, p.id), 500)
        // nowy serwer: pytanie o odcisk klucza
        Device.waitFor("pytanie o klucz") { Device.seen("Ufam") }; Device.shot("ssh_nowy_serwer")
        Device.tap("Ufam")
        val ses = { SshManager.sessions.first() }
        Device.waitFor("połączenie") { SshManager.sessions.isNotEmpty() && ses().state == SshSession.State.READY }; Thread.sleep(800)
        Device.ui.click(Device.ui.displayWidth / 2, Device.ui.displayHeight / 3); Thread.sleep(1500)
        val ime = Device.sh("dumpsys input_method"); Device.log((if ("mInputShown=true" in ime) "OK" else "BRAK") + " klawiatura po dotknięciu terminala")
        Device.sh("input text echo%spisze_\$((40+2))"); Device.sh("input keyevent 66")
        Device.waitFor("wynik polecenia") { "pisze_42" in ses().term.screenText() }; Device.shot("ssh_terminal_klawiatura")
        val cols = ses().term.cols
        Device.ui.setOrientationLeft(); Device.waitFor("obrót ekranu") { ses().term.cols > cols }; Thread.sleep(800); Device.shot("ssh_terminal_poziomo")
        Device.sh("input text echo%spo_\$((50+5))"); Device.sh("input keyevent 66"); Device.waitFor("polecenie po obrocie") { "po_55" in ses().term.screenText() }
        Device.ui.setOrientationNatural(); Device.ui.unfreezeRotation(); Thread.sleep(800)
        // wyjście z aplikacji i powrót: ta sama sesja
        val before = ses(); Device.ui.pressHome(); Thread.sleep(1500); Device.start(Nav.sshTerminal(app, p.id), 800); assertTrue(before === ses() && ses().state == SshSession.State.READY)
        Device.log("OK terminal: klawiatura, obrót, powrót do sesji")
    }

    @Test fun screenLockGuardsSsh() {
        Device.sh("locksettings set-pin 1234")
        try {
            SshStore.saveOpts(app, SshStore.opts(app).apply { lock = true })
            val open = { Device.start(android.content.Intent(app, SshActivity::class.java), 1500) }
            open(); Device.shot("ssh_blokada"); assertFalse("treść widoczna przed odblokowaniem", Device.seen("Szybkie połączenie") || Device.seen("Dodaj swój"))
            Device.ui.pressBack(); Thread.sleep(700); Device.ui.pressBack(); Thread.sleep(700)
            open(); assertFalse("anulowanie odblokowało SSH", Device.seen("Dodaj swój"))
            // okno PIN-u systemu bywa gotowe dopiero po chwili
            Device.waitFor("okno PIN-u") { Device.ui.currentPackageName != app.packageName }; Thread.sleep(1500); Device.shot("ssh_pin")
            // po klawiszu Wstecz fokus bywa na „Anuluj” (Android 8) i Enter zamykał okno, dlatego najpierw dotykamy pola
            Device.log("PIN: " + Device.screenText()); Device.focusField()
            Device.sh("input text 1234"); Thread.sleep(300); Device.sh("input keyevent 66")
            Device.waitFor("odblokowanie PIN-em") { Device.seen("Dodaj swój") }; Device.log("OK blokada SSH: anulowanie nie odblokowuje, PIN odblokowuje")
        } finally { Device.sh("locksettings clear --old 1234") }
    }
}
