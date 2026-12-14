package com.jarvis.assistant

import android.content.Context

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("jarvis_prefs", Context.MODE_PRIVATE)

    var groqKey: String
        get() = prefs.getString("groq_key", "") ?: ""
        set(value) = prefs.edit().putString("groq_key", value.trim()).apply()

    var geminiKey: String
        get() = prefs.getString("gemini_key", "") ?: ""
        set(value) = prefs.edit().putString("gemini_key", value.trim()).apply()

    var openRouterKey: String
        get() = prefs.getString("openrouter_key", "") ?: ""
        set(value) = prefs.edit().putString("openrouter_key", value.trim()).apply()

    var userName: String
        get() = prefs.getString("user_name", "Señor") ?: "Señor"
        set(value) = prefs.edit().putString("user_name", value.trim().ifEmpty { "Señor" }).apply()

    fun hasAnyApiKey(): Boolean =
        groqKey.isNotEmpty() || geminiKey.isNotEmpty() || openRouterKey.isNotEmpty()
}
