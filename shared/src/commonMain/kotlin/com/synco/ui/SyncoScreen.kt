package com.synco.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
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
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.synco.protocol.LatencyTelemetry
import com.synco.protocol.RoomMember
import com.synco.protocol.SessionState
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

private const val MIN_OFFSET_MS = -500f
private const val MAX_OFFSET_MS = 500f
private const val NUDGE_STEP_MS = 50f

private data class AvatarPreset(
    val id: Int,
    val label: String,
    val background: Color,
    val content: Color,
)

private val AvatarPresets = listOf(
    AvatarPreset(0, "Coral", SyncoPalette.HostCoral, SyncoPalette.Ink),
    AvatarPreset(1, "Cobalt", SyncoPalette.HostCobalt, SyncoPalette.PureWhite),
    AvatarPreset(2, "Mint", SyncoPalette.JoinMint, SyncoPalette.Ink),
    AvatarPreset(3, "Lavender", SyncoPalette.JoinLavender, SyncoPalette.Ink),
    AvatarPreset(4, "Yellow", SyncoPalette.StickerYellow, SyncoPalette.Ink),
    AvatarPreset(5, "Pink", SyncoPalette.StickerPink, SyncoPalette.Ink),
    AvatarPreset(6, "Teal", Color(0xFF26A69A), SyncoPalette.PureWhite),
    AvatarPreset(7, "Slate", Color(0xFF455A64), SyncoPalette.PureWhite),
)

private enum class DashboardTab {
    HOME,
    HOST,
    TUNE,
    PROFILE,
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
    profileName: String = "Listener",
    profileAvatarId: Int = 0,
    onSaveProfile: (name: String, avatarId: Int) -> Unit = { _, _ -> },
    roomMembers: List<RoomMember> = emptyList(),
    latencyTelemetry: LatencyTelemetry = LatencyTelemetry(),
    joinedRoomLink: String? = null,
    exclusiveAudio: Boolean = true,
    onExclusiveAudioChange: (Boolean) -> Unit = {},
    pauseOnDisconnect: Boolean = true,
    onPauseOnDisconnectChange: (Boolean) -> Unit = {},
    pauseReason: String? = null,
    onResumeAudio: () -> Unit = {},
    isHostAdmin: Boolean = false,
    onSetDj: (memberId: String) -> Unit = {},
    onKickMember: (memberId: String) -> Unit = {},
    djInvited: Boolean = false,
    isDjSharing: Boolean = false,
    onAcceptDj: () -> Unit = {},
    onDeclineDj: () -> Unit = {},
    onStopDjSharing: () -> Unit = {},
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(SyncoPalette.Canvas),
    ) {
        PastelBackgroundBlobs(modifier = Modifier.fillMaxSize())

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 104.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            DashboardHeader(
                platformLabel = platformLabel,
                engineStatus = engineStatus,
                sessionState = sessionState,
                profileName = profileName,
                profileAvatarId = profileAvatarId,
                onAvatarClick = { selectedTab = DashboardTab.PROFILE },
            )

            when (selectedTab) {
                DashboardTab.HOME -> {
                    HostRoomCard(
                        isHosting = isHosting,
                        roomLink = roomLink,
                        useEphemeralHotspot = useEphemeralHotspot,
                        onUseEphemeralHotspotChange = onUseEphemeralHotspotChange,
                        ephemeralHotspotStatus = ephemeralHotspotStatus,
                        hostQrContent = hostQrContent,
                        roomMembers = roomMembers,
                        isHostAdmin = isHostAdmin,
                        onSetDj = onSetDj,
                        onKickMember = onKickMember,
                        onStartHost = onStartHost,
                        onStopHost = onStopHost,
                    )
                    JoinRoomCard(
                        isListenerActive = isListenerActive,
                        joinedRoomLink = joinedRoomLink,
                        discoveredRooms = discoveredRooms,
                        hostIpText = hostIpText,
                        onHostIpChange = onHostIpChange,
                        manualInputExpanded = showManualInput,
                        onToggleManualInput = { showManualInput = !showManualInput },
                        onSelectRoom = onSelectRoom,
                        onStartListener = onStartListener,
                        onStopListener = onStopListener,
                        lastRoomLabel = lastRoomLabel,
                        onRejoinLastRoom = onRejoinLastRoom,
                        onScanQr = onScanQr,
                        roomMembers = roomMembers,
                        djInvited = djInvited,
                        isDjSharing = isDjSharing,
                        onAcceptDj = onAcceptDj,
                        onDeclineDj = onDeclineDj,
                        onStopDjSharing = onStopDjSharing,
                    )
                }

                DashboardTab.HOST -> {
                    HostRoomCard(
                        isHosting = isHosting,
                        roomLink = roomLink,
                        useEphemeralHotspot = useEphemeralHotspot,
                        onUseEphemeralHotspotChange = onUseEphemeralHotspotChange,
                        ephemeralHotspotStatus = ephemeralHotspotStatus,
                        hostQrContent = hostQrContent,
                        roomMembers = roomMembers,
                        isHostAdmin = isHostAdmin,
                        onSetDj = onSetDj,
                        onKickMember = onKickMember,
                        onStartHost = onStartHost,
                        onStopHost = onStopHost,
                    )
                    NowSyncingCard(
                        active = sessionState.isActive,
                        statusLabel = sessionState.label,
                        offsetLabel = offsetLabel,
                    )
                }

                DashboardTab.TUNE -> {
                    NowSyncingCard(
                        active = sessionState.isActive,
                        statusLabel = sessionState.label,
                        offsetLabel = offsetLabel,
                    )
                    LatencyGraphCard(
                        telemetry = latencyTelemetry,
                        isHosting = sessionState.isHosting,
                    )
                    EarbudTrimCard(
                        earbudOffsetMs = earbudOffsetMs,
                        roundedOffset = roundedOffset,
                        offsetLabel = offsetLabel,
                        isActive = sessionState.isActive,
                        onOffsetChange = ::updateOffset,
                    )
                    PlaybackControlsCard(
                        exclusiveAudio = exclusiveAudio,
                        onExclusiveAudioChange = onExclusiveAudioChange,
                        pauseOnDisconnect = pauseOnDisconnect,
                        onPauseOnDisconnectChange = onPauseOnDisconnectChange,
                        pauseReason = pauseReason,
                        onResumeAudio = onResumeAudio,
                    )
                }

                DashboardTab.PROFILE -> {
                    ProfileEditorCard(
                        profileName = profileName,
                        profileAvatarId = profileAvatarId,
                        onSaveProfile = onSaveProfile,
                    )
                }
            }
        }

        FloatingPillNav(
            selectedTab = selectedTab,
            onSelectTab = { selectedTab = it },
            onScanQr = onScanQr,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 18.dp, vertical = 14.dp),
        )
    }
}

