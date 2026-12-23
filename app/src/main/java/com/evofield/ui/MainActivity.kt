package com.evofield.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Sim.init(applicationContext)
        setContent {
            EvoTheme {
                AppRoot()
            }
        }
    }

    override fun onStop() {
        super.onStop()
        // Running in the background is not supported yet: pause and keep the state.
        Sim.autosave()
    }
}

enum class Screen { MAIN, STATS, NEW, RELEASE, SAVES }

@Composable
fun AppRoot() {
    var screen by remember { mutableStateOf(Screen.MAIN) }
    val frame = Sim.frame.value
    val message = Sim.message.value

    BackHandler(enabled = screen != Screen.MAIN) { screen = Screen.MAIN }

    // Keep the display awake while the simulation is running.
    val view = LocalView.current
    val running = frame?.running == true
    SideEffect { view.keepScreenOn = running }

    LaunchedEffect(message) {
        if (message.isNotEmpty()) {
            delay(4000)
            if (Sim.message.value == message) Sim.message.value = ""
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Bg)
    ) {
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (frame == null) {
                Text(text = "Starting\u2026", color = Ink2, modifier = Modifier.padding(16.dp))
            } else {
                when (screen) {
                    Screen.MAIN -> MainScreen(frame = frame, onNavigate = { screen = it })
                    Screen.STATS -> StatsScreen(frame = frame, onBack = { screen = Screen.MAIN })
                    Screen.NEW -> NewWorldScreen(frame = frame, release = false, onBack = { screen = Screen.MAIN })
                    Screen.RELEASE -> NewWorldScreen(frame = frame, release = true, onBack = { screen = Screen.MAIN })
                    Screen.SAVES -> SavesScreen(frame = frame, onBack = { screen = Screen.MAIN })
                }
            }
        }
        if (message.isNotEmpty()) {
            Text(
                text = message,
                color = Ink,
                fontSize = 13.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(PanelHi)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }
}
