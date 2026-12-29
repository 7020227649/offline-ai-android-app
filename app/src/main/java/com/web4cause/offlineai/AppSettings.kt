package com.web4cause.offlineai

import android.content.Context

data class GenerationConfig(
    val temperature: Float = AppSettings.DEFAULT_TEMPERATURE,
    val maxTokens: Int = AppSettings.DEFAULT_MAX_TOKENS,
    val systemPrompt: String = AppSettings.DEFAULT_SYSTEM_PROMPT
)

class AppSettings(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    companion object {
        private const val PREFS_NAME = "offline_ai_prefs"
        private const val KEY_TEMP = "temperature"
        private const val KEY_MAX_TOKENS = "max_tokens"
        private const val KEY_SYSTEM_PROMPT = "system_prompt"
        private const val KEY_LAST_MODEL = "last_model_file"
        private const val KEY_WEB_SEARCH = "web_search_enabled"
        private const val KEY_WEB_SEARCH_V2_MIGRATED = "web_search_v2_migrated"
        private const val KEY_THINK_MODE = "think_mode_enabled"
        private const val KEY_THINK_MODE_V2_MIGRATED = "think_mode_v2_migrated"
        private const val KEY_AUTO_API_SERVER = "auto_api_server_enabled"
        private const val KEY_AUTO_SPEAK = "auto_speak_enabled"
        private const val KEY_THREAD_COUNT = "cpu_thread_count"
        private const val KEY_VOICE_LANG = "voice_language_tag"
        private const val KEY_APP_LOCK = "app_lock_enabled"
        private const val KEY_AGENT_TOOLS = "agent_tools_enabled"
        private const val KEY_ONBOARDING_SHOWN = "onboarding_shown"
        private const val KEY_THEME_MODE = "theme_mode"

        const val THEME_DARK = "dark"
        const val THEME_LIGHT = "light"
        const val THEME_SYSTEM = "system"
        private const val KEY_JARVIS_MEDIA_ACK = "jarvis_media_ack_enabled"
        private const val KEY_BENCH_PREFIX = "bench_toks_"
        private const val KEY_JARVIS_ENABLED = "jarvis_enabled"
        private const val KEY_JARVIS_NAME = "jarvis_name"
        private const val KEY_JARVIS_TARGET_PKG = "jarvis_target_pkg"
        private const val KEY_JARVIS_IGNORE_GROUPS = "jarvis_ignore_groups"
        private const val KEY_JARVIS_RULES = "jarvis_rules"
        private const val KEY_JARVIS_DELAY_SECONDS = "jarvis_delay_seconds"
        private const val KEY_JARVIS_PAUSE_MINUTES = "jarvis_pause_minutes"
        private const val KEY_JARVIS_SCHEDULE_ENABLED = "jarvis_schedule_enabled"
        private const val KEY_JARVIS_SCHEDULE_START = "jarvis_schedule_start_hour"
        private const val KEY_JARVIS_SCHEDULE_END = "jarvis_schedule_end_hour"
        private const val KEY_JARVIS_ALWAYS_ON = "jarvis_always_on_enabled"

        const val DEFAULT_TEMPERATURE = 0.7f
        const val DEFAULT_MAX_TOKENS = 256
        const val DEFAULT_SYSTEM_PROMPT = ""
        const val DEFAULT_JARVIS_DELAY_SECONDS = 60
        const val DEFAULT_JARVIS_PAUSE_MINUTES = 15
    }

    fun loadGenerationConfig(): GenerationConfig = GenerationConfig(
        temperature = prefs.getFloat(KEY_TEMP, DEFAULT_TEMPERATURE).coerceIn(0.0f, 1.5f),
        maxTokens = prefs.getInt(KEY_MAX_TOKENS, DEFAULT_MAX_TOKENS).coerceIn(64, 1024),
        systemPrompt = prefs.getString(KEY_SYSTEM_PROMPT, DEFAULT_SYSTEM_PROMPT)?.trim().orEmpty()
    )

    fun saveGenerationConfig(config: GenerationConfig) {
        prefs.edit()
            .putFloat(KEY_TEMP, config.temperature.coerceIn(0.0f, 1.5f))
            .putInt(KEY_MAX_TOKENS, config.maxTokens.coerceIn(64, 1024))
            .putString(KEY_SYSTEM_PROMPT, config.systemPrompt.trim())
            .apply()
    }

    var lastModelFile: String?
        get() = prefs.getString(KEY_LAST_MODEL, null)
        set(value) {
            prefs.edit().putString(KEY_LAST_MODEL, value).apply()
        }

    init {
        // One-time migration for v2.6.5:
        // - Switch web search to Auto mode (false) so casual chat like "hi" stops pulling Wikipedia definitions.
        // - Turn Think mode ON by default so users can see the AI's reasoning live before the reply.
        if (!prefs.getBoolean(KEY_WEB_SEARCH_V2_MIGRATED, false)) {
            prefs.edit()
                .putBoolean(KEY_WEB_SEARCH, false)
                .putBoolean(KEY_WEB_SEARCH_V2_MIGRATED, true)
                .apply()
        }
        if (!prefs.getBoolean(KEY_THINK_MODE_V2_MIGRATED, false)) {
            prefs.edit()
                .putBoolean(KEY_THINK_MODE, true)
                .putBoolean(KEY_THINK_MODE_V2_MIGRATED, true)
                .apply()
        }
    }

    var webSearchEnabled: Boolean
        get() = prefs.getBoolean(KEY_WEB_SEARCH, false)
        set(value) {
            prefs.edit().putBoolean(KEY_WEB_SEARCH, value).apply()
        }

    var thinkModeEnabled: Boolean
        get() = prefs.getBoolean(KEY_THINK_MODE, true)
        set(value) {
            prefs.edit().putBoolean(KEY_THINK_MODE, value).apply()
        }

    var autoApiServerEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_API_SERVER, true)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_API_SERVER, value).apply()
        }

    var autoSpeakEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_SPEAK, false)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_SPEAK, value).apply()
        }

    /** 0 = Auto (up to 6 cores); explicit values 2/4/6/8 override thread count. */
    var threadCount: Int
        get() = prefs.getInt(KEY_THREAD_COUNT, 0).coerceIn(0, 8)
        set(value) {
            prefs.edit().putInt(KEY_THREAD_COUNT, value.coerceIn(0, 8)).apply()
        }

    /** "" = device default, or BCP-47 tag like "en-IN", "hi-IN", "mr-IN". */
    var voiceLanguageTag: String
        get() = prefs.getString(KEY_VOICE_LANG, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_VOICE_LANG, value).apply()
        }

    var appLockEnabled: Boolean
        get() = prefs.getBoolean(KEY_APP_LOCK, false)
        set(value) {
            prefs.edit().putBoolean(KEY_APP_LOCK, value).apply()
        }

    var agentToolsEnabled: Boolean
        get() = prefs.getBoolean(KEY_AGENT_TOOLS, true)
        set(value) {
            prefs.edit().putBoolean(KEY_AGENT_TOOLS, value).apply()
        }

    var onboardingShown: Boolean
        get() = prefs.getBoolean(KEY_ONBOARDING_SHOWN, false)
        set(value) {
            prefs.edit().putBoolean(KEY_ONBOARDING_SHOWN, value).apply()
        }

    /** "dark" (default), "light", or "system". */
    var themeMode: String
        get() = prefs.getString(KEY_THEME_MODE, THEME_DARK) ?: THEME_DARK
        set(value) {
            prefs.edit().putString(KEY_THEME_MODE, value).apply()
        }

    var jarvisMediaAckEnabled: Boolean
        get() = prefs.getBoolean(KEY_JARVIS_MEDIA_ACK, true)
        set(value) {
            prefs.edit().putBoolean(KEY_JARVIS_MEDIA_ACK, value).apply()
        }

    fun saveModelBenchmark(fileName: String, tokPerSec: Float) {
        prefs.edit().putFloat("$KEY_BENCH_PREFIX$fileName", tokPerSec).apply()
    }

    fun getModelBenchmark(fileName: String): Float =
        prefs.getFloat("$KEY_BENCH_PREFIX$fileName", 0f)

    var jarvisEnabled: Boolean
        get() = prefs.getBoolean(KEY_JARVIS_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_JARVIS_ENABLED, value).apply()
        }

    var jarvisName: String
        get() = prefs.getString(KEY_JARVIS_NAME, "Jarvis")?.trim().orEmpty().ifEmpty { "Jarvis" }
        set(value) {
            prefs.edit().putString(KEY_JARVIS_NAME, value.trim().ifEmpty { "Jarvis" }).apply()
        }

    var jarvisTargetPackage: String
        get() = prefs.getString(KEY_JARVIS_TARGET_PKG, JarvisAutoReplyService.PKG_WHATSAPP_BUSINESS)
            ?: JarvisAutoReplyService.PKG_WHATSAPP_BUSINESS
        set(value) {
            prefs.edit().putString(KEY_JARVIS_TARGET_PKG, value).apply()
        }

    var jarvisIgnoreGroups: Boolean
        get() = prefs.getBoolean(KEY_JARVIS_IGNORE_GROUPS, true)
        set(value) {
            prefs.edit().putBoolean(KEY_JARVIS_IGNORE_GROUPS, value).apply()
        }

    var jarvisRules: String
        get() = prefs.getString(KEY_JARVIS_RULES, "")?.trim().orEmpty()
        set(value) {
            prefs.edit().putString(KEY_JARVIS_RULES, value.trim()).apply()
        }

    var jarvisDelaySeconds: Int
        get() = prefs.getInt(KEY_JARVIS_DELAY_SECONDS, DEFAULT_JARVIS_DELAY_SECONDS).coerceIn(0, 300)
        set(value) {
            prefs.edit().putInt(KEY_JARVIS_DELAY_SECONDS, value.coerceIn(0, 300)).apply()
        }

    var jarvisPauseMinutes: Int
        get() = prefs.getInt(KEY_JARVIS_PAUSE_MINUTES, DEFAULT_JARVIS_PAUSE_MINUTES).coerceIn(1, 120)
        set(value) {
            prefs.edit().putInt(KEY_JARVIS_PAUSE_MINUTES, value.coerceIn(1, 120)).apply()
        }

    var jarvisScheduleEnabled: Boolean
        get() = prefs.getBoolean(KEY_JARVIS_SCHEDULE_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_JARVIS_SCHEDULE_ENABLED, value).apply()
        }

    var jarvisScheduleStartHour: Int
        get() = prefs.getInt(KEY_JARVIS_SCHEDULE_START, 21).coerceIn(0, 23)
        set(value) {
            prefs.edit().putInt(KEY_JARVIS_SCHEDULE_START, value.coerceIn(0, 23)).apply()
        }

    var jarvisScheduleEndHour: Int
        get() = prefs.getInt(KEY_JARVIS_SCHEDULE_END, 9).coerceIn(0, 23)
        set(value) {
            prefs.edit().putInt(KEY_JARVIS_SCHEDULE_END, value.coerceIn(0, 23)).apply()
        }

    var jarvisAlwaysOnEnabled: Boolean
        get() = prefs.getBoolean(KEY_JARVIS_ALWAYS_ON, false)
        set(value) {
            prefs.edit().putBoolean(KEY_JARVIS_ALWAYS_ON, value).apply()
        }
}
