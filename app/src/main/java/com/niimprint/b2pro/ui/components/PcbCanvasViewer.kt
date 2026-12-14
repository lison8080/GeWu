package com.niimprint.b2pro.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import android.graphics.RectF
import android.graphics.Typeface
import android.util.Base64
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.niimprint.b2pro.model.ImageElement
import com.niimprint.b2pro.model.LabelDocument
import com.niimprint.b2pro.model.PcbBoard
import com.niimprint.b2pro.model.PcbBoundsMil
import com.niimprint.b2pro.model.PcbComponent
import com.niimprint.b2pro.model.PcbPadShape
import com.niimprint.b2pro.model.PcbPolyline
import com.niimprint.b2pro.model.TextAlignMode
import com.niimprint.b2pro.model.TextElement
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

enum class PcbViewSide(val label: String) {
    TOP("顶层"),
    BOTTOM("底层"),
    BOTH("双面")
}

data class PcbLayerVisibility(
    val showTraces: Boolean = true,
    val showSilk: Boolean = true,
    val showDesignators: Boolean = true,
    val showVias: Boolean = true
)

/**
 * Interactive hardware-accelerated 2D PCB viewer (mobile iBOM):
 * - Pinch zoom + pan + double-tap reset
 * - Tap any component to select & highlight all same-BOM-part siblings
 * - Top / Bottom (auto-mirror) / Dual-side viewing
 * - Visual soldering status badges & stock highlights
 */
