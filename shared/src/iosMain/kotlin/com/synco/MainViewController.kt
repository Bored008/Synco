package com.synco

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.window.ComposeUIViewController
import com.synco.ui.SyncoScreen
import platform.UIKit.UIViewController

fun MainViewController(): UIViewController = ComposeUIViewController {
    MaterialTheme {
        Surface {
            SyncoScreen(
                platformLabel = "iOS",
                engineStatus = "AVAudioEngine (pending macOS/Xcode phase)",
                onStartHost = {},
                onStartListener = {}
            )
        }
    }
}
