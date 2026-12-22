package com.pixelwidget

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Sejf na hasła i klucze prywatne: AES‑256‑GCM z kluczem z Android Keystore (nie da się go wyjąć z telefonu).
 * Dane są w osobnym pliku, którego nie ma w kopii ustawień (SyncStore) — na nowym telefonie hasła wpisuje się raz jeszcze.
 */
object Vault {
    private const val PREFS = "pixelwidget_vault"
    private const val ALIAS = "pixelwidget_ssh"
    /** klucz podstawiany w testach (Robolectric nie ma Android Keystore) */
    @Volatile var testKey: SecretKey? = null

    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        testKey?.let { return it }
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        return g.generateKey()
    }

    /** Zapisuje sekret; pusty = usuwa. Zwraca false, gdy telefon odmówił szyfrowania (wtedy nic nie zapisujemy jawnie). */
    @Synchronized fun put(ctx: Context, id: String, secret: ByteArray?): Boolean {
        if (secret == null || secret.isEmpty()) { p(ctx).edit().remove(id).apply(); return true }
        return try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, key())
            c.updateAAD(id.toByteArray())          // szyfrogram przypisany do nazwy: nie da się go podmienić
            val enc = c.doFinal(secret)
            p(ctx).edit().putString(id, Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(enc, Base64.NO_WRAP)).commit()
        } catch (_: Throwable) { false }
    }

    fun put(ctx: Context, id: String, secret: String?): Boolean = put(ctx, id, secret?.toByteArray(Charsets.UTF_8))

    @Synchronized fun get(ctx: Context, id: String): ByteArray? {
        val s = p(ctx).getString(id, null) ?: return null
        return try {
            val (iv, enc) = s.split(':').map { Base64.decode(it, Base64.NO_WRAP) }
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            c.updateAAD(id.toByteArray())
            c.doFinal(enc)
        } catch (_: Throwable) { null }
    }

    fun text(ctx: Context, id: String): String? = get(ctx, id)?.toString(Charsets.UTF_8)
    fun has(ctx: Context, id: String) = p(ctx).contains(id)
}

/** Profile połączeń, klucze, zapisane komendy, znane serwery i ustawienia klienta SSH. */
object SshStore {
    const val PREFS = "pixelwidget_ssh"

    data class Profile(
        val id: String = UUID.randomUUID().toString().take(8),
        val name: String = "", val host: String = "", val port: Int = 22, val user: String = "",
        /** "password", "key" albo "ask" (pytaj za każdym razem) */
        val auth: String = "password", val keyId: String = "",
        /** polecenie po połączeniu */
        val startup: String = "",
        /** sesja tmux, która przetrwa zerwanie połączenia */
        val tmux: Boolean = false,
        /** przekierowania portów: „8080:localhost:80”, po jednym w wierszu */
        val tunnels: String = "",
        val color: Int = 0, val group: String = "", val mac: String = "", val folder: String = "",
        /** serwery ze starymi algorytmami (routery, stare NAS‑y) */
        val legacy: Boolean = false,
        val lastUsed: Long = 0L,
    ) {
        val title get() = name.ifBlank { address }
        val address get() = (if (user.isNotBlank()) "$user@" else "") + (if (host.contains(':')) "[$host]" else host) + if (port != 22) ":$port" else ""
        val secretId get() = "pw_$id"
        fun json(): JSONObject = JSONObject().put("id", id).put("name", name).put("host", host).put("port", port).put("user", user).put("auth", auth).put("key", keyId)
            .put("startup", startup).put("tmux", tmux).put("tunnels", tunnels).put("color", color).put("group", group).put("mac", mac).put("folder", folder)
            .put("legacy", legacy).put("last", lastUsed)
        companion object {
            fun from(o: JSONObject) = Profile(o.optString("id"), o.optString("name"), o.optString("host"), o.optInt("port", 22), o.optString("user"), o.optString("auth", "password"),
                o.optString("key"), o.optString("startup"), o.optBoolean("tmux"), o.optString("tunnels"), o.optInt("color"), o.optString("group"), o.optString("mac"),
                o.optString("folder"), o.optBoolean("legacy"), o.optLong("last"))
        }
    }

