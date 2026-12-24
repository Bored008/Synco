package com.synco.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.synco.protocol.RoomMember

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun RoomMembersBox(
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