@Composable
fun PcbCanvasViewer(
    board: PcbBoard,
    viewSide: PcbViewSide,
    mirrorHorizontal: Boolean,
    layers: PcbLayerVisibility,
    selectedComponentId: String?,
    highlightedBomKey: String?,
    resetViewTrigger: Int,
    onSelectComponent: (PcbComponent?) -> Unit,
    modifier: Modifier = Modifier
) {
    var zoom by remember(board.id) { mutableFloatStateOf(1f) }
    var pan by remember(board.id) { mutableStateOf(Offset.Zero) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(resetViewTrigger) {
        zoom = 1f
        pan = Offset.Zero
    }

    val compBoundsMap = remember(board.id, board.components, board.footprints) {
        board.components.associate { it.id to board.componentWorldBoundsMil(it) }
    }

    val latestBoard by rememberUpdatedState(board)
    val latestSide by rememberUpdatedState(viewSide)
    val latestMirror by rememberUpdatedState(mirrorHorizontal)
    val latestZoom by rememberUpdatedState(zoom)
    val latestPan by rememberUpdatedState(pan)
    val latestCanvasSize by rememberUpdatedState(canvasSize)
    val latestBoundsMap by rememberUpdatedState(compBoundsMap)
    val latestOnSelect by rememberUpdatedState(onSelectComponent)

    val designatorPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
    }
    val silkTextPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.LEFT
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF14181F))
            .border(0.75.dp, Color(0xFF2B3240), RoundedCornerShape(16.dp))
            .onSizeChanged { canvasSize = it }
            .pointerInput(board.id) {
                detectTransformGestures { centroid, gesturePan, gestureZoom, _ ->
                    val oldZoom = latestZoom
                    val newZoom = (oldZoom * gestureZoom).coerceIn(0.6f, 12f)
                    val zoomFactor = newZoom / oldZoom
                    val cx = latestCanvasSize.width / 2f
                    val cy = latestCanvasSize.height / 2f
                    val relCentroid = Offset(centroid.x - cx, centroid.y - cy)
                    val newPan = (latestPan - relCentroid) * zoomFactor + relCentroid + gesturePan
                    zoom = newZoom
                    pan = newPan
                }
            }
            .pointerInput(board.id) {
                detectTapGestures(
                    onDoubleTap = {
                        zoom = 1f
                        pan = Offset.Zero
                    },
                    onTap = { tapOffset ->
                        val b = latestBoard
                        val sz = latestCanvasSize
                        if (sz.width <= 0 || sz.height <= 0) return@detectTapGestures
                        val fitScale = computeFitScale(b.bounds, sz.width.toFloat(), sz.height.toFloat())
                        val totalScale = fitScale * latestZoom
                        val boardCx = (b.bounds.minX + b.bounds.maxX) / 2f
                        val boardCy = (b.bounds.minY + b.bounds.maxY) / 2f
                        val viewCx = sz.width / 2f + latestPan.x
                        val viewCy = sz.height / 2f + latestPan.y

                        val dxScreen = (tapOffset.x - viewCx) / totalScale
                        val dyScreen = (tapOffset.y - viewCy) / totalScale
                        val wx = boardCx + if (latestMirror) -dxScreen else dxScreen
                        val wy = boardCy - dyScreen

                        // Hit-test visible components (prefer exact bounds match, fallback to closest center within tolerance)
                        val visibleComps = b.components.filter { comp ->
                            when (latestSide) {
                                PcbViewSide.TOP -> comp.isTopLayer
                                PcbViewSide.BOTTOM -> !comp.isTopLayer
                                PcbViewSide.BOTH -> true
                            }
                        }
                        val tapMarginMil = (18f / totalScale).coerceIn(15f, 80f)
                        val exactHit = visibleComps.filter { comp ->
                            val rect = latestBoundsMap[comp.id] ?: return@filter false
                            wx >= rect.minX - tapMarginMil && wx <= rect.maxX + tapMarginMil &&
                                wy >= rect.minY - tapMarginMil && wy <= rect.maxY + tapMarginMil
                        }.minByOrNull { comp ->
                            val rect = latestBoundsMap[comp.id]!!
                            val area = rect.widthMil * rect.heightMil
                            val dist = hypot(wx - comp.xMil, wy - comp.yMil)
                            dist * 2f + area * 0.0005f
                        }

                        latestOnSelect(exactHit)
                    }
                )
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val fitScale = computeFitScale(board.bounds, size.width, size.height)
            val totalScale = fitScale * zoom
            val boardCx = (board.bounds.minX + board.bounds.maxX) / 2f
            val boardCy = (board.bounds.minY + board.bounds.maxY) / 2f
            val viewCx = size.width / 2f + pan.x
            val viewCy = size.height / 2f + pan.y

            fun toScreen(wx: Float, wy: Float): Offset {
                val sx = viewCx + (wx - boardCx) * totalScale * (if (mirrorHorizontal) -1f else 1f)
                val sy = viewCy - (wy - boardCy) * totalScale
                return Offset(sx, sy)
            }

            val hasActiveFocus = selectedComponentId != null || highlightedBomKey != null
            val bgTraceDim = if (hasActiveFocus) 0.30f else 1f
            val bgSilkDim = if (hasActiveFocus) 0.35f else 1f
            val bgCompDim = if (hasActiveFocus) 0.35f else 1f

            // High-contrast selection palette that never blends with green substrate, red/blue/yellow traces, or gold pads
            val selectedColor = Color(0xFFFF2D95)        // Vivid Neon Magenta
            val selectedPadColor = Color(0xFFFF66B5)     // Bright Hot Pink-Magenta
            val bomSiblingColor = Color(0xFF00F0FF)      // Electric Neon Cyan
            val bomSiblingPadColor = Color(0xFF5CF6FF)   // Bright Ice-Cyan

            // 1. Subtle workbench grid
            drawWorkbenchGrid()

            // 2. Board substrate fill + golden outline
            if (board.boardOutlines.isNotEmpty()) {
                board.boardOutlines.forEach { outline ->
                    val path = buildScreenPath(outline.points, ::toScreen, closeIfNear = true)
                    drawPath(path = path, color = Color(0xFF0E3A2A))
                    drawPath(
                        path = path,
                        color = Color(0xFFFFD60A).copy(alpha = if (hasActiveFocus) 0.65f else 1f),
                        style = Stroke(
                            width = (outline.widthMil * totalScale).coerceIn(1.5f, 4.5f),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round
                        )
                    )
                }
            } else {
                val tl = toScreen(board.bounds.minX, board.bounds.maxY)
                val br = toScreen(board.bounds.maxX, board.bounds.minY)
                val left = min(tl.x, br.x)
                val top = min(tl.y, br.y)
                drawRect(
                    color = Color(0xFF0E3A2A),
                    topLeft = Offset(left, top),
                    size = Size(kotlin.math.abs(br.x - tl.x), kotlin.math.abs(br.y - tl.y))
                )
            }

            // 3. Copper traces (dimmed into quiet backdrop when a part/BOM is focused)
            if (layers.showTraces) {
                board.traces.forEach { trace ->
                    val show = when (viewSide) {
                        PcbViewSide.TOP -> trace.layerId == 1 || trace.layerId > 14
                        PcbViewSide.BOTTOM -> trace.layerId == 2 || trace.layerId > 14
                        PcbViewSide.BOTH -> true
                    }
                    if (!show) return@forEach
                    val baseColor = when (trace.layerId) {
                        1 -> Color(0xFFD94A4A).copy(alpha = (if (viewSide == PcbViewSide.BOTH) 0.72f else 0.85f) * bgTraceDim)
                        2 -> Color(0xFF3B82F6).copy(alpha = (if (viewSide == PcbViewSide.BOTH) 0.68f else 0.85f) * bgTraceDim)
                        else -> Color(0xFFF59E0B).copy(alpha = 0.45f * bgTraceDim)
                    }
                    drawLine(
                        color = baseColor,
                        start = toScreen(trace.x1Mil, trace.y1Mil),
                        end = toScreen(trace.x2Mil, trace.y2Mil),
                        strokeWidth = (trace.widthMil * totalScale).coerceIn(0.8f, 14f),
                        cap = StrokeCap.Round
                    )
                }
            }

            // 4. Vias
            if (layers.showVias) {
                val viaAlpha = if (hasActiveFocus) 0.38f else 1f
                board.vias.forEach { via ->
                    val center = toScreen(via.xMil, via.yMil)
                    val outerR = (via.viaDiaMil * totalScale / 2f).coerceIn(1.8f, 24f)
                    val holeR = (via.holeDiaMil * totalScale / 2f).coerceIn(0.8f, outerR * 0.72f)
                    drawCircle(color = Color(0xFFC9B06B).copy(alpha = viaAlpha), radius = outerR, center = center)
                    drawCircle(color = Color(0xFF14181F).copy(alpha = viaAlpha), radius = holeR, center = center)
                }
            }

            // 5. Board-level extra silkscreen polylines & text
            if (layers.showSilk) {
                board.boardPolylines.forEach { poly ->
                    val isTop = poly.layerId == 3 || poly.layerId == 1 || poly.layerId == 13
                    val isBottom = poly.layerId == 4 || poly.layerId == 2
                    val visible = when (viewSide) {
                        PcbViewSide.TOP -> !isBottom
                        PcbViewSide.BOTTOM -> !isTop
                        PcbViewSide.BOTH -> true
                    }
                    if (!visible) return@forEach
                    val path = buildScreenPath(poly.points, ::toScreen, closeIfNear = false)
                    drawPath(
                        path = path,
                        color = (if (isBottom) Color(0xFF7DD3FC).copy(alpha = 0.7f) else Color(0xFFE2E8F0).copy(alpha = 0.75f))
                            .let { it.copy(alpha = it.alpha * bgSilkDim) },
                        style = Stroke(width = (poly.widthMil * totalScale).coerceIn(0.8f, 3f))
                    )
                }

                board.silkTexts.forEach { st ->
                    val visible = when (viewSide) {
                        PcbViewSide.TOP -> st.layerId != 4
                        PcbViewSide.BOTTOM -> st.layerId == 4
                        PcbViewSide.BOTH -> true
                    }
                    if (!visible) return@forEach
                    val pos = toScreen(st.xMil, st.yMil)
                    val pxSize = (st.fontSizeMil * totalScale * 0.85f).coerceIn(7f, 36f)
                    if (pxSize >= 7.5f) {
                        silkTextPaint.textSize = pxSize
                        val alphaInt = (210 * bgSilkDim).toInt().coerceIn(40, 255)
                        silkTextPaint.color = if (st.layerId == 4) android.graphics.Color.argb(alphaInt, 125, 211, 252)
                        else android.graphics.Color.argb(alphaInt, 238, 242, 246)
                        drawIntoCanvas { canvas ->
                            canvas.nativeCanvas.save()
                            canvas.nativeCanvas.translate(pos.x, pos.y)
                            val screenAngle = if (mirrorHorizontal) st.angleDeg else -st.angleDeg
                            if (screenAngle != 0f) canvas.nativeCanvas.rotate(screenAngle)
                            canvas.nativeCanvas.drawText(st.text, 0f, pxSize * 0.35f, silkTextPaint)
                            canvas.nativeCanvas.restore()
                        }
                    }
                }
            }

            // 6. Components drawn in Z-order: normal (dimmed if focus active) -> BOM siblings -> Selected on very top!
            val orderedVisibleComps = board.components.filter { comp ->
                when (viewSide) {
                    PcbViewSide.TOP -> comp.isTopLayer
                    PcbViewSide.BOTTOM -> !comp.isTopLayer
                    PcbViewSide.BOTH -> true
                }
            }.sortedBy { comp ->
                when {
                    comp.id == selectedComponentId -> 2
                    highlightedBomKey != null && comp.bomGroupKey == highlightedBomKey -> 1
                    else -> 0
                }
            }

            orderedVisibleComps.forEach { comp ->
                val isSelected = comp.id == selectedComponentId
                val isBomHighlighted = highlightedBomKey != null && comp.bomGroupKey == highlightedBomKey
                val isFocused = isSelected || isBomHighlighted
                val isSoldered = comp.id in board.solderedIds
                val compAlpha = if (hasActiveFocus && !isFocused) bgCompDim else 1f
                val fp = board.footprints[comp.footprintUuid]

                val rad = Math.toRadians(comp.angleDeg.toDouble())
                val cosA = cos(rad).toFloat()
                val sinA = sin(rad).toFloat()
                val flipX = if (comp.layerId == 2) -1f else 1f

                fun localToWorld(lx: Float, ly: Float): Pair<Float, Float> {
                    val mx = lx * flipX
                    return (comp.xMil + mx * cosA - ly * sinA) to (comp.yMil + mx * sinA + ly * cosA)
                }

                // Draw footprint courtyard & silkscreen polylines
                if (fp != null && layers.showSilk) {
                    fp.polylines.forEach { poly ->
                        val polyColor = when {
                            isSelected -> selectedColor
                            isBomHighlighted -> bomSiblingColor
                            isSoldered -> Color(0xFF34D399).copy(alpha = 0.65f * compAlpha)
                            poly.layerId == 48 -> Color(0xFF94A3B8).copy(alpha = 0.45f * compAlpha)
                            poly.layerId == 49 -> Color(0xFFFACC15).copy(alpha = 0.85f * compAlpha)
                            comp.isTopLayer -> Color(0xFFF1F5F9).copy(alpha = 0.85f * compAlpha)
                            else -> Color(0xFF7DD3FC).copy(alpha = 0.85f * compAlpha)
                        }
                        val pts = poly.points.map { pt ->
                            val (wx, wy) = localToWorld(pt.x, pt.y)
                            toScreen(wx, wy)
                        }
                        if (pts.size >= 2) {
                            val path = Path().apply {
                                moveTo(pts[0].x, pts[0].y)
                                for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y)
                                if (poly.filled) close()
                            }
                            if (poly.filled) {
                                drawPath(path, color = polyColor.copy(alpha = polyColor.alpha * 0.55f))
                            } else {
                                drawPath(
                                    path,
                                    color = polyColor,
                                    style = Stroke(
                                        width = (poly.widthMil * totalScale).coerceIn(
                                            if (isFocused) 1.5f else 0.9f,
                                            if (isFocused) 4.0f else 3.2f
                                        )
                                    )
                                )
                            }
                        }
                    }
                }

                // Draw footprint pads
                if (fp != null && fp.pads.isNotEmpty()) {
                    fp.pads.forEach { pad ->
                        val (wx, wy) = localToWorld(pad.xMil, pad.yMil)
                        val center = toScreen(wx, wy)
                        val pw = (pad.widthMil * totalScale).coerceAtLeast(2.2f)
                        val ph = (pad.heightMil * totalScale).coerceAtLeast(2.2f)
                        val totalDeg = comp.angleDeg + pad.angleDeg * flipX
                        val screenRot = if (mirrorHorizontal) totalDeg else -totalDeg

                        val padColor = when {
                            isSelected -> selectedPadColor
                            isBomHighlighted -> bomSiblingPadColor
                            isSoldered -> Color(0xFF34D399).copy(alpha = compAlpha)
                            pad.layerId == 12 -> Color(0xFFE5C07B).copy(alpha = compAlpha)
                            comp.isTopLayer -> Color(0xFFE5C07B).copy(alpha = compAlpha)
                            else -> Color(0xFF93C5FD).copy(alpha = compAlpha)
                        }

                        withTransform({
                            translate(center.x, center.y)
                            rotate(screenRot, pivot = Offset.Zero)
                        }) {
                            when (pad.shape) {
                                PcbPadShape.ROUND -> {
                                    drawOval(
                                        color = padColor,
                                        topLeft = Offset(-pw / 2f, -ph / 2f),
                                        size = Size(pw, ph)
                                    )
                                }
                                PcbPadShape.OVAL -> {
                                    val r = min(pw, ph) / 2f
                                    drawRoundRect(
                                        color = padColor,
                                        topLeft = Offset(-pw / 2f, -ph / 2f),
                                        size = Size(pw, ph),
                                        cornerRadius = CornerRadius(r, r)
                                    )
                                }
                                else -> {
                                    val r = (pad.cornerRadiusMil * totalScale).coerceIn(0f, min(pw, ph) / 2f)
                                    drawRoundRect(
                                        color = padColor,
                                        topLeft = Offset(-pw / 2f, -ph / 2f),
                                        size = Size(pw, ph),
                                        cornerRadius = CornerRadius(r, r)
                                    )
                                }
                            }
                            if (pad.holeDiaMil > 0.5f) {
                                val hr = (pad.holeDiaMil * totalScale / 2f).coerceIn(1f, min(pw, ph) * 0.42f)
                                drawCircle(color = Color(0xFF14181F).copy(alpha = compAlpha), radius = hr, center = Offset.Zero)
                            }
                        }
                    }
                } else {
                    // Fallback pad marker if footprint geometry wasn't embedded
                    val cPt = toScreen(comp.xMil, comp.yMil)
                    drawCircle(
                        color = when {
                            isSelected -> selectedColor
                            isBomHighlighted -> bomSiblingColor
                            else -> Color(0xFFE5C07B).copy(alpha = compAlpha)
                        },
                        radius = (24f * totalScale).coerceIn(4f, 16f),
                        center = cPt
                    )
                }

                // Draw highlight / soldered halo around component bounding box
                val wBounds = compBoundsMap[comp.id]
                if (wBounds != null && (isSelected || isBomHighlighted || isSoldered)) {
                    val p1 = toScreen(wBounds.minX, wBounds.maxY)
                    val p2 = toScreen(wBounds.maxX, wBounds.minY)
                    val padPx = if (isSelected) 4.5f else 3f
                    val left = min(p1.x, p2.x) - padPx
                    val top = min(p1.y, p2.y) - padPx
                    val rw = kotlin.math.abs(p2.x - p1.x) + padPx * 2f
                    val rh = kotlin.math.abs(p2.y - p1.y) + padPx * 2f

                    when {
                        isSelected -> {
                            // Soft outer magenta aura + vivid translucent fill + double high-contrast magenta/white border
                            drawRoundRect(
                                color = selectedColor.copy(alpha = 0.22f),
                                topLeft = Offset(left - 5f, top - 5f),
                                size = Size(rw + 10f, rh + 10f),
                                cornerRadius = CornerRadius(8f, 8f)
                            )
                            drawRoundRect(
                                color = selectedColor.copy(alpha = 0.26f),
                                topLeft = Offset(left, top),
                                size = Size(rw, rh),
                                cornerRadius = CornerRadius(5f, 5f)
                            )
                            drawRoundRect(
                                color = Color.White,
                                topLeft = Offset(left - 1.5f, top - 1.5f),
                                size = Size(rw + 3f, rh + 3f),
                                cornerRadius = CornerRadius(6f, 6f),
                                style = Stroke(width = 1.6f)
                            )
                            drawRoundRect(
                                color = selectedColor,
                                topLeft = Offset(left, top),
                                size = Size(rw, rh),
                                cornerRadius = CornerRadius(5f, 5f),
                                style = Stroke(width = 3.2f)
                            )
                        }
                        isBomHighlighted -> {
                            drawRoundRect(
                                color = bomSiblingColor.copy(alpha = 0.22f),
                                topLeft = Offset(left, top),
                                size = Size(rw, rh),
                                cornerRadius = CornerRadius(5f, 5f)
                            )
                            drawRoundRect(
                                color = Color.White.copy(alpha = 0.85f),
                                topLeft = Offset(left - 1f, top - 1f),
                                size = Size(rw + 2f, rh + 2f),
                                cornerRadius = CornerRadius(5.5f, 5.5f),
                                style = Stroke(width = 1.1f)
                            )
                            drawRoundRect(
                                color = bomSiblingColor,
                                topLeft = Offset(left, top),
                                size = Size(rw, rh),
                                cornerRadius = CornerRadius(5f, 5f),
                                style = Stroke(width = 2.5f)
                            )
                        }
                        else -> {
                            val soldColor = Color(0xFF34D399)
                            drawRoundRect(
                                color = soldColor.copy(alpha = 0.16f * compAlpha),
                                topLeft = Offset(left, top),
                                size = Size(rw, rh),
                                cornerRadius = CornerRadius(5f, 5f)
                            )
                            drawRoundRect(
                                color = soldColor.copy(alpha = compAlpha),
                                topLeft = Offset(left, top),
                                size = Size(rw, rh),
                                cornerRadius = CornerRadius(5f, 5f),
                                style = Stroke(width = 1.4f)
                            )
                        }
                    }
                }

                // Draw Designator text
                if (layers.showDesignators) {
                    val cPt = toScreen(comp.xMil, comp.yMil)
                    val fontPx = (24f * totalScale).coerceIn(8.5f, 24f)
                    if (fontPx >= 8.5f || isFocused) {
                        val effectiveSize = if (isSelected) max(fontPx, 14f) else if (isBomHighlighted) max(fontPx, 12.5f) else fontPx
                        designatorPaint.textSize = effectiveSize
                        designatorPaint.color = when {
                            isSelected -> android.graphics.Color.WHITE
                            isBomHighlighted -> android.graphics.Color.WHITE
                            isSoldered -> android.graphics.Color.argb((255 * compAlpha).toInt(), 110, 231, 183)
                            else -> android.graphics.Color.argb((235 * compAlpha).toInt(), 255, 255, 255)
                        }
                        val label = if (isSoldered) "✓${comp.designator}" else comp.designator
                        val tw = designatorPaint.measureText(label)
                        if (isSelected) {
                            val pillRectTopLeft = Offset(cPt.x - tw / 2f - 6f, cPt.y - effectiveSize * 0.72f)
                            val pillRectSize = Size(tw + 12f, effectiveSize * 1.25f)
                            drawRoundRect(
                                color = selectedColor,
                                topLeft = pillRectTopLeft,
                                size = pillRectSize,
                                cornerRadius = CornerRadius(5f, 5f)
                            )
                            drawRoundRect(
                                color = Color.White,
                                topLeft = pillRectTopLeft,
                                size = pillRectSize,
                                cornerRadius = CornerRadius(5f, 5f),
                                style = Stroke(width = 1.3f)
                            )
                        } else if (isBomHighlighted) {
                            val pillRectTopLeft = Offset(cPt.x - tw / 2f - 5f, cPt.y - effectiveSize * 0.68f)
                            val pillRectSize = Size(tw + 10f, effectiveSize * 1.2f)
                            drawRoundRect(
                                color = Color(0xE6003A47),
                                topLeft = pillRectTopLeft,
                                size = pillRectSize,
                                cornerRadius = CornerRadius(4.5f, 4.5f)
                            )
                            drawRoundRect(
                                color = bomSiblingColor,
                                topLeft = pillRectTopLeft,
                                size = pillRectSize,
                                cornerRadius = CornerRadius(4.5f, 4.5f),
                                style = Stroke(width = 1.2f)
                            )
                        } else if (zoom >= 1.3f) {
                            drawRoundRect(
                                color = Color(0xCC0B1117).copy(alpha = 0.8f * compAlpha),
                                topLeft = Offset(cPt.x - tw / 2f - 4f, cPt.y - effectiveSize * 0.65f),
                                size = Size(tw + 8f, effectiveSize * 1.15f),
                                cornerRadius = CornerRadius(4f, 4f)
                            )
                        }
                        drawIntoCanvas { canvas ->
                            canvas.nativeCanvas.drawText(
                                label,
                                cPt.x,
                                cPt.y + effectiveSize * 0.34f,
                                designatorPaint
                            )
                        }
                    }
                }
            }
        }

        // Bottom-left board dimension & zoom badge
        Text(
            text = String.format(
                Locale.US,
                "%.1f×%.1fmm · %.0f%%%s",
                board.widthMm,
                board.heightMm,
                zoom * 100f,
                if (mirrorHorizontal) " · 镜像" else ""
            ),
            color = Color(0xFFD1D5DB),
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(8.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xAA0B1117))
                .padding(horizontal = 7.dp, vertical = 3.dp)
        )
    }
}

