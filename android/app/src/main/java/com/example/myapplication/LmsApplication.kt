package com.example.myapplication

import android.app.Application
import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.lifecycle.ProcessLifecycleOwner
import com.example.myapplication.update.GitHubUpdates
import com.example.myapplication.update.UpdateCoordinator

class LmsApplication : Application() {
    internal val updates by lazy { UpdateCoordinator(GitHubUpdates(this)) }

    override fun onCreate() {
        super.onCreate()
        AppCompatDelegate.setDefaultNightMode(ThemeChoice.read(this).nightMode)
        ProcessLifecycleOwner.get().lifecycle.addObserver(updates)
    }
}

internal enum class ThemeChoice(val nightMode: Int) {
    LIGHT(AppCompatDelegate.MODE_NIGHT_NO),
    DARK(AppCompatDelegate.MODE_NIGHT_YES),
    AUTO(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);

    fun apply(context: Context) {
        preferences(context).edit().putString("theme", name).apply()
        AppCompatDelegate.setDefaultNightMode(nightMode)
    }

    companion object {
        private fun preferences(context: Context) =
            context.getSharedPreferences("appearance", Context.MODE_PRIVATE)

        fun read(context: Context) =
            entries.firstOrNull { it.name == preferences(context).getString("theme", null) } ?: AUTO
    }
}
