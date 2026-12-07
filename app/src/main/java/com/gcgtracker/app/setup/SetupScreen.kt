package com.gcgtracker.app.setup

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.createBitmap
import com.gcgtracker.app.AppGraph
import com.gcgtracker.app.camera.CameraPipeline
import com.gcgtracker.app.camera.rememberCameraPipeline
import com.gcgtracker.app.camera.rememberPreviewView
import com.gcgtracker.app.camera.toPointTransform
import com.gcgtracker.core.game.Side
import com.gcgtracker.core.track.Pt
import com.gcgtracker.core.track.TableSetup
import com.gcgtracker.core.track.TableView
import com.gcgtracker.core.track.ZoneRect
import com.gcgtracker.vision.Homography
import com.gcgtracker.vision.estimateTableAspect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.opencv.android.Utils
import org.opencv.core.Mat
import java.util.Locale

private const val TABLET = "Tablet"
private const val MAX_NAME = 24

private val CornerSaver = Saver<List<Pt>?, FloatArray>(
    save = { pts -> pts?.flatMap { listOf(it.x, it.y) }?.toFloatArray() ?: FloatArray(0) },
    restore = { a -> if (a.size == 8) List(4) { Pt(a[2 * it], a[2 * it + 1]) } else null },
)

private val SizeSaver = Saver<ImageSize?, IntArray>(
    save = { it?.let { s -> intArrayOf(s.width, s.height) } ?: IntArray(0) },
    restore = { if (it.size == 2) ImageSize(it[0], it[1]) else null },
)

private val ZoneSaver = Saver<ZoneRect, FloatArray>(
    save = { floatArrayOf(it.left, it.top, it.right, it.bottom) },
    restore = { ZoneRect(it[0], it[1], it[2], it[3]) },
)

/**
 * First-time (or repeated) table setup in three steps: the play area's corners on the live
 * preview, the two players' areas on the corrected still, then the players' names. Save stores
 * the setup, starts tracking with it and calls [onDone]. [onCancel] (shown when not null) leaves
 * without changes.
 */
