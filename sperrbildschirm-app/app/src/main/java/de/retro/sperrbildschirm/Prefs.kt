package de.retro.sperrbildschirm

import android.content.Context

/** Einfache Ablage für Server-Daten und Status. */
object Prefs {
    private fun p(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun get(c: Context, key: String): String = p(c).getString(key, "") ?: ""

    fun put(c: Context, key: String, value: String) {
        p(c).edit().putString(key, value).apply()
    }

    fun getLong(c: Context, key: String): Long = p(c).getLong(key, 0L)

    fun putLong(c: Context, key: String, value: Long) {
        p(c).edit().putLong(key, value).apply()
    }
}
