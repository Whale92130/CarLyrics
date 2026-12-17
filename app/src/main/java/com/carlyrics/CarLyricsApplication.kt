package com.carlyrics

import android.app.Application
import android.util.Log
import androidx.appcompat.app.AppCompatDelegate
import com.google.android.material.color.DynamicColors
import com.google.firebase.database.FirebaseDatabase
import java.util.concurrent.atomic.AtomicBoolean

class CarLyricsApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
        DynamicColors.applyToActivitiesIfAvailable(this)
        com.carlyrics.car.LyricsDisplaySettings.initialize(this)
        enableFirebaseDatabasePersistence()
    }

    private fun enableFirebaseDatabasePersistence() {
        if (!persistenceAttempted.compareAndSet(false, true)) return

        runCatching {
            FirebaseDatabase.getInstance().setPersistenceEnabled(true)
        }.onFailure { error ->
            Log.w(TAG, "Firebase database persistence was not enabled", error)
        }
    }

    companion object {
        private const val TAG = "CarLyricsApplication"
        private val persistenceAttempted = AtomicBoolean(false)
    }
}