@Composable
fun SetupScreen(onDone: () -> Unit, onCancel: (() -> Unit)? = null) {
    val existing = remember { AppGraph.setup.value }
    val names = remember { AppGraph.session.view.value.sideNames }
    var step by rememberSaveable { mutableIntStateOf(1) }
    val corners = rememberSaveable(stateSaver = CornerSaver) { mutableStateOf(existing?.corners) }
    val zoneA = rememberSaveable(stateSaver = ZoneSaver) { mutableStateOf(existing?.zoneA ?: SetupLogic.DEFAULT_ZONE_A) }
    val zoneB = rememberSaveable(stateSaver = ZoneSaver) { mutableStateOf(existing?.zoneB ?: SetupLogic.DEFAULT_ZONE_B) }
    var tableView by rememberSaveable { mutableStateOf(existing?.view ?: TableView.PLAYER_SIDE) }
    // Which player stands on the tablet's left in the end-of-table view.
    var aOnLeft by rememberSaveable {
        mutableStateOf(existing == null || existing.view != TableView.TABLE_END || existing.zoneA.left <= existing.zoneB.left)
    }
    fun resetZones() {
        val (a, b) = SetupLogic.defaultZones(tableView, aOnLeft)
        zoneA.value = a
        zoneB.value = b
    }
    var aspect by rememberSaveable { mutableFloatStateOf(existing?.tableAspect ?: 1.4f) }
    // The corners [aspect] belongs to: an adjusted aspect survives Back → Next with the same corners.
    val aspectCorners = rememberSaveable(stateSaver = CornerSaver) { mutableStateOf(existing?.corners) }
    var nameA by rememberSaveable { mutableStateOf(names[Side.A] ?: "Player A") }
    var nameB by rememberSaveable { mutableStateOf(names[Side.B] ?: "Player B") }
    var still by remember { mutableStateOf<Bitmap?>(null) }
    // The analysis frame size [corners] belong to; stored with the setup.
    val tappedSize = rememberSaveable(stateSaver = SizeSaver) { mutableStateOf(AppGraph.setupImageSize.value) }

    when (step) {
        1 -> CornersStep(
            corners = corners,
            cornersSize = tappedSize,
            tableView = tableView,
            onTableView = { v ->
                if (v != tableView) {
                    tableView = v
                    resetZones()
                }
            },
            onCancel = onCancel,
            onNext = { bmp, frameSize, c ->
                tappedSize.value = frameSize
                if (c != aspectCorners.value) {
                    aspect = SetupLogic.clampAspect(estimateTableAspect(c))
                    aspectCorners.value = c
                }
                still = bmp
                step = 2
            },
        )
        2 -> {
            val bmp = still
            if (bmp == null) {
                // The still is not kept across activity recreation: take it again.
                LaunchedEffect(Unit) { step = 1 }
            } else {
                AreasStep(
                    still = bmp,
                    aspect = aspect,
                    onAspect = { aspect = it },
                    zoneA = zoneA,
                    zoneB = zoneB,
                    tableView = tableView,
                    aOnLeft = aOnLeft,
                    onALeft = { left ->
                        if (left != aOnLeft) {
                            aOnLeft = left
                            resetZones()
                        }
                    },
                    labelA = nameA.ifBlank { "Player A" },
                    labelB = nameB.ifBlank { "Player B" },
                    onBack = { step = 1 },
                    onNext = { step = 3 },
                )
            }
        }
        else -> NamesStep(
            tableView = tableView,
            nameA = nameA,
            nameB = nameB,
            onNameA = { nameA = it.take(MAX_NAME) },
            onNameB = { nameB = it.take(MAX_NAME) },
            onBack = { step = 2 },
            onSave = {
                val c = corners.value ?: return@NamesStep
                val frameSize = tappedSize.value ?: return@NamesStep
                AppGraph.applySetup(TableSetup(c, zoneA.value, zoneB.value, SetupLogic.clampAspect(aspect), tableView), frameSize)
                // Compared with the names shown when setup opened, so a rename made meanwhile on a
                // phone is not undone by an untouched field.
                SetupLogic.renameCommands(names, nameA, nameB).forEach { AppGraph.session.apply(it, TABLET) }
                still = null
                onDone()
            },
        )
    }
}

@Composable
private fun CornersStep(
    corners: MutableState<List<Pt>?>,
    cornersSize: MutableState<ImageSize?>,
    tableView: TableView,
    onTableView: (TableView) -> Unit,
    onCancel: (() -> Unit)?,
    onNext: (Bitmap, ImageSize, List<Pt>) -> Unit,
) {
    val previewView = rememberPreviewView()
    val pipeline = rememberCameraPipeline(previewView)
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
        if (pipeline != null) CornerHandles(pipeline, corners, cornersSize) { error = null }

        Column(
            Modifier
                .align(Alignment.TopCenter)
                .safeDrawingPadding()
                .padding(16.dp)
                .background(Color(0xCC000000), RoundedCornerShape(8.dp))
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Where is the tablet?", color = Color.White)
            Row(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChoiceButton("Behind a player", tableView == TableView.PLAYER_SIDE, dark = true) { onTableView(TableView.PLAYER_SIDE) }
                ChoiceButton("End of the table", tableView == TableView.TABLE_END, dark = true) { onTableView(TableView.TABLE_END) }
            }
            Text("Drag the corners to the four corners of the play area", color = Color.White)
            error?.let { Text(it, color = Color(0xFFFF8A80), modifier = Modifier.padding(top = 6.dp)) }
        }

        Row(
            Modifier
                .align(Alignment.BottomEnd)
                .safeDrawingPadding()
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (onCancel != null) OutlinedButton(onClick = onCancel, colors = overlayOutlined()) { Text("Cancel") }
            Button(
                enabled = !busy && pipeline != null && corners.value != null,
                onClick = {
                    val p = pipeline ?: return@Button
                    val c = corners.value ?: return@Button
                    busy = true
                    scope.launch {
                        val result = withContext(Dispatchers.Default) { warpedStill(p, c) }
                        busy = false
                        when (result) {
                            is StillResult.Ok -> onNext(result.bitmap, result.frameSize, c)
                            StillResult.BadCorners -> error =
                                "These corners don't outline an area. Put them on the play area's " +
                                "top-left, top-right, bottom-right and bottom-left corners."
                            StillResult.NoFrame -> error = "The camera isn't ready yet. Try again in a moment."
                        }
                    }
                },
            ) { Text("Next") }
        }
    }
}

