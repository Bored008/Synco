package com.synco.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable
internal fun RoomLinkChip(link: String) {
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
internal fun CardIconBadge(content: @Composable () -> Unit) {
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
internal fun StickerBadge(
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
internal fun HomeIcon(color: Color, modifier: Modifier = Modifier) {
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
internal fun BroadcastIcon(color: Color, modifier: Modifier = Modifier) {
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
internal fun HeadphonesIcon(color: Color, modifier: Modifier = Modifier) {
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
internal fun QrScanIcon(color: Color, modifier: Modifier = Modifier) {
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
internal fun TuneSlidersIcon(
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
internal fun ProfileIcon(color: Color, modifier: Modifier = Modifier) {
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
internal fun PlayIcon(color: Color, modifier: Modifier = Modifier) {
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
internal fun EqualizerMiniIcon(color: Color, modifier: Modifier = Modifier) {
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
