package com.siridroid.ui

import android.app.role.RoleManager
import android.content.Intent
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.siridroid.core.AiProviderType
import com.siridroid.core.AppSettings
import com.siridroid.core.Settings
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.siridroid.models.ModelManager
import kotlinx.coroutines.launch

private fun shortLabel(type: AiProviderType): String = when (type) {
    AiProviderType.NONE -> "Off"
    AiProviderType.OLLAMA -> "Ollama"
    AiProviderType.OPENAI -> "OpenAI"
    AiProviderType.GROK -> "Grok"
    AiProviderType.POLLINATIONS -> "Pollinations"
    AiProviderType.GROQ -> "Groq (free)"
    AiProviderType.GEMINI_API -> "Gemini (cloud)"
    AiProviderType.GEMINI_NANO -> "Gemini Nano (beta)"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen() {
    val scope = rememberCoroutineScope()
    val settings by Settings.settingsFlow.collectAsState(initial = AppSettings())
    val modelState by ModelManager.state.collectAsState()

    // --- Default assistant role (side-button hold) ---
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var assistantAvailable by remember { mutableStateOf(false) }
    var assistantHeld by remember { mutableStateOf(false) }

    val refreshAssistantRole = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val rm = context.getSystemService(RoleManager::class.java)
            assistantAvailable = rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT)
            assistantHeld = assistantAvailable && rm.isRoleHeld(RoleManager.ROLE_ASSISTANT)
        } else {
            assistantAvailable = false
            assistantHeld = false
        }
    }

    val roleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { refreshAssistantRole() }

    DisposableEffect(lifecycleOwner) {
        refreshAssistantRole()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshAssistantRole()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "Settings",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
            modifier = Modifier.semantics { heading() },
        )

        SettingsCard(title = "Assistant") {
            AccessibleSwitchRow(
                label = "Wake word",
                description = "Listen continuously for \u201c${settings.wakePhrase}\u201d",
                checked = settings.wakeWordEnabled,
                onCheckedChange = { on ->
                    scope.launch { Settings.update { it.copy(wakeWordEnabled = on) } }
                },
            )
            AccessibleSwitchRow(
                label = "Listening sounds",
                description = "Play the assistant chimes",
                checked = settings.listeningSounds,
                onCheckedChange = { on ->
                    scope.launch { Settings.update { it.copy(listeningSounds = on) } }
                },
            )
            OutlinedTextField(
                value = settings.wakePhrase,
                onValueChange = { v ->
                    scope.launch { Settings.update { it.copy(wakePhrase = v) } }
                },
                label = { Text("Wake phrase") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        SettingsCard(title = "Side button (assistant)") {
            Text(
                text = when {
                    assistantHeld ->
                        "SiriDroid is your assistant now. Holding the side button (or using the assistant gesture) will start it listening immediately."
                    assistantAvailable ->
                        "Not set yet — holding the side button still opens your current assistant. Tap below to make SiriDroid the default."
                    else ->
                        "This device doesn't expose the assistant role, or runs Android 10 or older. The button below opens the system's digital-assistant settings instead."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val rm = context.getSystemService(RoleManager::class.java)
                    if (rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT) &&
                        !rm.isRoleHeld(RoleManager.ROLE_ASSISTANT)
                    ) {
                        runCatching {
                            roleLauncher.launch(rm.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT))
                        }
                    } else {
                        runCatching { context.startActivity(Intent(AndroidSettings.ACTION_VOICE_INPUT_SETTINGS)) }
                    }
                } else {
                    runCatching { context.startActivity(Intent(AndroidSettings.ACTION_VOICE_INPUT_SETTINGS)) }
                }
            }) {
                Text(if (assistantHeld) "Assistant enabled — manage" else "Set as assistant (side button)")
            }
        }

        SettingsCard(title = "AI provider") {
            Text(
                text = "Optional. Without a provider, only on-device commands work (time, date, flashlight, volume, open apps).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AiProviderType.entries.forEach { type ->
                    FilterChip(
                        selected = settings.aiProvider == type,
                        onClick = {
                            scope.launch {
                                Settings.update { current ->
                                    // Drop a base URL/model that belongs to a *different*
                                    // provider (e.g. switching Pollinations -> Gemini must
                                    // not keep Pollinations' URL), but preserve custom
                                    // values the user typed themselves.
                                    val urlIsStale = AiProviderType.entries.any {
                                        it != type && it.defaultBaseUrl.isNotBlank() &&
                                            it.defaultBaseUrl == current.aiBaseUrl
                                    }
                                    val modelIsStale = AiProviderType.entries.any {
                                        it != type && it.defaultModel.isNotBlank() &&
                                            it.defaultModel == current.aiModel
                                    }
                                    current.copy(
                                        aiProvider = type,
                                        aiBaseUrl = if (urlIsStale || current.aiBaseUrl.isBlank()) type.defaultBaseUrl else current.aiBaseUrl,
                                        aiModel = if (modelIsStale || current.aiModel.isBlank()) type.defaultModel else current.aiModel,
                                    )
                                }
                            }
                        },
                        label = { Text(shortLabel(type), style = MaterialTheme.typography.labelSmall) },
                    )
                }
            }

            if (settings.aiProvider == AiProviderType.GEMINI_NANO) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "Gemini Nano is a developer-preview (beta) feature. On a Pixel it requires enrolling your Google account in the Android AICore beta — not recommended on a main phone. Pick \u201cGemini (cloud)\u201d instead: it's stable, has a free tier, and only needs an API key from Google AI Studio.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            if (settings.aiProvider != AiProviderType.NONE &&
                settings.aiProvider != AiProviderType.GEMINI_NANO
            ) {
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = settings.aiBaseUrl,
                    onValueChange = { v -> scope.launch { Settings.update { it.copy(aiBaseUrl = v) } } },
                    label = { Text("Base URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = settings.aiApiKey,
                    onValueChange = { v -> scope.launch { Settings.update { it.copy(aiApiKey = v) } } },
                    label = { Text("API key (leave blank if not needed)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = settings.aiModel,
                    onValueChange = { v -> scope.launch { Settings.update { it.copy(aiModel = v) } } },
                    label = { Text("Model name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        SettingsCard(title = "On-device speech model") {
            val installed = ModelManager.isInstalled()
            Text(
                text = if (installed) {
                    "VOSK English model is installed."
                } else {
                    "The VOSK speech model (~40 MB) is needed for the wake word and speech recognition. It's downloaded once and stored on the device."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (modelState.downloading) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { modelState.progress },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = modelState.message,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (!installed) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = {
                    scope.launch {
                        runCatching { ModelManager.downloadAndExtract() }
                    }
                }) {
                    Text("Download speech model")
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

/**
 * A switch row exposed to TalkBack as a single toggleable element: the label,
 * description, and switch are merged into one node with the Switch role and an
 * on/off state description, so a screen reader user gets one clear target.
 */
@Composable
private fun AccessibleSwitchRow(
    label: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .semantics(mergeDescendants = true) {}
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = label, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.padding(horizontal = 8.dp))
        // Visual-only switch; the row above carries the accessible toggle.
        Switch(checked = checked, onCheckedChange = null, modifier = Modifier.clearAndSetSemantics {})
    }
}