    /** Zapisana komenda. [profile] pusty = dla wszystkich serwerów; {nazwa} w tekście = zapytaj o wartość. */
    data class Snippet(val id: String = UUID.randomUUID().toString().take(8), val name: String = "", val cmd: String = "", val profile: String = "",
                       /** zapytaj przed wysłaniem (restart, usuwanie…) */ val confirm: Boolean = false,
                       /** true = wyślij z Enterem, false = tylko wpisz w terminal */ val enter: Boolean = true, val used: Int = 0) {
        fun json(): JSONObject = JSONObject().put("id", id).put("name", name).put("cmd", cmd).put("profile", profile).put("confirm", confirm).put("enter", enter).put("used", used)
        /** nazwy pól {…} do uzupełnienia; „{}” i „${'$'}{…}” z powłoki zostają bez zmian */
        fun fields(): List<String> = FIELD.findAll(cmd).map { it.groupValues[1] }.distinct().toList()
        fun fill(v: Map<String, String>) = FIELD.replace(cmd) { m -> v[m.groupValues[1]] ?: m.value }
        companion object {
            private val FIELD = Regex("(?<!\\$)\\{([\\p{L}][\\p{L}\\p{N} _-]{0,30})\\}")
            fun from(o: JSONObject) = Snippet(o.optString("id"), o.optString("name"), o.optString("cmd"), o.optString("profile"), o.optBoolean("confirm"), o.optBoolean("enter", true), o.optInt("used"))
        }
    }

    class Key(val id: String, val name: String, val type: String, val pub: String, val hasPass: Boolean) {
        val secretId get() = "key_$id"
        val passId get() = "keypass_$id"
        fun json(): JSONObject = JSONObject().put("id", id).put("name", name).put("type", type).put("pub", pub).put("pass", hasPass)
        companion object { fun from(o: JSONObject) = Key(o.optString("id"), o.optString("name"), o.optString("type"), o.optString("pub"), o.optBoolean("pass")) }
    }

    fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun <T> list(ctx: Context, k: String, f: (JSONObject) -> T): List<T> = try {
        val a = JSONArray(p(ctx).getString(k, "[]")); List(a.length()) { f(a.getJSONObject(it)) }
    } catch (_: Throwable) { emptyList() }
    private fun save(ctx: Context, k: String, l: List<JSONObject>) { p(ctx).edit().putString(k, JSONArray(l).toString()).apply() }

    // ---------- profile ----------
    fun profiles(ctx: Context) = list(ctx, "profiles") { Profile.from(it) }
    fun profile(ctx: Context, id: String) = profiles(ctx).firstOrNull { it.id == id }
    fun saveProfile(ctx: Context, pr: Profile) {
        val l = profiles(ctx).toMutableList(); val i = l.indexOfFirst { it.id == pr.id }
        if (i >= 0) l[i] = pr else l += pr
        save(ctx, "profiles", l.map { it.json() })
    }
    fun deleteProfile(ctx: Context, id: String) {
        save(ctx, "profiles", profiles(ctx).filterNot { it.id == id }.map { it.json() })
        save(ctx, "snippets", snippets(ctx).filterNot { it.profile == id }.map { it.json() })
        Vault.put(ctx, "pw_$id", null as String?); p(ctx).edit().remove("hist_$id").apply()
    }
    fun touch(ctx: Context, id: String) { profile(ctx, id)?.let { saveProfile(ctx, it.copy(lastUsed = System.currentTimeMillis())) } }

