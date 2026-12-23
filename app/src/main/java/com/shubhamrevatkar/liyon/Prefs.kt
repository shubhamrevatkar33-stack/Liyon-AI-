package com.shubhamrevatkar.liyon

import android.content.Context

object Prefs {
    private const val PREF_NAME = "liyon_prefs"
    private const val KEY_ASSISTANT_NAME = "assistant_name"
    private const val KEY_VOICE_NAME = "voice_name"
    private const val KEY_LIVE_MODEL = "live_model"
    private const val KEY_API_KEY = "gemini_api_key"
    private const val KEY_BG_MODE = "bg_listen_mode"

    const val DEFAULT_NAME = "Liyon"
    const val DEFAULT_VOICE = "Charon"
    const val DEFAULT_MODEL = "gemini-3.8-live"

    val AVAILABLE_VOICES = listOf("Charon", "Puck", "Fenrir", "Aoede", "Kore")
    val AVAILABLE_MODELS = listOf(
        "gemini-3.8-live",
        "gemini-2.5-flash-native-audio-preview-12-2025",
        "gemini-4-live",
        "gemini-live-1"
    )

    private fun p(ctx: Context) = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun getName(ctx: Context): String = p(ctx).getString(KEY_ASSISTANT_NAME, DEFAULT_NAME)?.ifBlank { DEFAULT_NAME } ?: DEFAULT_NAME
    fun setName(ctx: Context, v: String) = p(ctx).edit().putString(KEY_ASSISTANT_NAME, v.trim().ifBlank { DEFAULT_NAME }).apply()

    fun getVoice(ctx: Context): String = p(ctx).getString(KEY_VOICE_NAME, DEFAULT_VOICE)?.ifBlank { DEFAULT_VOICE } ?: DEFAULT_VOICE
    fun setVoice(ctx: Context, v: String) = p(ctx).edit().putString(KEY_VOICE_NAME, v.trim().ifBlank { DEFAULT_VOICE }).apply()

    fun getModel(ctx: Context): String {
        val m = p(ctx).getString(KEY_LIVE_MODEL, DEFAULT_MODEL)?.trim().orEmpty()
        // Auto-upgrade retired 09-2025 preview name to active gemini-3.8-live
        if (m.isEmpty() || m == "gemini-2.5-flash-native-audio-preview-09-2025") return DEFAULT_MODEL
        return m
    }
    fun setModel(ctx: Context, v: String) = p(ctx).edit().putString(KEY_LIVE_MODEL, v.trim().ifBlank { DEFAULT_MODEL }).apply()

    fun getApiKey(ctx: Context): String = p(ctx).getString(KEY_API_KEY, "") ?: ""
    fun setApiKey(ctx: Context, v: String) = p(ctx).edit().putString(KEY_API_KEY, v.trim()).apply()

    fun isBgMode(ctx: Context): Boolean = p(ctx).getBoolean(KEY_BG_MODE, true)
    fun setBgMode(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean(KEY_BG_MODE, on).apply()
}