/** A two-state choice button: filled when [selected], outlined otherwise; at least 48 dp high. */
@Composable
private fun ChoiceButton(label: String, selected: Boolean, dark: Boolean = false, onClick: () -> Unit) {
    val mod = Modifier.heightIn(min = 48.dp)
    if (selected) {
        Button(onClick = onClick, modifier = mod) { Text(label) }
    } else {
        OutlinedButton(onClick = onClick, modifier = mod, colors = if (dark) overlayOutlined() else ButtonDefaults.outlinedButtonColors()) {
            Text(label)
        }
    }
}

@Composable
private fun overlayOutlined() = ButtonDefaults.outlinedButtonColors(
    containerColor = Color(0xCC000000),
    contentColor = Color.White,
)

@Composable
private fun CornerHandles(
    pipeline: CameraPipeline,
    corners: MutableState<List<Pt>?>,
    cornersSize: MutableState<ImageSize?>,
    onMoved: () -> Unit,
) {
    val matrix by pipeline.imageToView.collectAsState()
    val imageSize by pipeline.imageSize.collectAsState()
    val size = imageSize ?: return
    val m = matrix ?: return

    // Corners placed in a different frame size (rotated view, other resolution) mean nothing in
    // this one, and may even lie outside it: start over from the defaults then.
    LaunchedEffect(size) {
        val c = corners.value
        val current = ImageSize(size.width, size.height)
        if (c == null ||
            !SetupLogic.cameraMatches(cornersSize.value, current) ||
            c.any { it.x !in 0f..size.width.toFloat() || it.y !in 0f..size.height.toFloat() }
        ) {
            corners.value = SetupLogic.defaultCorners(size.width, size.height)
        }
        cornersSize.value = current
    }

    val toView = remember(m) { m.toPointTransform() }
    val toImage = remember(toView) { toView.inverse() } ?: return
    val density = LocalDensity.current
    val touchRadius = with(density) { 32.dp.toPx() }
    val dotRadius = with(density) { 12.dp.toPx() }
    val currentToView by rememberUpdatedState(toView)
    val currentToImage by rememberUpdatedState(toImage)
    val currentSize by rememberUpdatedState(size)
    val currentOnMoved by rememberUpdatedState(onMoved)

    Canvas(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                var active: Int? = null
                var grab = Offset.Zero // handle position − finger position, in view px
                detectDragGestures(
                    onDragStart = { start ->
                        val inView = corners.value?.map { currentToView.map(it) } ?: return@detectDragGestures
                        active = SetupLogic.nearestHandle(inView, Pt(start.x, start.y), touchRadius)
                        active?.let { grab = Offset(inView[it].x - start.x, inView[it].y - start.y) }
                    },
                    onDragEnd = { active = null },
                    onDragCancel = { active = null },
                    onDrag = { change, _ ->
                        val i = active ?: return@detectDragGestures
                        val c = corners.value ?: return@detectDragGestures
                        change.consume()
                        val target = change.position + grab
                        val img = SetupLogic.clampToImage(
                            currentToImage.map(Pt(target.x, target.y)), currentSize.width, currentSize.height,
                        )
                        corners.value = c.toMutableList().also { it[i] = img }
                        currentOnMoved()
                    },
                )
            },
    ) {
        val pts = corners.value?.map { toView.map(it) } ?: return@Canvas
        val path = Path().apply {
            moveTo(pts[0].x, pts[0].y)
            for (k in 1..3) lineTo(pts[k].x, pts[k].y)
            close()
        }
        drawPath(path, Color(0xFF4FC3F7), style = Stroke(width = 3.dp.toPx()))
        pts.forEach { drawHandle(Offset(it.x, it.y), dotRadius) }
    }
}