private fun DrawScope.drawWorkbenchGrid() {
    val step = 36f
    val gridColor = Color(0xFF1F2633)
    var x = step
    while (x < size.width) {
        drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 0.7f)
        x += step
    }
    var y = step
    while (y < size.height) {
        drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 0.7f)
        y += step
    }
}

private fun computeFitScale(bounds: PcbBoundsMil, viewW: Float, viewH: Float): Float {
    val pad = 0.86f
    val sx = (viewW * pad) / bounds.widthMil
    val sy = (viewH * pad) / bounds.heightMil
    return min(sx, sy).coerceAtLeast(0.01f)
}

private fun buildScreenPath(
    points: List<com.niimprint.b2pro.model.PcbPoint>,
    toScreen: (Float, Float) -> Offset,
    closeIfNear: Boolean
): Path {
    val path = Path()
    if (points.isEmpty()) return path
    val first = toScreen(points[0].x, points[0].y)
    path.moveTo(first.x, first.y)
    for (i in 1 until points.size) {
        val pt = toScreen(points[i].x, points[i].y)
        path.lineTo(pt.x, pt.y)
    }
    if (closeIfNear && points.size >= 3) {
        path.close()
    }
    return path
}

/**
 * Renders a crisp high-contrast monochrome PCB assembly / silkscreen sticker document
 * suitable for 300 DPI thermal printing on Niimbot B2 Pro (e.g. 40x30mm or 50x30mm).
 */
