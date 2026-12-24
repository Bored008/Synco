package com.synco.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.synco.protocol.LatencyTelemetry
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun LatencyGraphCard(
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
