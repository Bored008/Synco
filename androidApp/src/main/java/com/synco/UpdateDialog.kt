package com.synco

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.synco.update.AppUpdater

private val DialogContainer = Color(0xFFFCFBF7)
private val DialogInk = Color(0xFF1B1F27)
private val DialogAccent = Color(0xFF2D55D6)

@Composable
internal fun UpdateDialog(
    update: AppUpdater.UpdateInfo,
    downloading: Boolean,
    progress: Int,
    error: String?,
    onDismiss: () -> Unit,
    onConfirmUpdate: () -> Unit,
) {
    val versionLabel = update.version.ifBlank { update.shortSha }

    AlertDialog(
        onDismissRequest = {
            if (!downloading) {
                onDismiss()
            }
        },
        containerColor = DialogContainer,
        titleContentColor = DialogInk,
        textContentColor = DialogInk,
        shape = RoundedCornerShape(20.dp),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Update available · $versionLabel",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = DialogInk,
                )
                Surface(
                    color = DialogInk.copy(alpha = 0.08f),
                    shape = RoundedCornerShape(6.dp),
                ) {
                    Text(
                        text = update.formattedSizeMb,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = DialogInk.copy(alpha = 0.78f),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = "What's new",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = DialogAccent,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = update.releaseNotes.ifBlank {
                            "Bug fixes and performance improvements."
                        },
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        color = DialogInk,
                    )
                    if (update.previousReleases.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(14.dp))
                        HorizontalDivider(
                            thickness = 1.dp,
                            color = DialogInk.copy(alpha = 0.14f),
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Previous versions",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = DialogInk.copy(alpha = 0.6f),
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        update.previousReleases.forEachIndexed { index, entry ->
                            if (index > 0) {
                                HorizontalDivider(
                                    thickness = 1.dp,
                                    color = DialogInk.copy(alpha = 0.12f),
                                    modifier = Modifier.padding(vertical = 8.dp),
                                )
                            }
                            Text(
                                text = entry.version,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = DialogInk,
                            )
                            if (entry.notes.isNotBlank()) {
                                Text(
                                    text = entry.notes,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                    color = DialogInk.copy(alpha = 0.78f),
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                        }
                    }
                }
                if (downloading) {
                    LinearProgressIndicator(
                        progress = { progress / 100f },
                        color = DialogAccent,
                        trackColor = DialogInk.copy(alpha = 0.12f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp),
                    )
                    Text(
                        text = "Downloading... $progress%",
                        fontSize = 12.sp,
                        color = DialogInk.copy(alpha = 0.75f),
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                error?.let { message ->
                    Text(
                        text = message,
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !downloading,
                onClick = onConfirmUpdate,
                colors = ButtonDefaults.buttonColors(
                    containerColor = DialogAccent,
                    contentColor = Color.White,
                ),
                shape = RoundedCornerShape(10.dp),
            ) {
                Text(if (downloading) "Downloading..." else "Update")
            }
        },
        dismissButton = {
            TextButton(
                enabled = !downloading,
                onClick = onDismiss,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = DialogInk.copy(alpha = 0.75f),
                ),
            ) {
                Text("Later")
            }
        },
    )
}
