package com.example.data

import android.content.Context
import android.content.SharedPreferences

class ForwarderPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadConfig(): ForwarderConfig {
        val url = prefs.getString(KEY_SERVER_URL, ForwarderConfig.DEFAULT_SERVER_URL)
            ?: ForwarderConfig.DEFAULT_SERVER_URL
        val token = prefs.getString(KEY_AUTH_TOKEN, "") ?: ""
        val forwardAll = prefs.getBoolean(KEY_FORWARD_ALL, true)
        val allowed = prefs.getStringSet(KEY_ALLOWED_TAGS, null)
            ?.toSet()
            ?: ForwarderConfig.DEFAULT_PRESET_TAGS.toSet()
        val custom = prefs.getStringSet(KEY_CUSTOM_TAGS, null)?.toSet() ?: emptySet()
        val autoForwardShared = prefs.getBoolean(KEY_AUTO_FORWARD_SHARED, true)

        return ForwarderConfig(
            serverUrl = url,
            authToken = token,
            forwardAllAlerts = forwardAll,
            allowedAppTags = allowed,
            customAppTags = custom,
            autoForwardShared = autoForwardShared
        )
    }

    fun saveServerUrl(url: String) {
        prefs.edit().putString(KEY_SERVER_URL, url.trim()).apply()
    }

    fun saveAuthToken(token: String) {
        prefs.edit().putString(KEY_AUTH_TOKEN, token).apply()
    }

    fun saveForwardAllAlerts(forwardAll: Boolean) {
        prefs.edit().putBoolean(KEY_FORWARD_ALL, forwardAll).apply()
    }

    fun saveAllowedAppTags(tags: Set<String>) {
        prefs.edit().putStringSet(KEY_ALLOWED_TAGS, tags.toSet()).apply()
    }

    fun saveCustomAppTags(tags: Set<String>) {
        prefs.edit().putStringSet(KEY_CUSTOM_TAGS, tags.toSet()).apply()
    }

    fun saveAutoForwardShared(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_FORWARD_SHARED, enabled).apply()
    }

    companion object {
        private const val PREFS_NAME = "relay_pulse_prefs"
        private const val KEY_SERVER_URL = "server_url"
        private const val KEY_AUTH_TOKEN = "auth_token"
        private const val KEY_FORWARD_ALL = "forward_all_alerts"
        private const val KEY_ALLOWED_TAGS = "allowed_app_tags"
        private const val KEY_CUSTOM_TAGS = "custom_app_tags"
        private const val KEY_AUTO_FORWARD_SHARED = "auto_forward_shared"
    }
}