@Composable
private fun PastelBackgroundBlobs(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        drawCircle(
            color = SyncoPalette.HostCoral.copy(alpha = 0.22f),
            radius = size.width * 0.34f,
            center = Offset(size.width * 0.96f, size.height * 0.04f),
        )
        drawCircle(
            color = SyncoPalette.JoinLavender.copy(alpha = 0.28f),
            radius = size.width * 0.30f,
            center = Offset(size.width * 1.02f, size.height * 0.42f),
        )
        drawCircle(
            color = SyncoPalette.JoinMint.copy(alpha = 0.30f),
            radius = size.width * 0.32f,
            center = Offset(size.width * 0.04f, size.height * 0.88f),
        )
    }
}

@Composable
private fun DashboardHeader(
    platformLabel: String,
    engineStatus: String,
    sessionState: SessionState,
    profileName: String,
    profileAvatarId: Int,
    onAvatarClick: () -> Unit,
) {
    val stickerText = when {
        sessionState.isHosting -> "LIVE"
        sessionState.isListenerActive -> "LOCAL"
        else -> "BETA"
    }
    val stickerBg = when {
        sessionState.isHosting -> SyncoPalette.HostCoral
        sessionState.isListenerActive -> SyncoPalette.JoinMint
        else -> SyncoPalette.Ink
    }
    val stickerInk = if (sessionState.isActive) SyncoPalette.Ink else SyncoPalette.PureWhite

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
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
                    modifier = Modifier.size(32.dp),
                    tint = SyncoPalette.Ink,
                )
                Text(
                    text = "SYNCO",
                    style = MaterialTheme.typography.displaySmall.copy(fontSize = 26.sp),
                    fontWeight = FontWeight.Bold,
                    color = SyncoPalette.Ink,
                )
                StickerBadge(
                    text = stickerText,
                    backgroundColor = stickerBg,
                    contentColor = stickerInk,
                    rotationDegrees = -5f,
                )
            }

            UserAvatarCircle(
                name = profileName,
                avatarId = profileAvatarId,
                size = 38.dp,
                modifier = Modifier.clickable(onClick = onAvatarClick),
            )
        }

        Text(
            text = "$platformLabel | $engineStatus",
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
    roomMembers: List<RoomMember>,
    isHostAdmin: Boolean = false,
    onSetDj: (memberId: String) -> Unit = {},
    onKickMember: (memberId: String) -> Unit = {},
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CardIconBadge {
                        BroadcastIcon(
                            color = SyncoPalette.Ink,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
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
                }
                StickerBadge(
                    text = if (isHosting) "LIVE" else "PRIVATE",
                    backgroundColor = SyncoPalette.StickerYellow,
                    contentColor = SyncoPalette.Ink,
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
                    RoomLinkChip(link = roomLink)
                }

                if (isHosting) {
                    RoomMembersBox(
                        members = roomMembers,
                        isHostAdmin = isHostAdmin,
                        onSetDj = onSetDj,
                        onKickMember = onKickMember,
                    )
                }

                Button(
                    onClick = if (isHosting) onStopHost else onStartHost,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = SyncoShapes.Pill,
                    border = SyncoPalette.InkBorder,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isHosting) SyncoPalette.HostCoral else SyncoPalette.HostCobalt,
                        contentColor = if (isHosting) SyncoPalette.Ink else SyncoPalette.PureWhite,
                    ),
                ) {
                    Text(
                        text = if (isHosting) "END ROOM" else "START HOSTING",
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
            .height(34.dp)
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
        )
    }
}

