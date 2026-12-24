package com.synco.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal const val MIN_OFFSET_MS = -500f
internal const val MAX_OFFSET_MS = 500f
private const val NUDGE_STEP_MS = 50f

@Composable
internal fun NowSyncingCard(
    active: Boolean,
    statusLabel: String,
    offsetLabel: String,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = SyncoShapes.Card,
        color = SyncoPalette.Surface,
        border = SyncoPalette.InkBorder,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(SyncoPalette.HostCobaltSoft)
                            .border(SyncoPalette.InkBorder, RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        EqualizerMiniIcon(
                            color = SyncoPalette.HostCobalt,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            text = if (active) "NOW SYNCING" else "STANDBY",
                            style = MaterialTheme.typography.labelSmall,
                            color = SyncoPalette.HostCobalt,
                        )
                        Text(
                            text = "48 kHz Opus Stereo",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = SyncoPalette.Ink,
                        )
                    }
                }
                StickerBadge(
                    text = if (active) "SYNCED" else "IDLE",
                    backgroundColor = if (active) SyncoPalette.JoinMint else SyncoPalette.StickerYellow,
                    contentColor = SyncoPalette.Ink,
                    rotationDegrees = -4f,
                )
            }

            EqualizerWaveform(active = active)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = SyncoPalette.MutedInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = offsetLabel,
                    style = SyncoMonoStyle.copy(fontSize = 11.sp),
                )
            }
        }
    }
}

@Composable
internal fun EarbudTrimCard(
    earbudOffsetMs: Float,
    roundedOffset: Int,
    offsetLabel: String,
    isActive: Boolean,
    onOffsetChange: (Float) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = SyncoShapes.Card,
        color = SyncoPalette.Surface,
        border = SyncoPalette.InkBorder,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SyncoPalette.JoinLavender)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CardIconBadge {
                        TuneSlidersIcon(
                            color = SyncoPalette.Ink,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            text = "LATENCY TRIM",
                            style = MaterialTheme.typography.labelSmall,
                            color = SyncoPalette.Ink,
                        )
                        Text(
                            text = "EARBUD SYNC",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = SyncoPalette.Ink,
                        )
                    }
                }
                StickerBadge(
                    text = offsetLabel,
                    backgroundColor = if (isActive) SyncoPalette.JoinMint else SyncoPalette.StickerYellow,
                    contentColor = SyncoPalette.Ink,
                    rotationDegrees = 3f,
                )
            }

            HorizontalDivider(
                thickness = SyncoPalette.DividerWidth,
                color = SyncoPalette.Border,
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Slider(
                    value = earbudOffsetMs,
                    onValueChange = onOffsetChange,
                    valueRange = MIN_OFFSET_MS..MAX_OFFSET_MS,
                    modifier = Modifier.fillMaxWidth(),
                    colors = SliderDefaults.colors(
                        thumbColor = SyncoPalette.HostCobalt,
                        activeTrackColor = SyncoPalette.HostCobalt,
                        inactiveTrackColor = SyncoPalette.SurfaceSubtle,
                    ),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("-500 ms", style = MaterialTheme.typography.bodySmall, color = SyncoPalette.MutedInk)
                    Text("0 ms", style = MaterialTheme.typography.bodySmall, color = SyncoPalette.MutedInk)
                    Text("+500 ms", style = MaterialTheme.typography.bodySmall, color = SyncoPalette.MutedInk)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = { onOffsetChange(earbudOffsetMs - NUDGE_STEP_MS) },
                        enabled = earbudOffsetMs > MIN_OFFSET_MS,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                        shape = SyncoShapes.Pill,
                        border = SyncoPalette.InkBorder,
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = SyncoPalette.PureWhite,
                            contentColor = SyncoPalette.Ink,
                        ),
                    ) {
                        Text(text = "-50 ms", style = MaterialTheme.typography.labelLarge)
                    }
                    TextButton(
                        onClick = { onOffsetChange(0f) },
                        enabled = roundedOffset != 0,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                        shape = SyncoShapes.Pill,
                    ) {
                        Text(
                            text = "Reset",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (roundedOffset != 0) SyncoPalette.Ink else SyncoPalette.MutedInk,
                        )
                    }
                    OutlinedButton(
                        onClick = { onOffsetChange(earbudOffsetMs + NUDGE_STEP_MS) },
                        enabled = earbudOffsetMs < MAX_OFFSET_MS,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                        shape = SyncoShapes.Pill,
                        border = SyncoPalette.InkBorder,
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = SyncoPalette.PureWhite,
                            contentColor = SyncoPalette.Ink,
                        ),
                    ) {
                        Text(text = "+50 ms", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

@Composable
internal fun PlaybackControlsCard(
    exclusiveAudio: Boolean,
    onExclusiveAudioChange: (Boolean) -> Unit,
    pauseOnDisconnect: Boolean,
    onPauseOnDisconnectChange: (Boolean) -> Unit,
    pauseReason: String?,
    onResumeAudio: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = SyncoShapes.Card,
        color = SyncoPalette.Surface,
        border = SyncoPalette.InkBorder,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "PLAYBACK CONTROLS",
                style = MaterialTheme.typography.labelSmall,
                color = SyncoPalette.MutedInk,
            )

            if (!pauseReason.isNullOrBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = SyncoShapes.InnerTile,
                    color = SyncoPalette.StickerYellow,
                    border = SyncoPalette.InkBorder,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = pauseReason,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = SyncoPalette.Ink,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = onResumeAudio,
                            shape = SyncoShapes.Pill,
                            border = SyncoPalette.InkBorder,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SyncoPalette.HostCobalt,
                                contentColor = SyncoPalette.PureWhite,
                            ),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Text(
                                text = "Resume",
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
            }

            PlaybackToggleRow(
                title = "Exclusive audio",
                subtitle = "Auto-pause for other apps, resume when idle",
                checked = exclusiveAudio,
                onCheckedChange = onExclusiveAudioChange,
            )

            HorizontalDivider(
                thickness = 1.dp,
                color = SyncoPalette.Hairline,
            )

            PlaybackToggleRow(
                title = "Stop on disconnect",
                subtitle = "Mute if earbuds unplug or disconnect",
                checked = pauseOnDisconnect,
                onCheckedChange = onPauseOnDisconnectChange,
            )
        }
    }
}