object PcbLabelDocumentBuilder {

    fun buildAssemblyStickerDocument(
        board: PcbBoard,
        labelWidthMm: Float = 40f,
        labelHeightMm: Float = 30f,
        side: PcbViewSide = PcbViewSide.TOP
    ): LabelDocument {
        // Render crisp monochrome PCB bitmap (left/bottom area)
        val bmpW = 460
        val bmpH = 260
        val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val canvas = AndroidCanvas(bmp)
        canvas.drawColor(android.graphics.Color.WHITE)

        val fitScale = computeFitScale(board.bounds, bmpW.toFloat(), bmpH.toFloat())
        val boardCx = (board.bounds.minX + board.bounds.maxX) / 2f
        val boardCy = (board.bounds.minY + board.bounds.maxY) / 2f
        val cx = bmpW / 2f
        val cy = bmpH / 2f
        val mirror = side == PcbViewSide.BOTTOM

        fun sx(wx: Float) = cx + (wx - boardCx) * fitScale * (if (mirror) -1f else 1f)
        fun sy(wy: Float) = cy - (wy - boardCy) * fitScale

        val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        val padPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = 1.6f
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.BLACK
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textSize = (24f * fitScale).coerceIn(11f, 20f)
        }

        // Board outlines
        board.boardOutlines.forEach { outline ->
            if (outline.points.size >= 2) {
                val p = AndroidPath()
                p.moveTo(sx(outline.points[0].x), sy(outline.points[0].y))
                for (i in 1 until outline.points.size) {
                    p.lineTo(sx(outline.points[i].x), sy(outline.points[i].y))
                }
                p.close()
                canvas.drawPath(p, outlinePaint)
            }
        }

