package com.carlyrics.web

import android.content.Context
import java.util.concurrent.CopyOnWriteArraySet

object BackSeatLyricsSettings {

    private const val PREFS_NAME = "back_seat_lyrics_settings"
    private const val KEY_LIVE_SITE_ENABLED = "live_site_enabled"
    private const val KEY_LOCAL_HOSTING_ENABLED = "local_hosting_enabled"
    private const val DEFAULT_LIVE_SITE_ENABLED = true
    private const val DEFAULT_LOCAL_HOSTING_ENABLED = false

    private val listeners = CopyOnWriteArraySet<Listener>()

    @Volatile
    private var appContext: Context? = null

    fun initialize(context: Context) {
        appContext = context.applicationContext
    }

    fun liveSiteEnabled(context: Context? = null): Boolean {
        context?.let(::initialize)
        return prefs()?.getBoolean(KEY_LIVE_SITE_ENABLED, DEFAULT_LIVE_SITE_ENABLED)
            ?: DEFAULT_LIVE_SITE_ENABLED
    }

    fun localHostingEnabled(context: Context? = null): Boolean {
        context?.let(::initialize)
        return prefs()?.getBoolean(KEY_LOCAL_HOSTING_ENABLED, DEFAULT_LOCAL_HOSTING_ENABLED)
            ?: DEFAULT_LOCAL_HOSTING_ENABLED
    }

    fun setLiveSiteEnabled(context: Context, enabled: Boolean) {
        initialize(context)
        if (liveSiteEnabled() == enabled) return
        prefs()?.edit()?.putBoolean(KEY_LIVE_SITE_ENABLED, enabled)?.apply()
        notifyListeners()
    }

    fun setLocalHostingEnabled(context: Context, enabled: Boolean) {
        initialize(context)
        if (localHostingEnabled() == enabled) return
        prefs()?.edit()?.putBoolean(KEY_LOCAL_HOSTING_ENABLED, enabled)?.apply()
        notifyListeners()
    }

    fun observe(context: Context, listener: Listener) {
        initialize(context)
        listeners.add(listener)
        listener.onBackSeatLyricsSettingsChanged(
            liveSiteEnabled = liveSiteEnabled(),
            localHostingEnabled = localHostingEnabled()
        )
    }

    fun stopObserving(listener: Listener) {
        listeners.remove(listener)
    }

    private fun notifyListeners() {
        val liveSiteEnabled = liveSiteEnabled()
        val localHostingEnabled = localHostingEnabled()
        listeners.forEach { listener ->
            listener.onBackSeatLyricsSettingsChanged(liveSiteEnabled, localHostingEnabled)
        }
    }

    private fun prefs() =
        appContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun interface Listener {
        fun onBackSeatLyricsSettingsChanged(
            liveSiteEnabled: Boolean,
            localHostingEnabled: Boolean
        )
    }
}