private fun DrawScope.drawHandle(center: Offset, radius: Float) {
    drawCircle(Color(0x664FC3F7), radius * 1.8f, center)
    drawCircle(Color.White, radius, center)
    drawCircle(Color(0xFF0277BD), radius, center, style = Stroke(width = 3.dp.toPx()))
}

private sealed interface StillResult {
    class Ok(val bitmap: Bitmap, val frameSize: ImageSize) : StillResult
    data object BadCorners : StillResult
    data object NoFrame : StillResult
}

/** The latest frame warped to the top-down table view for [corners]. */
private fun warpedStill(pipeline: CameraPipeline, corners: List<Pt>): StillResult {
    val homography = try {
        val aspect = SetupLogic.clampAspect(estimateTableAspect(corners))
        Homography(TableSetup(corners, SetupLogic.DEFAULT_ZONE_A, SetupLogic.DEFAULT_ZONE_B, aspect))
    } catch (_: IllegalArgumentException) {
        return StillResult.BadCorners
    }
    try {
        return pipeline.withLatestFrame { frame ->
            val warped = Mat()
            try {
                homography.warp(frame, warped)
                val bmp = createBitmap(warped.cols(), warped.rows()).also { Utils.matToBitmap(warped, it) }
                StillResult.Ok(bmp, ImageSize(frame.cols(), frame.rows()))
            } finally {
                warped.release()
            }
        } ?: StillResult.NoFrame
    } finally {
        homography.release()
    }
}

@Composable
private fun AreasStep(
    still: Bitmap,
    aspect: Float,
    onAspect: (Float) -> Unit,
    zoneA: MutableState<ZoneRect>,
    zoneB: MutableState<ZoneRect>,
    tableView: TableView,
    aOnLeft: Boolean,
    onALeft: (Boolean) -> Unit,
    labelA: String,
    labelB: String,
    onBack: () -> Unit,
    onNext: () -> Unit,
) {
    val image = remember(still) { still.asImageBitmap() }
    // The still and its zone canvas share one box, so insetting the whole step keeps them aligned.
    Row(
        Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxSize(), contentAlignment = Alignment.Center) {
            // The still was warped at one aspect; showing it stretched to another is exactly the
            // warp for that aspect (only the vertical scale differs).
            Box(Modifier.aspectRatio(aspect, matchHeightConstraintsFirst = maxWidth / maxHeight > aspect)) {
                Image(image, contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
                ZoneEditor(zoneA, zoneB, labelA, labelB)
            }
        }
        Column(
            Modifier.widthIn(max = 320.dp).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Mark each player's area", style = MaterialTheme.typography.titleLarge)
            if (tableView == TableView.TABLE_END) {
                Text("Drag a box to move it; drag its corners to resize it.")
                Text("Player on the left:")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChoiceButton(labelA, aOnLeft) { onALeft(true) }
                    ChoiceButton(labelB, !aOnLeft) { onALeft(false) }
                }
            } else {
                Text("Drag a box to move it; drag its corners to resize it. $labelA sits at the tablet's edge.")
            }
            Spacer(Modifier.size(8.dp))
            Text("Table shape (width ÷ height): ${String.format(Locale.US, "%.2f", aspect)}")
            Text(
                "Adjust until cards look like cards, not stretched or squashed.",
                style = MaterialTheme.typography.bodySmall,
            )
            Slider(
                value = aspect,
                onValueChange = { onAspect(SetupLogic.clampAspect(it)) },
                valueRange = SetupLogic.MIN_ASPECT..SetupLogic.MAX_ASPECT,
            )
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onBack) { Text("Back") }
                Button(onClick = onNext) { Text("Next") }
            }
        }
    }
}

