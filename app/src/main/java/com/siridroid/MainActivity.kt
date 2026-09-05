package com.siridroid

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.lifecycle.lifecycleScope
import com.siridroid.ai.GeminiNanoProvider
import com.siridroid.service.AssistantService
import kotlinx.coroutines.launch
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.siridroid.core.App
import com.siridroid.ui.AssistantScreen
import com.siridroid.ui.SettingsScreen
import com.siridroid.ui.SiriDroidTheme

class MainActivity : ComponentActivity() {

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { /* handled implicitly; the service re-checks */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        App.context = applicationContext
        requestNeededPermissions()
        when (intent?.action) {
            Intent.ACTION_ASSIST -> handleAssist()
            ACTION_TEST_GEMINI -> runGeminiTest()
        }
        setContent {
            SiriDroidTheme {
                MainScreen()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == Intent.ACTION_ASSIST) {
            handleAssist()
        }
    }

    /**
     * The system delivers ACTION_ASSIST when SiriDroid is the default assistant
     * (side-button hold, assistant gesture). Start the engine and begin listening
     * immediately, like pressing the Talk button.
     */
    private fun handleAssist() {
        AssistantService.start(this)
        AssistantService.capture(this)
    }

    /** Diagnostic: runs the Gemini Nano provider directly and logs the outcome (triggered via adb). */
    private fun runGeminiTest() {
        lifecycleScope.launch {
            val result = try {
                GeminiNanoProvider().complete(
                    "You are a diagnostic test for an on-device assistant. Reply with exactly one word.",
                    "Are you working? Reply with exactly one word.",
                )
            } catch (e: Exception) {
                "EXCEPTION ${e.javaClass.simpleName}: ${e.message}"
            }
            Log.i("GeminiTest", "RESULT: $result")
        }
    }

    private companion object {
        const val ACTION_TEST_GEMINI = "com.siridroid.action.TEST_GEMINI"
    }

    private fun requestNeededPermissions() {
        val perms = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.SEND_SMS,
            Manifest.permission.READ_CONTACTS,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms += Manifest.permission.POST_NOTIFICATIONS
        }
        val missing = perms.filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray())
    }
}

@Composable
private fun MainScreen() {
    var tab by rememberSaveable { mutableIntStateOf(0) }

    Scaffold(
        containerColor = Color.Transparent,
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    icon = { Icon(Icons.Default.Home, contentDescription = null) },
                    label = { Text("Assistant") },
                )
                NavigationBarItem(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                    label = { Text("Settings") },
                )
            }
        },
    ) { padding ->
        Box(modifier = Modifier.padding(padding)) {
            when (tab) {
                0 -> AssistantScreen()
                1 -> SettingsScreen()
            }
        }
    }
}