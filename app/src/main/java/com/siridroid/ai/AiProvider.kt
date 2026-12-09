package com.siridroid.ai

import com.siridroid.core.AiProviderType
import com.siridroid.core.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

interface AiProvider {
    val name: String

    /** Returns the assistant's reply text, or throws on failure. */
    suspend fun complete(systemPrompt: String, userText: String): String
}

object AiProviderFactory {
    fun create(settings: AppSettings): AiProvider? = when (settings.aiProvider) {
        AiProviderType.NONE -> null
        else -> OpenAiCompatProvider(
            baseUrl = settings.aiBaseUrl,
            apiKey = settings.aiApiKey,
            model = settings.aiModel,
            provider = settings.aiProvider,
        )
    }
}

/**
 * Handles every provider that speaks the OpenAI chat-completions protocol:
 * OpenAI, Grok (xAI), Ollama and Pollinations all use it, so one class covers all four.
 */
class OpenAiCompatProvider(
    private val baseUrl: String,
    private val apiKey: String,
    model: String,
    private val provider: AiProviderType,
) : AiProvider {

    override val name = provider.label

    private val modelName = model.ifBlank { provider.defaultModel }
    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .build()

    override suspend fun complete(systemPrompt: String, userText: String): String =
        withContext(Dispatchers.IO) {
            val endpoint = baseUrl.trimEnd('/') + "/chat/completions"
            assertEndpointAllowed(endpoint)
            // The body is only the fixed system prompt and this utterance.
            // Contacts, SMS, and earlier turns are not included.
            val payload = buildJsonObject {
                // Pollinations' anonymous tier must NOT get a model name: sending
                // one routes the request to their paid tier, which answers 402.
                if (provider != AiProviderType.POLLINATIONS && modelName.isNotBlank()) {
                    put("model", modelName)
                }
                putJsonArray("messages") {
                    addJsonObject {
                        put("role", "system")
                        put("content", systemPrompt)
                    }
                    addJsonObject {
                        put("role", "user")
                        put("content", userText)
                    }
                }
                put("stream", false)
            }.toString()

            var url = endpoint
            var hops = 0
            while (hops < 3) {
                val req = Request.Builder()
                    .url(url)
                    .post(payload.toRequestBody("application/json".toMediaType()))
                    .apply {
                        if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey")
                    }
                    .build()
                var redirectedTo: String? = null
                client.newCall(req).execute().use { resp ->
                    if (resp.code in 300..399) {
                        val loc = resp.header("Location")
                        if (loc.isNullOrBlank()) {
                            throw IOException("The AI server redirected, which was blocked.")
                        }
                        val next = resp.request.url.resolve(loc)
                            ?: throw IOException("The AI server sent a bad redirect.")
                        if (!next.host.equals(resp.request.url.host, ignoreCase = true)) {
                            throw IOException("Refusing a redirect to a different server.")
                        }
                        assertEndpointAllowed(next.toString())
                        redirectedTo = next.toString()
                        return@use
                    }
                    val body = resp.body?.string() ?: ""
                    if (!resp.isSuccessful) {
                        throw IOException(friendlyError(resp.code, body))
                    }
                    val content = try {
                        val root = Json.parseToJsonElement(body).jsonObject
                        root["choices"]
                            ?.jsonArray
                            ?.firstOrNull()
                            ?.jsonObject
                            ?.get("message")
                            ?.jsonObject
                            ?.get("content")
                            ?.jsonPrimitive
                            ?.content
                            ?.trim()
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        throw IOException("The AI response could not be read.")
                    }
                    return@withContext content ?: throw IOException("Empty response from $name")
                }
                val nextUrl = redirectedTo ?: throw IOException("The AI server redirected, which was blocked.")
                url = nextUrl
                hops++
            }
            throw IOException("The AI server redirected too many times.")
        }

    /** Turns raw HTTP failures into short, speakable messages (no JSON garbage). */
    private fun friendlyError(code: Int, body: String): String {
        val lower = body.lowercase()
        return when {
            code == 402 || lower.contains("payment required") -> when (provider) {
                AiProviderType.POLLINATIONS ->
                    "Pollinations' free tier is currently unavailable. Try again later, or switch to Groq in Settings with a free API key."
                else -> "Payment is required for this provider. Check your API key's billing in Settings."
            }
            code == 401 || code == 403 -> "The API key was rejected. Check it in Settings."
            code == 429 || lower.contains("rate limit") -> "Rate limited. Wait a moment and try again."
            code >= 500 -> "The AI service is having server problems. Try again in a bit."
            lower.contains("model_not_found") || lower.contains("model not found") ->
                "That model name isn't recognized. Check the model field in Settings."
            else -> "HTTP error $code. Check the provider settings and try again."
        }
    }
}