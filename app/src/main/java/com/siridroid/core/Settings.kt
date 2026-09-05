package com.siridroid.core

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "settings")

enum class AiProviderType(
    val id: String,
    val label: String,
    val defaultBaseUrl: String = "",
    val defaultModel: String = "",
) {
    NONE("none", "Off — on-device commands only"),
    OLLAMA("ollama", "Ollama (server)", "http://192.168.1.100:11434/v1", "llama3.2"),
    OPENAI("openai", "OpenAI", "https://api.openai.com/v1", "gpt-4o-mini"),
    GROK("grok", "Grok (xAI)", "https://api.x.ai/v1", "grok-4.5"),
    POLLINATIONS("pollinations", "Pollinations (free, no key)", "https://text.pollinations.ai/openai", "openai"),
    GROQ("groq", "Groq (free tier)", "https://api.groq.com/openai/v1", "openai/gpt-oss-20b"),
    GEMINI_API("gemini-api", "Gemini (cloud, free tier)", "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-2.5-flash"),
    GEMINI_NANO("gemini-nano", "Gemini Nano (on-device, beta)", "", "");

    companion object {
        fun fromId(id: String): AiProviderType =
            entries.firstOrNull { it.id == id } ?: NONE
    }
}

data class AppSettings(
    val wakeWordEnabled: Boolean = true,
    val listeningSounds: Boolean = true,
    val aiProvider: AiProviderType = AiProviderType.NONE,
    val aiBaseUrl: String = "",
    val aiApiKey: String = "",
    val aiModel: String = "",
    val wakePhrase: String = "hey siri",
)

object Settings {
    private val KEY_WAKE_ENABLED = booleanPreferencesKey("wake_enabled")
    private val KEY_SOUNDS = booleanPreferencesKey("listening_sounds")
    private val KEY_PROVIDER = stringPreferencesKey("ai_provider")
    private val KEY_BASE_URL = stringPreferencesKey("ai_base_url")
    private val KEY_API_KEY = stringPreferencesKey("ai_api_key")
    private val KEY_MODEL = stringPreferencesKey("ai_model")
    private val KEY_WAKE_PHRASE = stringPreferencesKey("wake_phrase")

    val settingsFlow: Flow<AppSettings>
        get() = App.context.dataStore.data.map { p ->
            AppSettings(
                wakeWordEnabled = p[KEY_WAKE_ENABLED] ?: true,
                listeningSounds = p[KEY_SOUNDS] ?: true,
                aiProvider = AiProviderType.fromId(p[KEY_PROVIDER] ?: ""),
                aiBaseUrl = p[KEY_BASE_URL] ?: "",
                aiApiKey = p[KEY_API_KEY] ?: "",
                aiModel = p[KEY_MODEL] ?: "",
                wakePhrase = p[KEY_WAKE_PHRASE] ?: "hey siri",
            )
        }

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        App.context.dataStore.edit { p ->
            val s = transform(
                AppSettings(
                    wakeWordEnabled = p[KEY_WAKE_ENABLED] ?: true,
                    listeningSounds = p[KEY_SOUNDS] ?: true,
                    aiProvider = AiProviderType.fromId(p[KEY_PROVIDER] ?: ""),
                    aiBaseUrl = p[KEY_BASE_URL] ?: "",
                    aiApiKey = p[KEY_API_KEY] ?: "",
                    aiModel = p[KEY_MODEL] ?: "",
                    wakePhrase = p[KEY_WAKE_PHRASE] ?: "hey siri",
                )
            )
            p[KEY_WAKE_ENABLED] = s.wakeWordEnabled
            p[KEY_SOUNDS] = s.listeningSounds
            p[KEY_PROVIDER] = s.aiProvider.id
            p[KEY_BASE_URL] = s.aiBaseUrl
            p[KEY_API_KEY] = s.aiApiKey
            p[KEY_MODEL] = s.aiModel
            p[KEY_WAKE_PHRASE] = s.wakePhrase
        }
    }
}

/** Simple application context holder so singletons can reach the Context. */
object App {
    lateinit var context: Context
}