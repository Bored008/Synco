package com.synco.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
fun SyncoScreen(
    platformLabel: String,
    engineStatus: String,
    onStartHost: () -> Unit,
    onStartListener: () -> Unit,
    onEarbudOffsetChange: (Int) -> Unit = {}
) {
    var earbudOffsetMs by remember { mutableFloatStateOf(0f) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Synco", style = MaterialTheme.typography.headlineLarge)
        Text(
            text = "$platformLabel • Audio engine: $engineStatus",
            style = MaterialTheme.typography.bodyMedium
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Button(
                onClick = onStartHost,
                modifier = Modifier.weight(1f)
            ) {
                Text("Host Room")
            }
            OutlinedButton(
                onClick = onStartListener,
                modifier = Modifier.weight(1f)
            ) {
                Text("Join Room")
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Earbud Latency Trim: ${earbudOffsetMs.roundToInt()} ms",
                    style = MaterialTheme.typography.titleMedium
                )
                Slider(
                    value = earbudOffsetMs,
                    onValueChange = {
                        earbudOffsetMs = it
                        onEarbudOffsetChange(it.roundToInt())
                    },
                    valueRange = -500f..500f
                )
                Text(
                    text = "Cancel SBC/AAC/aptX/LDAC earbud delay differences per phone.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}
