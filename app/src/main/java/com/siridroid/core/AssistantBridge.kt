package com.siridroid.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class Phase(val label: String) {
    IDLE("Idle"),
    LOADING_MODEL("Loading speech model…"),
    LISTENING("Listening for the wake word"),
    CAPTURING("Listening…"),
    THINKING("Thinking…"),
    SPEAKING("Speaking…"),
    ERROR("Error"),
}

data class ChatMessage(val role: Role, val text: String) {
    enum class Role { USER, ASSISTANT }
}

/**
 * Single source of truth for everything the UI shows. Updated by [com.siridroid.service.AssistantService].
 */
object AssistantBridge {
    private val _phase = MutableStateFlow(Phase.IDLE)
    val phase: StateFlow<Phase> = _phase.asStateFlow()

    private val _transcript = MutableStateFlow("")
    val transcript: StateFlow<String> = _transcript.asStateFlow()

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    fun setPhase(p: Phase) { _phase.value = p }
    fun setTranscript(t: String) { _transcript.value = t }
    fun setError(e: String?) { _error.value = e }
    fun setRunning(r: Boolean) { _running.value = r }
    fun addMessage(user: String, assistant: String) {
        val list = _messages.value.toMutableList()
        list += ChatMessage(ChatMessage.Role.USER, user)
        list += ChatMessage(ChatMessage.Role.ASSISTANT, assistant)
        _messages.value = list
        _transcript.value = ""
    }
    fun clearMessages() { _messages.value = emptyList() }
}