@Composable
private fun JoinRoomCard(
    isListenerActive: Boolean,
    joinedRoomLink: String?,
    discoveredRooms: List<String>,
    hostIpText: String,
    onHostIpChange: (String) -> Unit,
    manualInputExpanded: Boolean,
    onToggleManualInput: () -> Unit,
    onSelectRoom: (String) -> Unit,
    onStartListener: () -> Unit,
    onStopListener: () -> Unit,
    lastRoomLabel: String?,
    onRejoinLastRoom: () -> Unit,
    onScanQr: () -> Unit,
    roomMembers: List<RoomMember>,
    djInvited: Boolean = false,
    isDjSharing: Boolean = false,
    onAcceptDj: () -> Unit = {},
    onDeclineDj: () -> Unit = {},
    onStopDjSharing: () -> Unit = {},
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CardIconBadge {
                        HeadphonesIcon(
                            color = SyncoPalette.Ink,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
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
                }
                StickerBadge(
                    text = if (isListenerActive) "JOINED" else "NEW",
                    backgroundColor = SyncoPalette.JoinLavender,
                    contentColor = SyncoPalette.Ink,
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
                        containerColor = SyncoPalette.Ink,
                        contentColor = SyncoPalette.PureWhite,
                    ),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        QrScanIcon(
                            color = SyncoPalette.PureWhite,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "SCAN ROOM QR",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }

                if (!isListenerActive && !lastRoomLabel.isNullOrBlank()) {
                    OutlinedButton(
                        onClick = onRejoinLastRoom,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp),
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

                if (!joinedRoomLink.isNullOrBlank()) {
                    RoomLinkChip(link = joinedRoomLink)
                }

                if (isListenerActive) {
                    if (djInvited) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = SyncoShapes.InnerTile,
                            color = SyncoPalette.StickerYellow,
                            border = SyncoPalette.InkBorder,
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = "You have the aux",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = SyncoPalette.Ink,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Button(
                                        onClick = onAcceptDj,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(40.dp),
                                        shape = SyncoShapes.Pill,
                                        border = SyncoPalette.InkBorder,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = SyncoPalette.HostCobalt,
                                            contentColor = SyncoPalette.PureWhite,
                                        ),
                                    ) {
                                        Text(
                                            text = "Share Audio",
                                            style = MaterialTheme.typography.labelLarge,
                                            maxLines = 1,
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = onDeclineDj,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(40.dp),
                                        shape = SyncoShapes.Pill,
                                        border = SyncoPalette.InkBorder,
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            containerColor = SyncoPalette.PureWhite,
                                            contentColor = SyncoPalette.Ink,
                                        ),
                                    ) {
                                        Text(
                                            text = "Decline",
                                            style = MaterialTheme.typography.labelLarge,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (isDjSharing) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = SyncoShapes.Pill,
                            color = SyncoPalette.JoinMint,
                            border = SyncoPalette.InkBorder,
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 14.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Sharing your audio as DJ",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = FontWeight.Bold,
                                    ),
                                    color = SyncoPalette.Ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Button(
                                    onClick = onStopDjSharing,
                                    shape = SyncoShapes.Pill,
                                    border = SyncoPalette.InkBorder,
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = SyncoPalette.HostCoral,
                                        contentColor = SyncoPalette.Ink,
                                    ),
                                    modifier = Modifier.height(32.dp),
                                ) {
                                    Text(
                                        text = "Stop",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontWeight = FontWeight.Bold,
                                        ),
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }

                    RoomMembersBox(members = roomMembers)
                    Button(
                        onClick = onStopListener,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp),
                        shape = SyncoShapes.Pill,
                        border = SyncoPalette.InkBorder,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SyncoPalette.HostCoral,
                            contentColor = SyncoPalette.Ink,
                        ),
                    ) {
                        Text(
                            text = "LEAVE ROOM",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "NEARBY ROOMS",
                            style = MaterialTheme.typography.labelSmall,
                            color = SyncoPalette.Ink,
                        )
                        Text(
                            text = "${discoveredRooms.size} found",
                            style = MaterialTheme.typography.labelSmall,
                            color = SyncoPalette.MutedInk,
                        )
                    }

                    if (discoveredRooms.isEmpty()) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = SyncoShapes.InnerTile,
                            color = SyncoPalette.SurfaceSubtle,
                            border = SyncoPalette.InkDividerBorder,
                        ) {
                            Text(
                                text = "No rooms found nearby",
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
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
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
                                                    .size(32.dp)
                                                    .clip(CircleShape)
                                                    .background(SyncoPalette.JoinLavender)
                                                    .border(SyncoPalette.InkBorder, CircleShape),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                PlayIcon(
                                                    color = SyncoPalette.Ink,
                                                    modifier = Modifier.size(12.dp),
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
                                        Surface(
                                            shape = SyncoShapes.Pill,
                                            color = SyncoPalette.HostCobalt,
                                            border = SyncoPalette.InkBorder,
                                        ) {
                                            Text(
                                                text = "JOIN",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = SyncoPalette.PureWhite,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                OutlinedButton(
                    onClick = onToggleManualInput,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp),
                    shape = SyncoShapes.Pill,
                    border = SyncoPalette.InkDividerBorder,
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = SyncoPalette.PureWhite,
                        contentColor = SyncoPalette.Ink,
                    ),
                ) {
                    Text(
                        text = if (manualInputExpanded) "Hide link" else "Paste link",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }

                if (manualInputExpanded) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = hostIpText,
                            onValueChange = onHostIpChange,
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            shape = SyncoShapes.InnerTile,
                            textStyle = SyncoMonoStyle,
                            placeholder = {
                                Text(
                                    text = "synco://host:port",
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
                        Button(
                            onClick = onStartListener,
                            modifier = Modifier.height(52.dp),
                            shape = SyncoShapes.Pill,
                            border = SyncoPalette.InkBorder,
                            contentPadding = PaddingValues(horizontal = 18.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SyncoPalette.HostCobalt,
                                contentColor = SyncoPalette.PureWhite,
                            ),
                        ) {
                            Text(
                                text = "GO",
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun RoomMembersBox(
    members: List<RoomMember>,
    isHostAdmin: Boolean = false,
    onSetDj: (memberId: String) -> Unit = {},
    onKickMember: (memberId: String) -> Unit = {},
) {
    val haptics = LocalHapticFeedback.current
    var selectedMember by remember { mutableStateOf<RoomMember?>(null) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = SyncoShapes.InnerTile,
        color = SyncoPalette.SurfaceSubtle,
        border = SyncoPalette.InkBorder,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "MEMBERS",
                    style = MaterialTheme.typography.labelSmall,
                    color = SyncoPalette.Ink,
                )
                Surface(
                    shape = SyncoShapes.Pill,
                    color = SyncoPalette.PureWhite,
                    border = SyncoPalette.InkDividerBorder,
                ) {
                    Text(
                        text = "${members.size} in room",
                        style = MaterialTheme.typography.labelSmall,
                        color = SyncoPalette.Ink,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                    )
                }
            }

            if (isHostAdmin) {
                Text(
                    text = "Hold an avatar to change DJ or remove",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                    color = SyncoPalette.MutedInk,
                )
            }

            if (members.isEmpty()) {
                Text(
                    text = "No members yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SyncoPalette.MutedInk,
                )
            } else {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    members.forEach { member ->
                        val itemModifier = if (isHostAdmin) {
                            Modifier
                                .width(64.dp)
                                .combinedClickable(
                                    onClick = {},
                                    onLongClick = {
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        selectedMember = member
                                    },
                                )
                        } else {
                            Modifier.width(64.dp)
                        }
                        Column(
                            modifier = itemModifier,
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Box(
                                modifier = Modifier.size(56.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                UserAvatarCircle(
                                    name = member.name,
                                    avatarId = member.avatarId,
                                    size = 48.dp,
                                )
                                if (member.isDj) {
                                    DjMusicNoteBadge(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .offset(x = 2.dp, y = (-2).dp),
                                    )
                                }
                                if (member.isHost) {
                                    Surface(
                                        modifier = Modifier.align(Alignment.BottomCenter),
                                        shape = SyncoShapes.Sticker,
                                        color = SyncoPalette.StickerYellow,
                                        border = SyncoPalette.InkDividerBorder,
                                    ) {
                                        Text(
                                            text = "HOST",
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontSize = 8.sp,
                                                lineHeight = 9.sp,
                                            ),
                                            color = SyncoPalette.Ink,
                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                        )
                                    }
                                }
                            }
                            Text(
                                text = member.name.ifBlank { "Listener" },
                                style = MaterialTheme.typography.bodySmall,
                                color = SyncoPalette.Ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
    }

    selectedMember?.let { member ->
        MemberRoleDialog(
            member = member,
            onDismiss = { selectedMember = null },
            onMakeDj = {
                selectedMember = null
                onSetDj(member.id)
            },
            onTakeBackAux = {
                selectedMember = null
                onSetDj("host")
            },
            onRemoveMember = {
                selectedMember = null
                onKickMember(member.id)
            },
        )
    }
}

@Composable
private fun DjMusicNoteBadge(
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(Color(0xFFFAF03E))
            .border(BorderStroke(1.5.dp, Color(0xFF1B1F27)), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(size * 0.62f)) {
            val w = this.size.width
            val h = this.size.height
            val ink = Color(0xFF1B1F27)
            // Note head (tilted oval approximation)
            drawOval(
                color = ink,
                topLeft = Offset(w * 0.14f, h * 0.56f),
                size = Size(w * 0.42f, h * 0.30f),
            )
            // Stem
            val stemX = w * 0.53f
            drawLine(
                color = ink,
                start = Offset(stemX, h * 0.70f),
                end = Offset(stemX, h * 0.14f),
                strokeWidth = 1.6.dp.toPx(),
                cap = StrokeCap.Round,
            )
            // Eighth-note flag
            val flag = Path().apply {
                moveTo(stemX, h * 0.14f)
                quadraticTo(w * 0.90f, h * 0.24f, w * 0.80f, h * 0.48f)
            }
            drawPath(
                path = flag,
                color = ink,
                style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
}

@Composable
private fun MemberRoleDialog(
    member: RoomMember,
    onDismiss: () -> Unit,
    onMakeDj: () -> Unit,
    onTakeBackAux: () -> Unit,
    onRemoveMember: () -> Unit,
) {
    val roleLabel = when {
        member.isHost && member.isDj -> "Host & DJ"
        member.isHost -> "Host"
        member.isDj -> "DJ"
        else -> "Listener"
    }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = Color(0xFFFCFBF7),
            border = BorderStroke(1.5.dp, Color(0xFF1B1F27)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(modifier = Modifier.size(60.dp), contentAlignment = Alignment.Center) {
                    UserAvatarCircle(
                        name = member.name,
                        avatarId = member.avatarId,
                        size = 54.dp,
                    )
                    if (member.isDj) {
                        DjMusicNoteBadge(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = 2.dp, y = (-2).dp),
                        )
                    }
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = member.name.ifBlank { "Listener" },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = SyncoPalette.Ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Surface(
                        shape = SyncoShapes.Pill,
                        color = if (member.isDj) Color(0xFFFAF03E) else SyncoPalette.SurfaceSubtle,
                        border = SyncoPalette.InkDividerBorder,
                    ) {
                        Text(
                            text = roleLabel,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                            ),
                            color = SyncoPalette.Ink,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                        )
                    }
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!member.isDj) {
                        Button(
                            onClick = onMakeDj,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp),
                            shape = SyncoShapes.Pill,
                            border = SyncoPalette.InkBorder,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF2D55D6),
                                contentColor = Color.White,
                            ),
                        ) {
                            Text(
                                text = "Make DJ (Pass the Aux)",
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                            )
                        }
                    }

                    if (member.isDj && !member.isHost) {
                        Button(
                            onClick = onTakeBackAux,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp),
                            shape = SyncoShapes.Pill,
                            border = SyncoPalette.InkBorder,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF2D55D6),
                                contentColor = Color.White,
                            ),
                        ) {
                            Text(
                                text = "Take Back Aux",
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                            )
                        }
                    }

                    if (!member.isHost) {
                        Button(
                            onClick = onRemoveMember,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp),
                            shape = SyncoShapes.Pill,
                            border = SyncoPalette.InkBorder,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFFF715B),
                                contentColor = Color(0xFF1B1F27),
                            ),
                        ) {
                            Text(
                                text = "Remove from Room",
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                            )
                        }
                    }

                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(40.dp),
                        shape = SyncoShapes.Pill,
                    ) {
                        Text(
                            text = "Close",
                            style = MaterialTheme.typography.labelLarge,
                            color = SyncoPalette.MutedInk,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NowSyncingCard(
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
private fun RoomLinkChip(link: String) {
    val clipboard = LocalClipboardManager.current
    var copied by remember(link) { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = SyncoShapes.Pill,
        color = SyncoPalette.HostCobaltSoft,
        border = SyncoPalette.InkBorder,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = link,
                style = SyncoMonoStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Surface(
                shape = SyncoShapes.Pill,
                color = if (copied) Color(0xFFA6EAD9) else SyncoPalette.PureWhite,
                border = SyncoPalette.InkBorder,
                modifier = Modifier
                    .clip(SyncoShapes.Pill)
                    .clickable {
                        clipboard.setText(AnnotatedString(link))
                        copied = true
                    },
            ) {
                Text(
                    text = if (copied) "Copied" else "Copy",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = SyncoPalette.Ink,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun LatencyGraphCard(
    telemetry: LatencyTelemetry,
    isHosting: Boolean = false,
) {
    val samples = telemetry.samplesMs
    val cardBorder = BorderStroke(1.5.dp, Color(0xFF1B1F27))
    val cobalt = Color(0xFF2D55D6)
    val ink = Color(0xFF1B1F27)
    val mint = Color(0xFFA6EAD9)
    val idealLineColor = Color(0xFF1E9E7A)
    val yellow = Color(0xFFFAF03E)
    val coral = Color(0xFFFF715B)
    val cream = Color(0xFFF6F3EA)
    val quality = telemetry.qualityLabel
    val qualityColor = when (quality) {
        "Smooth" -> mint
        "Good" -> yellow
        "Unstable" -> coral
        else -> cream
    }
    val currentText = if (samples.isEmpty()) "--" else "${formatOneDecimal(telemetry.currentMs)} ms"
    val minText = if (samples.isEmpty()) "--" else "${formatOneDecimal(telemetry.minMs)} ms"
    val avgText = if (samples.isEmpty()) "--" else "${formatOneDecimal(telemetry.avgMs)} ms"
    val maxText = if (samples.isEmpty()) "--" else "${formatOneDecimal(telemetry.maxMs)} ms"
    val jitterText = if (samples.size < 2) "--" else "±${formatOneDecimal(telemetry.jitterMs)} ms"
    val driftText = "${formatSignedOneDecimal(telemetry.driftUsPerSec)} ppm"
    val rawMax = samples.maxOrNull() ?: 0f
    val yMaxInt = if (samples.isEmpty()) 40 else ((rawMax * 1.2f).coerceAtLeast(26f).roundToInt() + 1) / 2 * 2
    val yMax = yMaxInt.toFloat()
    val yMidInt = yMaxInt / 2
    val idealTargetMs = 20f
    val showIdealLine = idealTargetMs in 0f..yMax
    val idealFractionFromTop = (1f - (idealTargetMs / yMax)).coerceIn(0f, 1f)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = Color(0xFFFCFBF7),
        border = cardBorder,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = if (isHosting) "DJ PACKET JITTER" else "LATENCY GRAPH",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = ink,
                        )
                        Surface(
                            shape = SyncoShapes.Pill,
                            color = qualityColor,
                            border = SyncoPalette.InkDividerBorder,
                        ) {
                            Text(
                                text = quality,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = ink,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                    Surface(
                        shape = SyncoShapes.Pill,
                        color = SyncoPalette.HostCobaltSoft,
                        border = SyncoPalette.InkDividerBorder,
                    ) {
                        Text(
                            text = currentText,
                            style = SyncoMonoStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                            color = ink,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
                Text(
                    text = if (isHosting) {
                        "Arrival variation of the DJ's audio packets (not total lip-sync delay). Lower and flatter is better."
                    } else {
                        "Network round-trip delay between host and this phone (not total speaker delay)."
                    },
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, lineHeight = 14.sp),
                    color = SyncoPalette.MutedInk,
                )
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = SyncoShapes.InnerTile,
                color = SyncoPalette.PureWhite,
                border = SyncoPalette.InkDividerBorder,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .padding(start = 8.dp, end = 10.dp, top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier
                            .width(34.dp)
                            .fillMaxHeight()
                            .padding(end = 4.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                        horizontalAlignment = Alignment.End,
                    ) {
                        Text(
                            text = "$yMaxInt",
                            style = SyncoMonoStyle.copy(fontSize = 9.sp),
                            color = SyncoPalette.MutedInk,
                            maxLines = 1,
                        )
                        Text(
                            text = "$yMidInt",
                            style = SyncoMonoStyle.copy(fontSize = 9.sp),
                            color = SyncoPalette.MutedInk,
                            maxLines = 1,
                        )
                        Text(
                            text = "0 ms",
                            style = SyncoMonoStyle.copy(fontSize = 9.sp),
                            color = SyncoPalette.MutedInk,
                            maxLines = 1,
                        )
                    }

                    BoxWithConstraints(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    ) {
                        val plotHeight = maxHeight
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val w = size.width
                            val h = size.height
                            val dashEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
                            val gridColor = ink.copy(alpha = 0.14f)
                            listOf(0f, 0.5f, 1f).forEach { frac ->
                                val gy = h * frac
                                drawLine(
                                    color = gridColor,
                                    start = Offset(0f, gy),
                                    end = Offset(w, gy),
                                    strokeWidth = 1.dp.toPx(),
                                    pathEffect = dashEffect,
                                )
                            }

                            if (showIdealLine) {
                                val idealY = h * idealFractionFromTop
                                drawLine(
                                    color = idealLineColor.copy(alpha = 0.65f),
                                    start = Offset(0f, idealY),
                                    end = Offset(w, idealY),
                                    strokeWidth = 1.25.dp.toPx(),
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f),
                                )
                            }

                            if (samples.isEmpty()) {
                                val baselineY = h * 0.5f
                                drawLine(
                                    color = cobalt.copy(alpha = 0.30f),
                                    start = Offset(0f, baselineY),
                                    end = Offset(w, baselineY),
                                    strokeWidth = 2.dp.toPx(),
                                    cap = StrokeCap.Round,
                                )
                                return@Canvas
                            }

                            val points = if (samples.size == 1) {
                                val y = h - (samples[0] / yMax).coerceIn(0f, 1f) * h
                                listOf(Offset(0f, y), Offset(w, y))
                            } else {
                                val stepX = w / (samples.size - 1).toFloat()
                                samples.mapIndexed { idx, value ->
                                    val norm = (value / yMax).coerceIn(0f, 1f)
                                    Offset(idx * stepX, h - norm * h)
                                }
                            }

                            val linePath = Path().apply {
                                moveTo(points.first().x, points.first().y)
                                for (i in 1 until points.size) {
                                    lineTo(points[i].x, points[i].y)
                                }
                            }
                            val fillPath = Path().apply {
                                addPath(linePath)
                                lineTo(points.last().x, h)
                                lineTo(points.first().x, h)
                                close()
                            }

                            drawPath(
                                path = fillPath,
                                brush = Brush.verticalGradient(
                                    colors = listOf(
                                        cobalt.copy(alpha = 0.24f),
                                        cobalt.copy(alpha = 0.02f),
                                    ),
                                    startY = 0f,
                                    endY = h,
                                ),
                            )
                            drawPath(
                                path = linePath,
                                color = cobalt,
                                style = Stroke(
                                    width = 2.5.dp.toPx(),
                                    cap = StrokeCap.Round,
                                    join = StrokeJoin.Round,
                                ),
                            )
                            val last = points.last()
                            drawCircle(
                                color = cobalt.copy(alpha = 0.20f),
                                radius = 7.5.dp.toPx(),
                                center = last,
                            )
                            drawCircle(
                                color = SyncoPalette.PureWhite,
                                radius = 5.dp.toPx(),
                                center = last,
                            )
                            drawCircle(
                                color = cobalt,
                                radius = 3.2.dp.toPx(),
                                center = last,
                            )
                        }

                        if (showIdealLine) {
                            val labelOffsetY = (plotHeight * idealFractionFromTop - 13.dp)
                                .coerceIn(0.dp, (plotHeight - 14.dp).coerceAtLeast(0.dp))
                            Text(
                                text = "Ideal",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 8.sp,
                                    lineHeight = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = idealLineColor,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(y = labelOffsetY)
                                    .background(
                                        color = SyncoPalette.PureWhite.copy(alpha = 0.85f),
                                        shape = RoundedCornerShape(4.dp),
                                    )
                                    .padding(horizontal = 3.dp, vertical = 1.dp),
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 42.dp, end = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Older",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                    color = SyncoPalette.MutedInk,
                )
                Text(
                    text = "${samples.size} samples",
                    style = SyncoMonoStyle.copy(fontSize = 9.sp),
                    color = SyncoPalette.MutedInk,
                )
                Text(
                    text = "Now",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                    color = SyncoPalette.MutedInk,
                )
            }

            HorizontalDivider(color = SyncoPalette.Hairline)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LatencyStat(label = "Min", value = minText)
                LatencyStatDivider()
                LatencyStat(label = "Avg", value = avgText)
                LatencyStatDivider()
                LatencyStat(label = "Max", value = maxText)
                LatencyStatDivider()
                LatencyStat(label = "Jitter", value = jitterText)
            }

            if (telemetry.isLocked) {
                HorizontalDivider(color = SyncoPalette.Hairline)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Sync drift",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = SyncoPalette.MutedInk,
                    )
                    Text(
                        text = driftText,
                        style = SyncoMonoStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                        color = ink,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun LatencyStatDivider() {
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(22.dp)
            .background(SyncoPalette.Hairline),
    )
}

@Composable
private fun LatencyStat(label: String, value: String) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            color = SyncoPalette.MutedInk,
        )
        Text(
            text = value,
            style = SyncoMonoStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
            color = SyncoPalette.Ink,
            maxLines = 1,
        )
    }
}

private fun formatOneDecimal(value: Float): String {
    val scaled = (value * 10f).roundToInt()
    val sign = if (scaled < 0) "-" else ""
    val absScaled = abs(scaled)
    return "$sign${absScaled / 10}.${absScaled % 10}"
}

private fun formatSignedOneDecimal(value: Double): String {
    val scaled = (value * 10.0).roundToInt()
    val sign = when {
        scaled > 0 -> "+"
        scaled < 0 -> "-"
        else -> ""
    }
    val absScaled = abs(scaled)
    return "$sign${absScaled / 10}.${absScaled % 10}"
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
private fun PlaybackControlsCard(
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProfileEditorCard(
    profileName: String,
    profileAvatarId: Int,
    onSaveProfile: (name: String, avatarId: Int) -> Unit,
) {
    var draftName by remember(profileName) { mutableStateOf(profileName) }
    var draftAvatarId by remember(profileAvatarId) { mutableIntStateOf(profileAvatarId) }
    var savedIndicator by remember { mutableStateOf(false) }

    LaunchedEffect(draftName, draftAvatarId) {
        if (savedIndicator && (draftName != profileName || draftAvatarId != profileAvatarId)) {
            savedIndicator = false
        }
    }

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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CardIconBadge {
                        ProfileIcon(
                            color = SyncoPalette.Ink,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            text = "IDENTITY",
                            style = MaterialTheme.typography.labelSmall,
                            color = SyncoPalette.Ink,
                        )
                        Text(
                            text = "YOUR PROFILE",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = SyncoPalette.Ink,
                        )
                    }
                }
                if (savedIndicator) {
                    StickerBadge(
                        text = "SAVED",
                        backgroundColor = SyncoPalette.StickerYellow,
                        contentColor = SyncoPalette.Ink,
                        rotationDegrees = 4f,
                    )
                }
            }

            HorizontalDivider(
                thickness = SyncoPalette.DividerWidth,
                color = SyncoPalette.Border,
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                UserAvatarCircle(
                    name = draftName.ifBlank { "Listener" },
                    avatarId = draftAvatarId,
                    size = 72.dp,
                )

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "NAME",
                        style = MaterialTheme.typography.labelSmall,
                        color = SyncoPalette.Ink,
                    )
                    OutlinedTextField(
                        value = draftName,
                        onValueChange = { draftName = it.take(28) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = SyncoShapes.InnerTile,
                        placeholder = {
                            Text(
                                text = "Your name",
                                style = MaterialTheme.typography.bodyMedium,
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

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "AVATAR",
                        style = MaterialTheme.typography.labelSmall,
                        color = SyncoPalette.Ink,
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        AvatarPresets.forEach { preset ->
                            val selected = preset.id == draftAvatarId
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(if (selected) SyncoPalette.PureWhite else Color.Transparent)
                                    .then(
                                        if (selected) {
                                            Modifier.border(2.dp, SyncoPalette.Ink, CircleShape)
                                        } else {
                                            Modifier
                                        }
                                    )
                                    .padding(if (selected) 3.dp else 0.dp)
                                    .clickable { draftAvatarId = preset.id },
                                contentAlignment = Alignment.Center,
                            ) {
                                UserAvatarCircle(
                                    name = draftName.ifBlank { "Listener" },
                                    avatarId = preset.id,
                                    size = if (selected) 38.dp else 44.dp,
                                )
                            }
                        }
                    }
                }

                Button(
                    onClick = {
                        val cleaned = draftName.trim().ifBlank { "Listener" }
                        draftName = cleaned
                        onSaveProfile(cleaned, draftAvatarId)
                        savedIndicator = true
                    },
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
                        text = "Save",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

@Composable
private fun UserAvatarCircle(
    name: String,
    avatarId: Int,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val preset = AvatarPresets.firstOrNull { it.id == avatarId }
        ?: AvatarPresets[avatarId.mod(AvatarPresets.size).let { if (it < 0) it + AvatarPresets.size else it }]
    val initials = remember(name) { computeInitials(name) }
    val fontSize = (size.value * 0.36f).sp

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(preset.background)
            .border(SyncoPalette.InkBorder, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initials,
            style = MaterialTheme.typography.labelLarge.copy(
                fontSize = fontSize,
                fontWeight = FontWeight.Bold,
            ),
            color = preset.content,
            maxLines = 1,
        )
    }
}

private fun computeInitials(rawName: String): String {
    val parts = rawName.trim()
        .split(Regex("\\s+"))
        .filter { it.isNotEmpty() }
    return when {
        parts.isEmpty() -> "SY"
        parts.size == 1 -> parts[0].take(2).uppercase()
        else -> "${parts[0].first()}${parts[1].first()}".uppercase()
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

@Composable
private fun CardIconBadge(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(SyncoPalette.Surface)
            .border(SyncoPalette.InkBorder, RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun StickerBadge(
    text: String,
    backgroundColor: Color,
    contentColor: Color,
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
            color = contentColor,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun FloatingPillNav(
    selectedTab: DashboardTab,
    onSelectTab: (DashboardTab) -> Unit,
    onScanQr: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(74.dp),
        shape = SyncoShapes.Pill,
        color = SyncoPalette.Surface,
        border = SyncoPalette.InkBorder,
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NavTabButton(
                label = "Home",
                selected = selectedTab == DashboardTab.HOME,
                activeColor = SyncoPalette.StickerYellow,
                onClick = { onSelectTab(DashboardTab.HOME) },
                modifier = Modifier.weight(1f),
            ) {
                HomeIcon(color = SyncoPalette.Ink, modifier = Modifier.size(24.dp))
            }
            NavTabButton(
                label = "Host",
                selected = selectedTab == DashboardTab.HOST,
                activeColor = SyncoPalette.HostCoral,
                onClick = { onSelectTab(DashboardTab.HOST) },
                modifier = Modifier.weight(1f),
            ) {
                BroadcastIcon(color = SyncoPalette.Ink, modifier = Modifier.size(24.dp))
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .height(62.dp)
                    .clip(SyncoShapes.Pill)
                    .background(SyncoPalette.Ink)
                    .clickable(onClick = onScanQr),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                QrScanIcon(color = SyncoPalette.PureWhite, modifier = Modifier.size(24.dp))
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Scan",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        lineHeight = 12.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = SyncoPalette.PureWhite,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            NavTabButton(
                label = "Tune",
                selected = selectedTab == DashboardTab.TUNE,
                activeColor = SyncoPalette.JoinLavender,
                onClick = { onSelectTab(DashboardTab.TUNE) },
                modifier = Modifier.weight(1f),
            ) {
                TuneSlidersIcon(
                    color = SyncoPalette.Ink,
                    knobFill = if (selectedTab == DashboardTab.TUNE) SyncoPalette.JoinLavender else SyncoPalette.Surface,
                    modifier = Modifier.size(24.dp),
                )
            }
            NavTabButton(
                label = "Profile",
                selected = selectedTab == DashboardTab.PROFILE,
                activeColor = SyncoPalette.JoinMint,
                onClick = { onSelectTab(DashboardTab.PROFILE) },
                modifier = Modifier.weight(1f),
            ) {
                ProfileIcon(color = SyncoPalette.Ink, modifier = Modifier.size(24.dp))
            }
        }
    }
}

@Composable
private fun NavTabButton(
    label: String,
    selected: Boolean,
    activeColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: @Composable () -> Unit,
) {
    Column(
        modifier = modifier
            .height(62.dp)
            .clip(SyncoShapes.Pill)
            .background(if (selected) activeColor else Color.Transparent)
            .then(
                if (selected) {
                    Modifier.border(SyncoPalette.InkBorder, SyncoShapes.Pill)
                } else {
                    Modifier
                }
            )
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        icon()
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.sp,
                lineHeight = 12.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
            ),
            color = SyncoPalette.Ink,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun HomeIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width
        val h = size.height
        val roof = Path().apply {
            moveTo(w * 0.12f, h * 0.48f)
            lineTo(w * 0.50f, h * 0.14f)
            lineTo(w * 0.88f, h * 0.48f)
        }
        val house = Path().apply {
            moveTo(w * 0.22f, h * 0.44f)
            lineTo(w * 0.22f, h * 0.84f)
            lineTo(w * 0.78f, h * 0.84f)
            lineTo(w * 0.78f, h * 0.44f)
        }
        drawPath(path = roof, color = color, style = stroke)
        drawPath(path = house, color = color, style = stroke)
        drawLine(
            color = color,
            start = Offset(w * 0.43f, h * 0.84f),
            end = Offset(w * 0.43f, h * 0.60f),
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round,
        )
        drawLine(
            color = color,
            start = Offset(w * 0.43f, h * 0.60f),
            end = Offset(w * 0.57f, h * 0.60f),
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round,
        )
        drawLine(
            color = color,
            start = Offset(w * 0.57f, h * 0.60f),
            end = Offset(w * 0.57f, h * 0.84f),
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round,
        )
    }
}

@Composable
private fun BroadcastIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val sw = 2.dp.toPx()
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val cx = size.width / 2f
        val cy = size.height * 0.44f
        drawCircle(color = color, radius = size.minDimension * 0.10f, center = Offset(cx, cy))
        drawLine(
            color = color,
            start = Offset(cx, cy + size.minDimension * 0.10f),
            end = Offset(cx, size.height * 0.86f),
            strokeWidth = sw,
            cap = StrokeCap.Round,
        )
        val innerR = size.minDimension * 0.25f
        drawArc(
            color = color,
            startAngle = -45f,
            sweepAngle = 90f,
            useCenter = false,
            topLeft = Offset(cx - innerR, cy - innerR),
            size = Size(innerR * 2f, innerR * 2f),
            style = stroke,
        )
        drawArc(
            color = color,
            startAngle = 135f,
            sweepAngle = 90f,
            useCenter = false,
            topLeft = Offset(cx - innerR, cy - innerR),
            size = Size(innerR * 2f, innerR * 2f),
            style = stroke,
        )
        val outerR = size.minDimension * 0.41f
        drawArc(
            color = color,
            startAngle = -45f,
            sweepAngle = 90f,
            useCenter = false,
            topLeft = Offset(cx - outerR, cy - outerR),
            size = Size(outerR * 2f, outerR * 2f),
            style = stroke,
        )
        drawArc(
            color = color,
            startAngle = 135f,
            sweepAngle = 90f,
            useCenter = false,
            topLeft = Offset(cx - outerR, cy - outerR),
            size = Size(outerR * 2f, outerR * 2f),
            style = stroke,
        )
    }
}

@Composable
private fun HeadphonesIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round)
        val w = size.width
        val h = size.height
        val arcR = w * 0.34f
        drawArc(
            color = color,
            startAngle = 180f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(w / 2f - arcR, h * 0.16f),
            size = Size(arcR * 2, arcR * 2),
            style = stroke,
        )
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.14f, h * 0.50f),
            size = Size(w * 0.16f, h * 0.32f),
            cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
        )
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.70f, h * 0.50f),
            size = Size(w * 0.16f, h * 0.32f),
            cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
        )
    }
}

@Composable
private fun QrScanIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val sw = 2.dp.toPx()
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width
        val h = size.height
        val corner = w * 0.22f
        val pad = w * 0.14f
        val path = Path().apply {
            moveTo(pad, pad + corner); lineTo(pad, pad); lineTo(pad + corner, pad)
            moveTo(w - pad - corner, pad); lineTo(w - pad, pad); lineTo(w - pad, pad + corner)
            moveTo(pad, h - pad - corner); lineTo(pad, h - pad); lineTo(pad + corner, h - pad)
            moveTo(w - pad - corner, h - pad); lineTo(w - pad, h - pad); lineTo(w - pad, h - pad - corner)
        }
        drawPath(path = path, color = color, style = stroke)
        drawLine(
            color = color,
            start = Offset(w * 0.26f, h * 0.50f),
            end = Offset(w * 0.74f, h * 0.50f),
            strokeWidth = sw,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
private fun TuneSlidersIcon(
    color: Color,
    knobFill: Color = SyncoPalette.Surface,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val sw = 2.dp.toPx()
        val w = size.width
        val h = size.height
        val xs = floatArrayOf(w * 0.22f, w * 0.50f, w * 0.78f)
        val knobs = floatArrayOf(h * 0.34f, h * 0.66f, h * 0.42f)
        val knobR = size.minDimension * 0.125f
        xs.forEachIndexed { i, x ->
            drawLine(
                color = color,
                start = Offset(x, h * 0.14f),
                end = Offset(x, h * 0.86f),
                strokeWidth = sw,
                cap = StrokeCap.Round,
            )
            drawCircle(
                color = knobFill,
                radius = knobR,
                center = Offset(x, knobs[i]),
            )
            drawCircle(
                color = color,
                radius = knobR,
                center = Offset(x, knobs[i]),
                style = Stroke(width = sw),
            )
        }
    }
}

@Composable
private fun ProfileIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width
        val h = size.height
        drawCircle(
            color = color,
            radius = size.minDimension * 0.18f,
            center = Offset(w * 0.50f, h * 0.33f),
            style = stroke,
        )
        drawArc(
            color = color,
            startAngle = 195f,
            sweepAngle = 150f,
            useCenter = false,
            topLeft = Offset(w * 0.16f, h * 0.58f),
            size = Size(w * 0.68f, h * 0.54f),
            style = stroke,
        )
    }
}

@Composable
private fun PlayIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val path = Path().apply {
            moveTo(size.width * 0.22f, size.height * 0.12f)
            lineTo(size.width * 0.88f, size.height * 0.50f)
            lineTo(size.width * 0.22f, size.height * 0.88f)
            close()
        }
        drawPath(path = path, color = color)
    }
}

@Composable
private fun EqualizerMiniIcon(color: Color, modifier: Modifier = Modifier) {
    val heights = remember { floatArrayOf(0.45f, 0.90f, 0.60f, 1.0f) }
    Canvas(modifier = modifier) {
        val barWidth = 2.4.dp.toPx()
        val gap = (size.width - heights.size * barWidth) / (heights.size - 1)
        heights.forEachIndexed { index, ratio ->
            val bh = size.height * ratio
            drawRoundRect(
                color = color,
                topLeft = Offset(index * (barWidth + gap), (size.height - bh) / 2f),
                size = Size(barWidth, bh),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
            )
        }
    }
}
