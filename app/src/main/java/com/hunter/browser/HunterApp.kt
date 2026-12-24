package com.hunter.browser

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate

class HunterApp : Application() {
    override fun onCreate() {
        super.onCreate()
        applyTheme(Prefs.get(this).getString(Prefs.THEME, "dark"))
    }

    companion object {
        fun applyTheme(theme: String?) {
            AppCompatDelegate.setDefaultNightMode(
                when (theme) {
                    "light" -> AppCompatDelegate.MODE_NIGHT_NO
                    "system" -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                    else -> AppCompatDelegate.MODE_NIGHT_YES
                }
            )
        }
    }
}