@Composable
private fun ZoneEditor(zoneA: MutableState<ZoneRect>, zoneB: MutableState<ZoneRect>, labelA: String, labelB: String) {
    val density = LocalDensity.current
    val handleRadius = with(density) { 26.dp.toPx() } // 52 dp touch target
    val textMeasurer = rememberTextMeasurer()
    Canvas(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                var target: Pair<MutableState<ZoneRect>, SetupLogic.ZoneHandle>? = null
                detectDragGestures(
                    onDragStart = { start ->
                        val w = size.width.toFloat()
                        val h = size.height.toFloat()
                        val p = Pt(start.x / w, start.y / h)
                        val hits = listOf(zoneA, zoneB).mapNotNull { z ->
                            SetupLogic.hitZone(z.value, p, w, h, handleRadius)?.let { z to it }
                        }
                        // A corner handle wins over a box body (the boxes may overlap).
                        target = hits.firstOrNull { it.second != SetupLogic.ZoneHandle.BODY } ?: hits.firstOrNull()
                    },
                    onDragEnd = { target = null },
                    onDragCancel = { target = null },
                    onDrag = { change, delta ->
                        val (zone, handle) = target ?: return@detectDragGestures
                        change.consume()
                        zone.value = SetupLogic.dragZone(zone.value, handle, delta.x / size.width, delta.y / size.height)
                    },
                )
            },
    ) {
        drawZone(zoneB.value, labelB, Color(0xFFFFB74D), textMeasurer)
        drawZone(zoneA.value, labelA, Color(0xFF81C784), textMeasurer)
    }
}

private fun DrawScope.drawZone(z: ZoneRect, label: String, color: Color, textMeasurer: TextMeasurer) {
    val tl = Offset(z.left * size.width, z.top * size.height)
    val br = Offset(z.right * size.width, z.bottom * size.height)
    val boxSize = Size(br.x - tl.x, br.y - tl.y)
    drawRect(color.copy(alpha = 0.18f), tl, boxSize)
    drawRect(color, tl, boxSize, style = Stroke(width = 3.dp.toPx()))
    val text = textMeasurer.measure(label, TextStyle(color = Color.White, fontSize = 18.sp))
    val pad = 6.dp.toPx()
    val textTopLeft = Offset(tl.x + (boxSize.width - text.size.width) / 2, tl.y + (boxSize.height - text.size.height) / 2)
    drawRect(
        Color(0xAA000000),
        textTopLeft - Offset(pad, pad),
        Size(text.size.width + 2 * pad, text.size.height + 2 * pad),
    )
    drawText(text, topLeft = textTopLeft)
    val r = 10.dp.toPx()
    listOf(tl, Offset(br.x, tl.y), br, Offset(tl.x, br.y)).forEach { c ->
        drawCircle(Color.White, r, c)
        drawCircle(color, r, c, style = Stroke(width = 3.dp.toPx()))
    }
}

@Composable
private fun NamesStep(
    tableView: TableView,
    nameA: String,
    nameB: String,
    onNameA: (String) -> Unit,
    onNameB: (String) -> Unit,
    onBack: () -> Unit,
    onSave: () -> Unit,
) {
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 480.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Who is playing?", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(
                value = nameA,
                onValueChange = onNameA,
                label = { Text(if (tableView == TableView.TABLE_END) "Player A" else "Player A (tablet's edge)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = nameB,
                onValueChange = onNameB,
                label = { Text(if (tableView == TableView.TABLE_END) "Player B" else "Player B (across the table)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onBack) { Text("Back") }
                Button(onClick = onSave) { Text("Save") }
            }
        }
    }
}
