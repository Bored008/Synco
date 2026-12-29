package com.synco.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.synco.protocol.RoomMember

@Composable
internal fun HostRoomCard(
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
internal fun JoinRoomCard(
    isListenerActive: Boolean,
    listenerStatusBadge: String? = null,
    joinedRoomName: String? = null,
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
                    text = listenerStatusBadge ?: if (isListenerActive) "JOINED" else "NEW",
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
                                    val isThisRoomJoined = isListenerActive &&
                                        !joinedRoomName.isNullOrBlank() &&
                                        room.equals(joinedRoomName, ignoreCase = true)
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable(enabled = !isThisRoomJoined) {
                                                onSelectRoom(room)
                                            }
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
                                            color = if (isThisRoomJoined) {
                                                SyncoPalette.JoinMint
                                            } else {
                                                SyncoPalette.HostCobalt
                                            },
                                            border = SyncoPalette.InkBorder,
                                        ) {
                                            Text(
                                                text = if (isThisRoomJoined) "JOINED" else "JOIN",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (isThisRoomJoined) {
                                                    SyncoPalette.Ink
                                                } else {
                                                    SyncoPalette.PureWhite
                                                },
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
