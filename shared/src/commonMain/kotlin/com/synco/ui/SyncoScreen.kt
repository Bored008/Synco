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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.synco.protocol.SessionState
import kotlin.math.roundToInt

private const val MIN_OFFSET_MS = -500f
private const val MAX_OFFSET_MS = 500f
private const val NUDGE_STEP_MS = 50f

private enum class DashboardTab(val label: String) {
    HOME("HOME"),
    HOST("HOST"),
    JOIN("JOIN"),
}

@Composable
fun SyncoScreen(
    platformLabel: String,
    engineStatus: String,
    onStartHost: () -> Unit,
    onStartListener: () -> Unit,
    onEarbudOffsetChange: (Int) -> Unit = {},
    sessionState: SessionState = SessionState.Idle,
    roomLink: String? = null,
    discoveredRooms: List<String> = emptyList(),
    onSelectRoom: (String) -> Unit = {},
    onStopHost: () -> Unit = {},
    onStopListener: () -> Unit = {},
    hostIpText: String = "",
    onHostIpChange: (String) -> Unit = {},
    useEphemeralHotspot: Boolean = false,
    onUseEphemeralHotspotChange: (Boolean) -> Unit = {},
    ephemeralHotspotStatus: String? = null,
    hostQrContent: (@Composable () -> Unit)? = null,
    lastRoomLabel: String? = null,
    onRejoinLastRoom: () -> Unit = {},
    onScanQr: () -> Unit = {},
) {
    var earbudOffsetMs by remember { mutableFloatStateOf(0f) }
    var selectedTab by remember { mutableStateOf(DashboardTab.HOME) }
    var showManualInput by remember { mutableStateOf(false) }
    val scrollState = rememberScrollState()

    fun updateOffset(newValue: Float) {
        val clamped = newValue.coerceIn(MIN_OFFSET_MS, MAX_OFFSET_MS)
        earbudOffsetMs = clamped
        onEarbudOffsetChange(clamped.roundToInt())
    }

    val roundedOffset = earbudOffsetMs.roundToInt()
    val offsetLabel = if (roundedOffset > 0) "+$roundedOffset ms" else "$roundedOffset ms"
    val isHosting = sessionState.isHosting
    val isListenerActive = sessionState.isListenerActive
    val manualInputExpanded = selectedTab == DashboardTab.JOIN || showManualInput

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(SyncoPalette.Canvas),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            DashboardHeader(
                platformLabel = platformLabel,
                engineStatus = engineStatus,
                sessionState = sessionState,
            )

            if (selectedTab == DashboardTab.HOME || selectedTab == DashboardTab.HOST) {
                HostRoomCard(
                    isHosting = isHosting,
                    roomLink = roomLink,
                    useEphemeralHotspot = useEphemeralHotspot,
                    onUseEphemeralHotspotChange = onUseEphemeralHotspotChange,
                    ephemeralHotspotStatus = ephemeralHotspotStatus,
                    hostQrContent = hostQrContent,
                    onStartHost = onStartHost,
                    onStopHost = onStopHost,
                )
            }

            if (selectedTab == DashboardTab.HOME || selectedTab == DashboardTab.JOIN) {
                JoinRoomCard(
                    isListenerActive = isListenerActive,
                    discoveredRooms = discoveredRooms,
                    hostIpText = hostIpText,
                    onHostIpChange = onHostIpChange,
                    manualInputExpanded = manualInputExpanded,
                    showToggle = selectedTab != DashboardTab.JOIN,
                    onToggleManualInput = { showManualInput = !showManualInput },
                    onSelectRoom = onSelectRoom,
                    onStartListener = onStartListener,
                    onStopListener = onStopListener,
                    lastRoomLabel = lastRoomLabel,
                    onRejoinLastRoom = onRejoinLastRoom,
                    onScanQr = onScanQr,
                )
            }

            EarbudTrimCard(
                earbudOffsetMs = earbudOffsetMs,
                roundedOffset = roundedOffset,
                offsetLabel = offsetLabel,
                isActive = sessionState.isActive,
                onOffsetChange = ::updateOffset,
            )
        }

        FloatingPillNav(
            selectedTab = selectedTab,
            onSelectTab = { selectedTab = it },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 14.dp),
        )
    }
}

