package com.synco.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProfileEditorCard(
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
internal fun UserAvatarCircle(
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