@Composable
private fun PlaybackToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = SyncoPalette.Ink,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = SyncoPalette.MutedInk,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = SyncoPalette.PureWhite,
                checkedTrackColor = SyncoPalette.HostCobalt,
                checkedBorderColor = SyncoPalette.Ink,
                uncheckedThumbColor = SyncoPalette.Ink,
                uncheckedTrackColor = SyncoPalette.SurfaceSubtle,
                uncheckedBorderColor = SyncoPalette.Ink,
            ),
        )
    }
}

@Composable
private fun EqualizerWaveform(active: Boolean) {
    val heights = remember {
        floatArrayOf(
            0.28f, 0.55f, 0.40f, 0.82f, 0.65f, 1.0f, 0.72f, 0.48f,
            0.90f, 0.60f, 0.35f, 0.76f, 0.52f, 0.30f, 0.68f, 0.45f,
            0.85f, 0.58f, 0.34f, 0.48f, 0.28f, 0.52f, 0.36f, 0.24f,
        )
    }
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(26.dp),
    ) {
        val count = heights.size
        val gap = 4.dp.toPx()
        val barWidth = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2.dp.toPx())
        heights.forEachIndexed { index, ratio ->
            val barHeight = (size.height * ratio).coerceAtLeast(4.dp.toPx())
            val x = index * (barWidth + gap)
            val y = (size.height - barHeight) / 2f
            val color = when {
                !active -> SyncoPalette.Hairline
                index < count * 0.65f -> SyncoPalette.HostCobalt
                else -> SyncoPalette.Hairline
            }
            drawRoundRect(
                color = color,
                topLeft = Offset(x, y),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
            )
        }
    }
}
