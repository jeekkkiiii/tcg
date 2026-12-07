package com.gcgtracker.app.table

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gcgtracker.core.game.CardView
import com.gcgtracker.core.game.TrackStatus
import com.gcgtracker.core.track.Detection
import com.gcgtracker.core.track.Pt
import androidx.compose.ui.graphics.Path

/** How far above a card's center its chip sits. */
private val CHIP_LIFT = 24.dp

/** Tap reach around a card's center. */
private val HIT_RADIUS = 60.dp

private val ChipBackground = Color(0xD9000000)
private val ChipWhite = Color.White
private val UpGreen = Color(0xFF81C784)
private val DownRed = Color(0xFFFF8A80)
private val AlertRed = Color(0xFFFF5252)
private val DetectionCyan = Color(0xFF00E5FF)
private val SelectedBlue = Color(0xFF4FC3F7)

internal fun Tone.color() = when (this) {
    Tone.PLAIN -> ChipWhite
    Tone.UP -> UpGreen
    Tone.DOWN -> DownRed
}

/**
 * Full-bleed overlay drawn over the camera preview (it must have the preview's exact bounds):
 * a stat chip above every VISIBLE card, and tap-to-select. Draws nothing and ignores taps while
 * [mapper] is null (camera or setup not ready, or the camera view no longer matches the setup).
 */
@Composable
internal fun TableOverlay(
    mapper: OverlayMapper?,
    cards: List<CardView>,
    selectedId: Int?,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    detections: List<Detection> = emptyList(),
    tableAspect: Float = 1f,
) {
    val density = LocalDensity.current
    val hitRadius = with(density) { HIT_RADIUS.toPx() }
    val textMeasurer = rememberTextMeasurer(cacheSize = 64)
    val chips = remember(cards) {
        cards.filter { it.card.status == TrackStatus.VISIBLE }.map { it to ChipText.of(it) }
    }
    val currentMapper by rememberUpdatedState(mapper)
    val currentCards by rememberUpdatedState(cards)
    val currentOnSelect by rememberUpdatedState(onSelect)

    Canvas(
        modifier.pointerInput(Unit) {
            detectTapGestures { at ->
                val m = currentMapper ?: return@detectTapGestures
                m.hitTest(Pt(at.x, at.y), currentCards, hitRadius)?.let(currentOnSelect)
            }
        },
    ) {
        val m = mapper ?: return@Canvas
        val outline = Stroke(1.dp.toPx())
        for (d in detections) {
            val pts = detectionCorners(d, tableAspect).map { m.toView(it) }
            if (pts.any { !it.x.isFinite() || !it.y.isFinite() }) continue
            val path = Path().apply {
                moveTo(pts[0].x, pts[0].y)
                for (i in 1..3) lineTo(pts[i].x, pts[i].y)
                close()
            }
            drawPath(path, DetectionCyan, style = outline)
        }
        val lift = CHIP_LIFT.toPx()
        for ((cv, label) in chips) {
            val center = m.toView(Pt(cv.card.x, cv.card.y))
            if (!center.x.isFinite() || !center.y.isFinite()) continue
            val c = Offset(center.x, center.y)
            drawCircle(Color.White, 4.dp.toPx(), c)
            drawCircle(Color.Black, 4.dp.toPx(), c, style = Stroke(1.5.dp.toPx()))
            drawChip(textMeasurer, label, Offset(c.x, c.y - lift), cv.card.trackId == selectedId)
        }
    }
}

private val MainStyle = TextStyle(color = ChipWhite, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
private val WarnStyle = TextStyle(color = AlertRed, fontSize = 12.sp, fontWeight = FontWeight.Bold)

/** One chip centered on [anchor]: the stat line, an optional "Destroyed?" line, a damage dot. */
private fun DrawScope.drawChip(tm: TextMeasurer, label: ChipLabel, anchor: Offset, selected: Boolean) {
    val text = buildAnnotatedString {
        for (p in label.parts) withStyle(SpanStyle(color = p.tone.color())) { append(p.text) }
    }
    val main = tm.measure(text, MainStyle)
    val warn = label.warning?.let { tm.measure(it, WarnStyle) }
    val padH = 8.dp.toPx()
    val padV = 4.dp.toPx()
    val w = maxOf(main.size.width, warn?.size?.width ?: 0) + 2 * padH
    val h = main.size.height + (warn?.size?.height ?: 0) + 2 * padV
    val topLeft = Offset(anchor.x - w / 2, anchor.y - h / 2)
    val size = Size(w, h)
    val radius = CornerRadius(8.dp.toPx())
    drawRoundRect(ChipBackground, topLeft, size, radius)
    when {
        label.destroyed -> drawRoundRect(AlertRed, topLeft, size, radius, style = Stroke(3.dp.toPx()))
        selected -> drawRoundRect(SelectedBlue, topLeft, size, radius, style = Stroke(2.dp.toPx()))
    }
    drawText(main, topLeft = Offset(anchor.x - main.size.width / 2, topLeft.y + padV))
    warn?.let { drawText(it, topLeft = Offset(anchor.x - it.size.width / 2, topLeft.y + padV + main.size.height)) }
    if (label.damaged) {
        val dot = Offset(topLeft.x + w, topLeft.y)
        drawCircle(AlertRed, 6.dp.toPx(), dot)
        drawCircle(Color.White, 6.dp.toPx(), dot, style = Stroke(1.5.dp.toPx()))
    }
}
