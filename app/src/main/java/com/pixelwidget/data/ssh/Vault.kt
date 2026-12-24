package com.pixelwidget.data.ssh

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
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
