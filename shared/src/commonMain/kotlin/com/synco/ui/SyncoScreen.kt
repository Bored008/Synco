package com.synco.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.synco.protocol.LatencyTelemetry
import com.synco.protocol.RoomMember
import com.synco.protocol.SessionState
import kotlin.math.roundToInt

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
    joinedRoomName: String? = null,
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
                        listenerStatusBadge = when (sessionState) {
                            is SessionState.Listening -> "JOINED"
                            is SessionState.Syncing -> "SYNCING"
                            is SessionState.Connecting -> "JOINING"
                            is SessionState.Reconnecting -> "RETRY"
                            else -> "NEW"
                        },
                        joinedRoomName = joinedRoomName,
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
