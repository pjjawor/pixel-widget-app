package com.pixelwidget.data.ssh

/** Pytania w trakcie łączenia (nowy serwer, hasło, kod 2FA). Wywoływane z wątku sieciowego; odpowiedź blokuje. */
interface SshAsk {
    /** [old] = poprzedni odcisk, gdy klucz serwera się ZMIENIŁ (możliwe podsłuchiwanie). */
    fun trust(host: String, type: String, fingerprint: String, old: String?): Boolean
    /** Tekst wpisany przez użytkownika albo null (rezygnacja). [save] = czy pokazać „zapamiętaj”. */
    fun secret(title: String, prompt: String, echo: Boolean, canSave: Boolean): Answer?
    class Answer(val text: String, val save: Boolean)
}