    /**
     * Szybkie połączenie z tekstu: „jan@serwer”, „jan@serwer:2222”, „ssh jan@serwer -p 2222”, „ssh://jan@serwer:22”, „[2001:db8::1]:22”.
     * null = nie da się odczytać adresu.
     */
    fun parse(s0: String): Profile? {
        var s = s0.trim().removePrefix("ssh://").removePrefix("sftp://")
        var port = 22; var user = ""; var host = ""
        if (s.startsWith("ssh ")) {
            val a = s.split(Regex("\\s+")).drop(1); var i = 0; var target = ""
            while (i < a.size) { when {
                a[i] == "-p" && i + 1 < a.size -> { port = a[i + 1].toIntOrNull() ?: return null; i++ }
                a[i].startsWith("-p") && a[i].length > 2 -> port = a[i].drop(2).toIntOrNull() ?: return null
                a[i] == "-l" && i + 1 < a.size -> { user = a[i + 1]; i++ }
                a[i] == "-i" || a[i] == "-o" || a[i] == "-L" -> i++
                a[i].startsWith("-") -> {}
                target.isEmpty() -> target = a[i]
            }; i++ }
            s = target
        }
        s = s.substringBefore('/').trim()
        if (s.contains('@')) { user = s.substringBeforeLast('@').substringBefore(':'); s = s.substringAfterLast('@') }
        when {
            s.startsWith("[") -> { host = s.substringAfter('[').substringBefore(']'); s.substringAfter(']', "").removePrefix(":").takeIf { it.isNotEmpty() }?.let { port = it.toIntOrNull() ?: return null } }
            s.count { it == ':' } == 1 -> { host = s.substringBefore(':'); port = s.substringAfter(':').toIntOrNull() ?: return null }
            else -> host = s
        }
        if (host.isBlank() || host.any { it.isWhitespace() } || port !in 1..65535) return null
        return Profile(host = host, port = port, user = user)
    }

    /** Import z ~/.ssh/config: wpisy Host z HostName/User/Port. */
    fun parseConfig(t: String): List<Profile> {
        val out = ArrayList<Profile>(); var cur: Profile? = null
        fun flush() { cur?.let { c -> out += if (c.host.isBlank()) c.copy(host = c.name) else c }; cur = null }
        for (l0 in t.lines()) {
            val l = l0.trim(); if (l.isEmpty() || l.startsWith("#")) continue
            val k = l.split(Regex("[\\s=]+"), 2); val v = k.getOrElse(1) { "" }.trim().trim('"')
            when (k[0].lowercase()) {
                "host" -> { flush(); val n = v.split(' ').first(); cur = if (n.contains('*') || n.contains('?') || n.startsWith("!")) null else Profile(name = n) }
                "match" -> flush()
                "hostname" -> cur = cur?.copy(host = v)
                "user" -> cur = cur?.copy(user = v)
                "port" -> cur = cur?.copy(port = v.toIntOrNull() ?: 22)
                "localforward" -> cur = cur?.let { c -> val a = v.split(Regex("\\s+")); if (a.size == 2) c.copy(tunnels = (c.tunnels + "\n" + a[0].substringAfterLast(':') + ":" + a[1]).trim()) else c }
            }
        }
        flush(); return out
    }

    class Tunnel(val local: Int, val host: String, val remote: Int) { override fun toString() = "$local:$host:$remote" }
    /** Przekierowania z tekstu; „8080:80” = localhost:80 na serwerze. Błędne wiersze pomijane. */
    fun tunnels(t: String): List<Tunnel> = t.lines().mapNotNull { l ->
        val a = l.trim().split(':')
        fun port(s: String) = s.toIntOrNull()?.takeIf { it in 1..65535 }
        when (a.size) {
            2 -> Tunnel(port(a[0]) ?: return@mapNotNull null, "localhost", port(a[1]) ?: return@mapNotNull null)
            3 -> Tunnel(port(a[0]) ?: return@mapNotNull null, a[1].ifBlank { "localhost" }, port(a[2]) ?: return@mapNotNull null)
            else -> null
        }
    }

    // ---------- komendy ----------
    private val STARTERS = listOf(
        Snippet("st_disk", "Miejsce na dyskach", "df -h"), Snippet("st_mem", "Pamięć", "free -h"),
        Snippet("st_top", "Procesy", "top"), Snippet("st_up", "Czas działania", "uptime"),
        Snippet("st_find", "Szukaj pliku", "find . -iname '*{nazwa}*' 2>/dev/null | head -50"),
        Snippet("st_svc", "Stan usługi", "systemctl status {usługa} --no-pager"),
        Snippet("st_logs", "Logi systemu", "journalctl -n 100 --no-pager"),
        Snippet("st_docker", "Kontenery Dockera", "docker ps"),
        Snippet("st_apt", "Aktualizuj system (apt)", "sudo apt update && sudo apt upgrade", confirm = true),
        Snippet("st_reboot", "Restart serwera", "sudo reboot", confirm = true),
    )
    fun snippets(ctx: Context): List<Snippet> = if (!p(ctx).contains("snippets")) STARTERS else list(ctx, "snippets") { Snippet.from(it) }
    fun snippetsFor(ctx: Context, profile: String) = snippets(ctx).filter { it.profile.isEmpty() || it.profile == profile }.sortedWith(compareByDescending<Snippet> { it.used }.thenBy { it.profile.isEmpty() })
    fun saveSnippet(ctx: Context, sn: Snippet) {
        val l = snippets(ctx).toMutableList(); val i = l.indexOfFirst { it.id == sn.id }
        if (i >= 0) l[i] = sn else l += sn
        save(ctx, "snippets", l.map { it.json() })
    }
    fun deleteSnippet(ctx: Context, id: String) = save(ctx, "snippets", snippets(ctx).filterNot { it.id == id }.map { it.json() })
    fun usedSnippet(ctx: Context, id: String) { snippets(ctx).firstOrNull { it.id == id }?.let { saveSnippet(ctx, it.copy(used = it.used + 1)) } }

