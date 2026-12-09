package com.siridroid.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.siridroid.core.AppSettings
import com.siridroid.core.AssistantBridge
import com.siridroid.core.ChatMessage
import com.siridroid.core.Phase
import com.siridroid.core.Settings
import com.siridroid.service.AssistantService

@Composable
fun AssistantScreen() {
    val context = LocalContext.current
    val phase by AssistantBridge.phase.collectAsState()
    val transcript by AssistantBridge.transcript.collectAsState()
    val messages by AssistantBridge.messages.collectAsState()
    val running by AssistantBridge.running.collectAsState()
    val error by AssistantBridge.error.collectAsState()
    val settings by Settings.settingsFlow.collectAsState(initial = AppSettings())
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(24.dp))

        Text(
            text = "Assistant",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.semantics { heading() },
        )

        Spacer(Modifier.height(16.dp))

        AssistantOrb(active = phase == Phase.LISTENING || phase == Phase.CAPTURING || phase == Phase.THINKING || phase == Phase.SPEAKING)

        Spacer(Modifier.height(24.dp))

        // Live region so TalkBack announces state changes (listening, thinking, speaking).
        Text(
            text = phase.label,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )

        if (transcript.isNotBlank() && phase == Phase.CAPTURING) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = transcript,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }

        if (error != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = error.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
        }

        Spacer(Modifier.height(24.dp))

        if (messages.isEmpty()) {
            Text(
                text = if (settings.wakeWordEnabled) {
                    "Say \u201c${settings.wakePhrase}\u201d and then your request.\nSpeech runs on this phone. AI is sent only to the provider you choose."
                } else {
                    "Wake word is off, so the microphone stays closed until you tap Talk or hold the side button.\nSpeech runs on this phone. AI is sent only to the provider you choose."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(messages) { msg ->
                    MessageBubble(msg)
                }
            }
        }

        // Invisible live region: TalkBack announces each new assistant reply as it lands.
        val lastReply = messages.lastOrNull { it.role == ChatMessage.Role.ASSISTANT }?.text.orEmpty()
        Box(
            modifier = Modifier
                .size(1.dp)
                .alpha(0f)
                .semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            Text(lastReply)
        }

        Spacer(Modifier.height(16.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (running) {
                FilledTonalButton(onClick = { AssistantService.stop(context) }) {
                    Text(
                        if (!settings.wakeWordEnabled && phase == Phase.IDLE) "Stop" else "Stop listening",
                    )
                }
                OutlinedButton(onClick = { AssistantService.capture(context) }) {
                    Text("Talk")
                }
            } else {
                Button(onClick = { AssistantService.start(context) }) {
                    Text("Start assistant")
                }
            }
        }
    }
}

@Composable
private fun AssistantOrb(active: Boolean) {
    val transition = rememberInfiniteTransition(label = "orb")
    val pulse by transition.animateFloat(
        initialValue = 0.92f,
        targetValue = if (active) 1.08f else 1.0f,
        animationSpec = infiniteRepeatable(tween(1400), RepeatMode.Reverse),
        label = "pulse",
    )
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(180.dp)) {
        Canvas(modifier = Modifier.size(180.dp * pulse)) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFFFFFFFF),
                        Color(0xFFB3E5FC),
                        Color(0xFF4FC3F7),
                        Color(0xFF0277BD),
                    ),
                    center = Offset(size.width / 2, size.height / 2),
                    radius = size.width / 2,
                ),
                radius = size.width / 2,
                center = Offset(size.width / 2, size.height / 2),
            )
        }
    }
}

@Composable
private fun MessageBubble(message: ChatMessage) {
    val isUser = message.role == ChatMessage.Role.USER
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start) {
        Surface(
            shape = CircleShape,
            color = if (isUser) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface,
            modifier = Modifier.widthIn(max = 280.dp),
        ) {
            Text(
                text = message.text,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}