        // Components pads + designators
        board.components.forEach { comp ->
            val show = when (side) {
                PcbViewSide.TOP -> comp.isTopLayer
                PcbViewSide.BOTTOM -> !comp.isTopLayer
                PcbViewSide.BOTH -> true
            }
            if (!show) return@forEach
            val b = board.componentWorldBoundsMil(comp)
            val l = min(sx(b.minX), sx(b.maxX))
            val r = max(sx(b.minX), sx(b.maxX))
            val t = min(sy(b.maxY), sy(b.minY))
            val bt = max(sy(b.maxY), sy(b.minY))
            canvas.drawRect(RectF(l, t, r, bt), padPaint)
            canvas.drawText(comp.designator, (l + r) / 2f, (t + bt) / 2f + textPaint.textSize * 0.35f, textPaint)
        }

        val baos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, baos)
        val pngBytes = baos.toByteArray()
        bmp.recycle()

        val headerText = "${board.title} (${String.format(Locale.US, "%.0f×%.0fmm", board.widthMm, board.heightMm)} · ${board.components.size}件)"
        return LabelDocument(
            name = "PCB丝印_${board.title}",
            widthMm = labelWidthMm,
            heightMm = labelHeightMm,
            category = "PCB装配",
            elements = listOf(
                TextElement(
                    id = "pcb_lbl_title",
                    xMm = 1.5f,
                    yMm = 1f,
                    wMm = labelWidthMm - 3f,
                    hMm = 5f,
                    text = headerText,
                    fontSizePt = 7.5f,
                    bold = true,
                    align = TextAlignMode.CENTER
                ),
                ImageElement(
                    id = "pcb_lbl_map",
                    xMm = 1.5f,
                    yMm = 6f,
                    wMm = labelWidthMm - 3f,
                    hMm = labelHeightMm - 7f,
                    imageBase64 = Base64.encodeToString(pngBytes, Base64.NO_WRAP)
                )
            )
        )
    }
}
