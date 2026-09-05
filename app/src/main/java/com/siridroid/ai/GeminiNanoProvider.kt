package com.siridroid.ai

import android.util.Log
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.Generation
import kotlinx.coroutines.flow.collect

/**
 * On-device, keyless Gemini Nano via the ML Kit Prompt API (beta).
 *
 * AICore must be installed, up to date, and have fetched its feature configuration
 * for this device. Status codes come from [FeatureStatus]:
 *   0 = UNAVAILABLE (unsupported, or AICore hasn't synced its config yet)
 *   1 = DOWNLOADABLE, 2 = DOWNLOADING, 3 = AVAILABLE
 *
 * The underlying AICore failure (e.g. error 601-bind failure, 606-feature not
 * found) is surfaced as a plain-text reply when one is available.
 */
class GeminiNanoProvider : AiProvider {
    override val name = "Gemini Nano (on-device)"

    override suspend fun complete(systemPrompt: String, userText: String): String {
        val model = Generation.getClient()

        val status = try {
            model.checkStatus()
        } catch (e: GenAiException) {
            Log.w(TAG, "checkStatus failed", e)
            val detail = e.message?.take(120) ?: "error code ${e.errorCode}"
            return "Checking for Gemini Nano failed with a system error ($detail). " +
                "Make sure your device is connected to the internet, then reboot and try again."
        }

        when (status) {
            FeatureStatus.UNAVAILABLE -> {
                // Pixel 9 class devices support Nano, but the ML Kit Prompt API is a
                // developer-preview feature: Google gates it behind AICore beta
                // enrollment (aicore-experimental group + Play Store beta + model
                // download in the AICore app). We deliberately steer users to the
                // stable Gemini cloud API instead of asking them to enroll a main
                // phone in a beta program.
                return "Gemini Nano isn't enabled on this device yet. It's a developer-preview feature that requires enrolling your Google account in Google's AICore beta — not worth it on a main phone. Instead, switch the AI provider to \u201cGemini (cloud)\u201d in Settings: it's stable, free, and just needs an API key from Google AI Studio."
            }
            FeatureStatus.DOWNLOADABLE, FeatureStatus.DOWNLOADING -> {
                val failed = try {
                    var failure: String? = null
                    model.download().collect { s ->
                        if (s is DownloadStatus.DownloadFailed) failure = s.e.message
                    }
                    failure
                } catch (e: GenAiException) {
                    Log.w(TAG, "model download failed", e)
                    e.message
                }
                if (failed != null) {
                    return "Downloading Gemini Nano failed (${failed.take(120)}). Make sure you're online and have storage space, then try again."
                }
            }
            else -> Unit
        }

        return try {
            val response = model.generateContent("$systemPrompt\n\nUser request: $userText")
            response.candidates.firstOrNull()?.text?.trim()
                ?: "Gemini Nano returned an empty response."
        } catch (e: GenAiException) {
            Log.w(TAG, "generateContent failed", e)
            return "Gemini Nano failed with system error code ${e.errorCode}. Try again in a few minutes after the on-device AI service finishes updating."
        }
    }

    private companion object {
        const val TAG = "GeminiNano"
    }
}