    // ---------- historia poleceń z pola wpisywania ----------
    fun history(ctx: Context, id: String): List<String> = try { val a = JSONArray(p(ctx).getString("hist_$id", "[]")); List(a.length()) { a.getString(it) } } catch (_: Throwable) { emptyList() }
    fun addHistory(ctx: Context, id: String, cmd: String) {
        // polecenie zaczęte spacją (jak w bashu) i pojedyncze słowa po pytaniu o hasło nie trafiają do historii
        if (cmd.isBlank() || cmd.startsWith(" ")) return
        p(ctx).edit().putString("hist_$id", JSONArray((listOf(cmd) + history(ctx, id).filterNot { it == cmd }).take(60)).toString()).apply()
    }

    // ---------- klucze ----------
    fun keys(ctx: Context) = list(ctx, "keys") { Key.from(it) }
    fun key(ctx: Context, id: String) = keys(ctx).firstOrNull { it.id == id }
    fun addKey(ctx: Context, k: Key, private: ByteArray, pass: String?): Boolean {
        if (!Vault.put(ctx, k.secretId, private)) return false
        if (!Vault.put(ctx, k.passId, pass)) return false
        save(ctx, "keys", keys(ctx).filterNot { it.id == k.id }.map { it.json() } + k.json()); return true
    }
    fun deleteKey(ctx: Context, id: String) {
        key(ctx, id)?.let { Vault.put(ctx, it.secretId, null as String?); Vault.put(ctx, it.passId, null as String?) }
        save(ctx, "keys", keys(ctx).filterNot { it.id == id }.map { it.json() })
    }

    // ---------- znane serwery (odcisk klucza) ----------
    class Host(val name: String, val type: String, val key: String, val at: Long)
    fun hosts(ctx: Context): List<Host> = list(ctx, "hosts") { Host(it.optString("h"), it.optString("t"), it.optString("k"), it.optLong("a")) }
    private fun saveHosts(ctx: Context, l: List<Host>) = save(ctx, "hosts", l.map { JSONObject().put("h", it.name).put("t", it.type).put("k", it.key).put("a", it.at) })
    fun trust(ctx: Context, name: String, type: String, key: String) = saveHosts(ctx, hosts(ctx).filterNot { it.name == name && it.type == type } + Host(name, type, key, System.currentTimeMillis()))
    fun forget(ctx: Context, name: String) = saveHosts(ctx, hosts(ctx).filterNot { it.name == name })