@Composable
private fun DashboardHeader(
    platformLabel: String,
    engineStatus: String,
    sessionState: SessionState,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SyncoLogo(
                    modifier = Modifier.size(34.dp),
                    tint = SyncoPalette.Ink,
                )
                Text(
                    text = "SYNCO",
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.Bold,
                    color = SyncoPalette.Ink,
                )
                StickerBadge(
                    text = "LOCAL",
                    backgroundColor = SyncoPalette.JoinMint,
                    rotationDegrees = -6f,
                )
            }

            StatusPill(
                label = sessionState.label,
                active = sessionState.isActive,
                modifier = Modifier
                    .padding(start = 8.dp)
                    .weight(1f, fill = false),
            )
        }

        Text(
            text = "$platformLabel | Audio: $engineStatus",
            style = MaterialTheme.typography.bodySmall,
            color = SyncoPalette.MutedInk,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HostRoomCard(
    isHosting: Boolean,
    roomLink: String?,
    useEphemeralHotspot: Boolean,
    onUseEphemeralHotspotChange: (Boolean) -> Unit,
    ephemeralHotspotStatus: String?,
    hostQrContent: (@Composable () -> Unit)?,
    onStartHost: () -> Unit,
    onStopHost: () -> Unit,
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
                    .background(SyncoPalette.HostCoral)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "BROADCAST",
                        style = MaterialTheme.typography.labelSmall,
                        color = SyncoPalette.Ink,
                    )
                    Text(
                        text = "HOST A ROOM",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = SyncoPalette.Ink,
                    )
                }
                StickerBadge(
                    text = if (isHosting) "LIVE" else "NO PASSCODE",
                    backgroundColor = SyncoPalette.StickerYellow,
                    rotationDegrees = 4f,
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
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (!isHosting) {
                    HostModeToggle(
                        useEphemeralHotspot = useEphemeralHotspot,
                        onSelect = onUseEphemeralHotspotChange,
                    )
                }

                Text(
                    text = if (useEphemeralHotspot) {
                        "Creates private temporary hotspot & QR; closes when room ends"
                    } else {
                        "One-tap join on same Wi-Fi/hotspot"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = SyncoPalette.MutedInk,
                )

                if (!ephemeralHotspotStatus.isNullOrBlank()) {
                    Surface(
                        shape = SyncoShapes.Pill,
                        color = SyncoPalette.StickerYellow,
                        border = SyncoPalette.InkBorder,
                    ) {
                        Text(
                            text = ephemeralHotspotStatus,
                            style = MaterialTheme.typography.labelSmall,
                            color = SyncoPalette.Ink,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }

                if (isHosting && hostQrContent != null) {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Surface(
                            shape = SyncoShapes.InnerTile,
                            color = SyncoPalette.PureWhite,
                            border = SyncoPalette.InkBorder,
                        ) {
                            Box(
                                modifier = Modifier.padding(12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                hostQrContent()
                            }
                        }
                    }
                }

                if (!roomLink.isNullOrBlank()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = SyncoShapes.InnerTile,
                        color = SyncoPalette.HostCobaltSoft,
                        border = SyncoPalette.InkBorder,
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = "ROOM LINK",
                                style = MaterialTheme.typography.labelSmall,
                                color = SyncoPalette.Ink,
                            )
                            Text(
                                text = roomLink,
                                style = SyncoMonoStyle,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                Button(
                    onClick = if (isHosting) onStopHost else onStartHost,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = SyncoShapes.Pill,
                    border = SyncoPalette.InkBorder,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isHosting) SyncoPalette.DangerRed else SyncoPalette.HostCobalt,
                        contentColor = SyncoPalette.PureWhite,
                    ),
                ) {
                    Text(
                        text = if (isHosting) "End Hosting" else "Host Room",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

@Composable
private fun HostModeToggle(
    useEphemeralHotspot: Boolean,
    onSelect: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(SyncoShapes.Pill)
            .background(SyncoPalette.SurfaceSubtle)
            .border(SyncoPalette.InkBorder, SyncoShapes.Pill)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        HostModePill(
            label = "Current Wi-Fi",
            selected = !useEphemeralHotspot,
            onClick = { onSelect(false) },
            modifier = Modifier.weight(1f),
        )
        HostModePill(
            label = "Temp Hotspot",
            selected = useEphemeralHotspot,
            onClick = { onSelect(true) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun HostModePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .height(36.dp)
            .clip(SyncoShapes.Pill)
            .background(if (selected) SyncoPalette.StickerYellow else Color.Transparent)
            .then(
                if (selected) {
                    Modifier.border(SyncoPalette.InkBorder, SyncoShapes.Pill)
                } else {
                    Modifier
                }
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = SyncoPalette.Ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun JoinRoomCard(
    isListenerActive: Boolean,
    discoveredRooms: List<String>,
    hostIpText: String,
    onHostIpChange: (String) -> Unit,
    manualInputExpanded: Boolean,
    showToggle: Boolean,
    onToggleManualInput: () -> Unit,
    onSelectRoom: (String) -> Unit,
    onStartListener: () -> Unit,
    onStopListener: () -> Unit,
    lastRoomLabel: String?,
    onRejoinLastRoom: () -> Unit,
    onScanQr: () -> Unit,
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
                    .background(SyncoPalette.JoinMint)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "LISTEN IN SYNC",
                        style = MaterialTheme.typography.labelSmall,
                        color = SyncoPalette.Ink,
                    )
                    Text(
                        text = "JOIN A ROOM",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = SyncoPalette.Ink,
                    )
                }
                StickerBadge(
                    text = "LOCAL WI-FI",
                    backgroundColor = SyncoPalette.JoinLavender,
                    rotationDegrees = -4f,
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
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Button(
                    onClick = onScanQr,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = SyncoShapes.Pill,
                    border = SyncoPalette.InkBorder,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SyncoPalette.HostCobalt,
                        contentColor = SyncoPalette.PureWhite,
                    ),
                ) {
                    Text(
                        text = "Scan Room QR",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }

                if (!isListenerActive && !lastRoomLabel.isNullOrBlank()) {
                    OutlinedButton(
                        onClick = onRejoinLastRoom,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = SyncoShapes.Pill,
                        border = SyncoPalette.InkBorder,
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = SyncoPalette.JoinLavender,
                            contentColor = SyncoPalette.Ink,
                        ),
                    ) {
                        Text(
                            text = "Rejoin: $lastRoomLabel",
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (discoveredRooms.isEmpty()) {
                            "NEARBY ROOMS"
                        } else {
                            "NEARBY ROOMS (${discoveredRooms.size})"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = SyncoPalette.Ink,
                    )

                    if (discoveredRooms.isEmpty()) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = SyncoShapes.InnerTile,
                            color = SyncoPalette.SurfaceSubtle,
                            border = SyncoPalette.InkDividerBorder,
                        ) {
                            Text(
                                text = "Scanning local Wi-Fi for active Synco rooms.",
                                style = MaterialTheme.typography.bodySmall,
                                color = SyncoPalette.MutedInk,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                            )
                        }
                    } else {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = SyncoShapes.InnerTile,
                            color = SyncoPalette.PureWhite,
                            border = SyncoPalette.InkBorder,
                        ) {
                            Column {
                                discoveredRooms.forEachIndexed { index, room ->
                                    if (index > 0) {
                                        HorizontalDivider(color = SyncoPalette.Hairline)
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { onSelectRoom(room) }
                                            .padding(horizontal = 12.dp, vertical = 12.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Row(
                                            modifier = Modifier.weight(1f),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(30.dp)
                                                    .clip(CircleShape)
                                                    .background(SyncoPalette.JoinLavender)
                                                    .border(SyncoPalette.InkBorder, CircleShape),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text(
                                                    text = "J",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = SyncoPalette.Ink,
                                                )
                                            }
                                            Text(
                                                text = room,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = SyncoPalette.Ink,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = "Join",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = SyncoPalette.HostCobalt,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (showToggle) {
                    TextButton(
                        onClick = onToggleManualInput,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = if (manualInputExpanded) {
                                "Hide host IP or synco:// link"
                            } else {
                                "Enter host IP or synco:// link"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = SyncoPalette.Ink,
                        )
                    }
                }

                if (manualInputExpanded) {
                    OutlinedTextField(
                        value = hostIpText,
                        onValueChange = onHostIpChange,
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = SyncoShapes.InnerTile,
                        textStyle = SyncoMonoStyle,
                        placeholder = {
                            Text(
                                text = "synco://host:port or 192.168.1.x",
                                style = MaterialTheme.typography.bodySmall,
                                color = SyncoPalette.MutedInk,
                            )
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = SyncoPalette.Ink,
                            unfocusedBorderColor = SyncoPalette.Ink,
                            focusedContainerColor = SyncoPalette.PureWhite,
                            unfocusedContainerColor = SyncoPalette.PureWhite,
                            cursorColor = SyncoPalette.HostCobalt,
                            focusedTextColor = SyncoPalette.Ink,
                            unfocusedTextColor = SyncoPalette.Ink,
                        ),
                    )
                }

                Button(
                    onClick = if (isListenerActive) onStopListener else onStartListener,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = SyncoShapes.Pill,
                    border = SyncoPalette.InkBorder,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isListenerActive) SyncoPalette.DangerRed else SyncoPalette.Ink,
                        contentColor = if (isListenerActive) SyncoPalette.PureWhite else SyncoPalette.Surface,
                    ),
                ) {
                    Text(
                        text = if (isListenerActive) "Leave Room" else "Join Room",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

@Composable
private fun EarbudTrimCard(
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
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    EqualizerAccent(active = isActive)
                    Text(
                        text = "Earbud Latency Trim",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = SyncoPalette.Ink,
                    )
                }
                Surface(
                    shape = SyncoShapes.Sticker,
                    color = SyncoPalette.StickerYellow,
                    border = SyncoPalette.InkBorder,
                ) {
                    Text(
                        text = offsetLabel,
                        style = SyncoMonoStyle,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }

            Slider(
                value = earbudOffsetMs,
                onValueChange = onOffsetChange,
                valueRange = MIN_OFFSET_MS..MAX_OFFSET_MS,
                modifier = Modifier.fillMaxWidth(),
                colors = SliderDefaults.colors(
                    thumbColor = SyncoPalette.Ink,
                    activeTrackColor = SyncoPalette.HostCobalt,
                    inactiveTrackColor = SyncoPalette.SurfaceSubtle,
                ),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "-500 ms",
                    style = MaterialTheme.typography.bodySmall,
                    color = SyncoPalette.MutedInk,
                )
                Text(
                    text = "0 ms",
                    style = MaterialTheme.typography.bodySmall,
                    color = SyncoPalette.MutedInk,
                )
                Text(
                    text = "+500 ms",
                    style = MaterialTheme.typography.bodySmall,
                    color = SyncoPalette.MutedInk,
                )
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
                        .height(48.dp),
                    shape = SyncoShapes.Pill,
                    border = SyncoPalette.InkBorder,
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = SyncoPalette.PureWhite,
                        contentColor = SyncoPalette.Ink,
                    ),
                ) {
                    Text(
                        text = "-50 ms",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                TextButton(
                    onClick = { onOffsetChange(0f) },
                    enabled = roundedOffset != 0,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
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
                        .height(48.dp),
                    shape = SyncoShapes.Pill,
                    border = SyncoPalette.InkBorder,
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = SyncoPalette.PureWhite,
                        contentColor = SyncoPalette.Ink,
                    ),
                ) {
                    Text(
                        text = "+50 ms",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }

            Text(
                text = "Cancel SBC/AAC/aptX/LDAC earbud delay differences per phone.",
                style = MaterialTheme.typography.bodySmall,
                color = SyncoPalette.MutedInk,
            )
        }
    }
}

@Composable
private fun EqualizerAccent(
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    val heights = remember { floatArrayOf(0.45f, 0.85f, 0.6f, 1f, 0.5f) }
    val activeColor = if (active) SyncoPalette.HostCobalt else SyncoPalette.MutedInk

    Canvas(
        modifier = modifier.size(width = 26.dp, height = 20.dp),
    ) {
        val barCount = heights.size
        val barWidth = 3.dp.toPx()
        val gap = (size.width - barCount * barWidth) / (barCount - 1)
        heights.forEachIndexed { index, ratio ->
            val barHeight = size.height * ratio
            val x = index * (barWidth + gap)
            val y = (size.height - barHeight) / 2f
            drawRoundRect(
                color = if (index % 2 == 0) activeColor else SyncoPalette.Ink,
                topLeft = Offset(x, y),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
            )
        }
    }
}

@Composable
private fun StickerBadge(
    text: String,
    backgroundColor: Color,
    rotationDegrees: Float,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.rotate(rotationDegrees),
        shape = SyncoShapes.Sticker,
        color = backgroundColor,
        border = SyncoPalette.InkBorder,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = SyncoPalette.Ink,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun StatusPill(
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    val containerColor = if (active) SyncoPalette.JoinMint else SyncoPalette.Surface
    val dotColor = if (active) SyncoPalette.HostCobalt else SyncoPalette.MutedInk

    Surface(
        modifier = modifier,
        shape = SyncoShapes.Pill,
        color = containerColor,
        border = SyncoPalette.InkBorder,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = SyncoPalette.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun FloatingPillNav(
    selectedTab: DashboardTab,
    onSelectTab: (DashboardTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(60.dp),
        shape = SyncoShapes.Pill,
        color = SyncoPalette.Surface,
        border = SyncoPalette.InkBorder,
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DashboardTab.entries.forEach { tab ->
                val selected = tab == selectedTab
                val chipColor = when {
                    !selected -> Color.Transparent
                    tab == DashboardTab.HOST -> SyncoPalette.HostCoral
                    tab == DashboardTab.JOIN -> SyncoPalette.JoinMint
                    else -> SyncoPalette.StickerYellow
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(percent = 50))
                        .background(chipColor)
                        .then(
                            if (selected) {
                                Modifier.border(SyncoPalette.InkBorder, SyncoShapes.Pill)
                            } else {
                                Modifier
                            }
                        )
                        .clickable { onSelectTab(tab) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = tab.label,
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp),
                        color = SyncoPalette.Ink,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
