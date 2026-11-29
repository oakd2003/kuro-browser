package com.ryoma.kurobrowser

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate

/** 外観（端末に合わせる／明るい／暗い）。起動時に同期で読めるよう SharedPreferences に置く。 */
object Theme {
    const val SYSTEM = 0
    const val LIGHT = 1
    const val DARK = 2

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("appearance", Context.MODE_PRIVATE)

    fun mode(context: Context): Int = prefs(context).getInt(KEY_MODE, SYSTEM)

    fun set(context: Context, mode: Int) {
        prefs(context).edit().putInt(KEY_MODE, mode).apply()
    }

    fun label(context: Context, mode: Int): String = when (mode) {
        LIGHT -> context.getString(R.string.appearance_light)
        DARK -> context.getString(R.string.appearance_dark)
        else -> context.getString(R.string.appearance_system)
    }

    fun apply(mode: Int) {
        AppCompatDelegate.setDefaultNightMode(
            when (mode) {
                LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
                DARK -> AppCompatDelegate.MODE_NIGHT_YES
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            }
        )
    }

    private const val KEY_MODE = "mode"
}