    // ---------- ustawienia ----------
    class Opts(var fontSp: Float = 13f, var scheme: String = "pixel", var keysRow: Boolean = true, var inputBar: Boolean = false, var volumeFont: Boolean = false,
               var keepScreen: Boolean = true, var reconnect: Boolean = true, var bell: Boolean = true, var lock: Boolean = false, var secure: Boolean = false,
               var ligCursorBlink: Boolean = true, var extraKeys: String = DEFAULT_KEYS)
    const val DEFAULT_KEYS = "ESC TAB CTRL ALT LEFT UP DOWN RIGHT | - / ~ HOME END PGUP PGDN"
    fun opts(ctx: Context): Opts { val s = p(ctx); return Opts(s.getFloat("o_font", 13f), s.getString("o_scheme", "pixel")!!, s.getBoolean("o_keys", true), s.getBoolean("o_bar", false), s.getBoolean("o_vol", false),
        s.getBoolean("o_screen", true), s.getBoolean("o_recon", true), s.getBoolean("o_bell", true), s.getBoolean("o_lock", false), s.getBoolean("o_secure", false), s.getBoolean("o_blink", true),
        s.getString("o_extra", DEFAULT_KEYS)!!.ifBlank { DEFAULT_KEYS }) }
    fun saveOpts(ctx: Context, o: Opts) = p(ctx).edit().putFloat("o_font", o.fontSp).putString("o_scheme", o.scheme).putBoolean("o_keys", o.keysRow).putBoolean("o_bar", o.inputBar).putBoolean("o_vol", o.volumeFont)
        .putBoolean("o_screen", o.keepScreen).putBoolean("o_recon", o.reconnect).putBoolean("o_bell", o.bell).putBoolean("o_lock", o.lock).putBoolean("o_secure", o.secure).putBoolean("o_blink", o.ligCursorBlink)
        .putString("o_extra", o.extraKeys).apply()
}

/** Kolory terminala: tło, tekst, kursor i 16 kolorów podstawowych. */
class TermScheme(val id: String, val name: String, val bg: Int, val fg: Int, val cursor: Int, val ansi: IntArray) {
    companion object {
        private fun c(s: String) = s.split(' ').map { (0xFF000000 or it.toLong(16)).toInt() }.toIntArray()
        private fun s(id: String, name: String, base: String, ansi: String): TermScheme { val b = c(base); return TermScheme(id, name, b[0], b[1], b[2], c(ansi)) }
        val ALL = listOf(
            s("pixel", "Pixel (aplikacja)", "120E1A F4ECFF FF8FB8", "3A3049 FF6B8B 50E3A4 FFC857 7AA7FF D68CFF 5FD7E8 D9CFEA 7D6F99 FF94AB 86F2C3 FFDD8A A6C4FF E6B3FF 97ECF7 FFFFFF"),
            s("dark", "Ciemny", "101010 E6E6E6 FFFFFF", "2E2E2E E5534B 57AB5A DAAA3F 539BF5 B083F0 39C5CF CFCFCF 6E7681 FF938A 6BC46D F2CC60 6CB6FF DCBDFB 56D4DD FFFFFF"),
            s("matrix", "Matrix", "000A00 7CFF9B 00FF66", "0E2A14 FF6B6B 39FF6A D7FF5A 5AB8FF C08BFF 4FFFD0 B8FFC8 4F8A5C FF9C9C 8CFFA8 EBFF9C 9CD6FF DDBBFF A0FFE6 FFFFFF"),
            s("solar", "Solarized", "002B36 93A1A1 EEE8D5", "073642 DC322F 859900 B58900 268BD2 D33682 2AA198 EEE8D5 586E75 CB4B16 A3BE00 D9A520 5FAFE8 8C8FD6 5AC8BE FDF6E3"),
            s("amber", "Bursztyn (retro)", "160D00 FFB84D FFD48A", "3A2400 FF7A4D C9D24D FFD24D C99A5A E89A6B D9C08A FFD9A0 8A6A3A FFA07A E4EC80 FFE28A E0BC85 F7BE98 F0DDB4 FFF3DC"),
            s("light", "Jasny", "FAFAF7 24292F 0550AE", "24292F B3261E 116329 7D4E00 0550AE 6639BA 1B6F77 57606A 57606A A40E26 1A7F37 633C01 0969DA 8250DF 0A5D66 1F2328"),
        )
        fun byId(id: String) = ALL.firstOrNull { it.id == id } ?: ALL[0]
    }

    /** Składowa sześcianu 6×6×6 palety 256 kolorów. */
    private fun lv(x: Int): Int = if (x == 0) 0 else 55 + x * 40
    private fun rgb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    fun color(v: Int, def: Int): Int {
        if (v == Term.DEF) return def
        if (v and Term.RGB != 0) return (0xFF shl 24) or (v and 0xFFFFFF)
        if (v < 16) return ansi[v]
        if (v < 232) { val k = v - 16; return rgb(lv(k / 36), lv(k / 6 % 6), lv(k % 6)) }
        val g = 8 + (v - 232) * 10
        return rgb(g, g, g)
    }
}
