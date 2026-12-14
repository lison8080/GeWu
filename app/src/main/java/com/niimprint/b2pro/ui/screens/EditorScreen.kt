package com.niimprint.b2pro.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.NoteAdd
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CropSquare
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.EmojiSymbols
import androidx.compose.material.icons.rounded.FlipToFront
import androidx.compose.material.icons.rounded.FormatBold
import androidx.compose.material.icons.rounded.FormatItalic
import androidx.compose.material.icons.rounded.FormatUnderlined
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.InvertColors
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Rotate90DegreesCw
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.ViewWeek
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.niimprint.b2pro.model.BarcodeElement
import com.niimprint.b2pro.model.BarcodeFormat
import com.niimprint.b2pro.model.IconElement
import com.niimprint.b2pro.model.ImageElement
import com.niimprint.b2pro.model.LabelDocument
import com.niimprint.b2pro.model.LabelElement
import com.niimprint.b2pro.model.LabelIconKind
import com.niimprint.b2pro.model.QrCodeElement
import com.niimprint.b2pro.model.QrEccLevel
import com.niimprint.b2pro.model.ShapeElement
import com.niimprint.b2pro.model.ShapeKind
import com.niimprint.b2pro.model.TableElement
import com.niimprint.b2pro.model.TextAlignMode
import com.niimprint.b2pro.model.TextElement
import com.niimprint.b2pro.protocol.DitherMode
import com.niimprint.b2pro.render.LabelRenderer
import com.niimprint.b2pro.ui.PrinterAppViewModel
import com.niimprint.b2pro.ui.components.IosActionChip
import com.niimprint.b2pro.ui.components.IosGroupedSection
import com.niimprint.b2pro.ui.components.IosHairlineDivider
import com.niimprint.b2pro.ui.components.IosPrimaryButton
import com.niimprint.b2pro.ui.components.IosSegmentedControl
import com.niimprint.b2pro.ui.components.IosSettingsRow
import com.niimprint.b2pro.ui.components.IosStepper
import com.niimprint.b2pro.ui.components.IosSwitch
import com.niimprint.b2pro.ui.components.IosTextField
import com.niimprint.b2pro.ui.theme.IosTheme
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun EditorScreen(
    vm: PrinterAppViewModel,
    onPickImage: () -> Unit
) {
    val c = IosTheme.colors
    val doc by vm.document.collectAsState()
    val selectedId by vm.selectedElementId.collectAsState()
    val simulateThermal by vm.simulateThermalPreview.collectAsState()
    val printConfig by vm.printConfig.collectAsState()
    val canUndo by vm.canUndo.collectAsState()
    val canRedo by vm.canRedo.collectAsState()

    val selectedElement = remember(doc.elements, selectedId) {
        doc.elements.firstOrNull { it.id == selectedId }
    }

    var showSaveDialog by remember { mutableStateOf(false) }
    var saveNameDraft by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.groupedBackground)
            .verticalScroll(rememberScrollState())
            .padding(bottom = 24.dp)
    ) {
        // 1. Compact iOS Toolbar Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (selectedElement != null) {
                IosActionChip(
                    label = "删除",
                    icon = Icons.Rounded.DeleteOutline,
                    tint = c.red,
                    onClick = { vm.deleteSelectedElement() }
                )
            }
            IosActionChip(
                label = "撤销",
                icon = Icons.AutoMirrored.Rounded.Undo,
                tint = if (canUndo) c.primaryText else c.tertiaryText,
                onClick = { if (canUndo) vm.undo() }
            )
            IosActionChip(
                label = "重做",
                icon = Icons.AutoMirrored.Rounded.Redo,
                tint = if (canRedo) c.primaryText else c.tertiaryText,
                onClick = { if (canRedo) vm.redo() }
            )
            IosActionChip(
                label = "${doc.widthMm.roundToInt()}×${doc.heightMm.roundToInt()}mm",
                icon = Icons.Rounded.AspectRatio,
                tint = c.blue,
                onClick = { vm.setShowSizeSheet(true) }
            )
            IosActionChip(
                label = if (simulateThermal) "热敏预览" else "模拟热敏",
                icon = Icons.Rounded.Visibility,
                selected = simulateThermal,
                onClick = { vm.toggleThermalPreview() }
            )
            IosActionChip(
                label = "存模板",
                icon = Icons.Rounded.BookmarkAdd,
                onClick = {
                    saveNameDraft = doc.name
                    showSaveDialog = true
                }
            )
            IosActionChip(
                label = "新建",
                icon = Icons.AutoMirrored.Rounded.NoteAdd,
                onClick = { vm.createBlankLabel(doc.widthMm, doc.heightMm) }
            )
        }

        // 2. Interactive Label Studio Canvas
        InteractiveLabelCanvas(
            doc = doc,
            selectedId = selectedId,
            simulateThermal = simulateThermal,
            ditherMode = printConfig.ditherMode,
            threshold = printConfig.threshold,
            onSelectElement = { vm.selectElement(it) },
            onMoveElement = { id, newX, newY ->
                vm.updateElement(id, recordUndo = false) { it.moveTo(newX, newY) }
            },
            onResizeElement = { id, newW, newH ->
                vm.updateElement(id, recordUndo = false) { it.resizeTo(newW, newH) }
            },
            onDeleteSelected = { vm.deleteSelectedElement() }
        )

        Spacer(Modifier.height(10.dp))

        // 3. iOS Element Insertion Dock
        ElementInsertDock(
            onAddText = { vm.addTextElement() },
            onAddQr = { vm.addQrElement() },
            onAddBarcode = { vm.addBarcodeElement() },
            onAddImage = onPickImage,
            onAddDate = { vm.addDateTimeElement() },
            onAddIcon = { vm.addIconElement() },
            onAddShape = { vm.addShapeElement() },
            onAddTable = { vm.addTableElement() }
        )

        Spacer(Modifier.height(12.dp))

        // 4. Primary Print CTA or Selected Element Inspector
        if (selectedElement != null) {
            SelectedElementInspector(
                element = selectedElement,
                vm = vm
            )
        } else {
            Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                IosGroupedSection(
                    title = "当前标签",
                    footer = "提示：点击画布元素可拖动位置、拖拽右下角蓝点缩放，支持 {N} 序列号占位符用于批量打印。"
                ) {
                    IosSettingsRow(
                        title = "标签名称",
                        value = doc.name,
                        showChevron = true,
                        onClick = {
                            saveNameDraft = doc.name
                            showSaveDialog = true
                        }
                    )
                    IosHairlineDivider()
                    IosSettingsRow(
                        title = "尺寸与分辨率",
                        value = "${doc.widthMm.roundToInt()} × ${doc.heightMm.roundToInt()} mm · 300 DPI",
                        showChevron = true,
                        onClick = { vm.setShowSizeSheet(true) }
                    )
                    IosHairlineDivider()
                    IosSettingsRow(
                        title = "元素数量",
                        value = "${doc.elements.size} 个图层"
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        // 5. Big iOS Print Button
        Box(modifier = Modifier.padding(horizontal = 16.dp)) {
            IosPrimaryButton(
                text = "打印当前标签",
                icon = Icons.Rounded.Print,
                onClick = { vm.sendEditorDocToPrint() }
            )
        }
    }

    if (showSaveDialog) {
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            containerColor = c.cardBackground,
            title = {
                Text("保存到我的模板", color = c.primaryText, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            },
            text = {
                IosTextField(
                    value = saveNameDraft,
                    onValueChange = { saveNameDraft = it },
                    placeholder = "输入模板名称…"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.saveCurrentAsTemplate(saveNameDraft.ifBlank { "未命名标签" })
                    showSaveDialog = false
                }) {
                    Text("保存", color = c.blue, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSaveDialog = false }) {
                    Text("取消", color = c.secondaryText)
                }
            }
        )
    }
}

@Composable
private fun InteractiveLabelCanvas(
    doc: LabelDocument,
    selectedId: String?,
    simulateThermal: Boolean,
    ditherMode: DitherMode,
    threshold: Int,
    onSelectElement: (String?) -> Unit,
    onMoveElement: (String, Float, Float) -> Unit,
    onResizeElement: (String, Float, Float) -> Unit,
    onDeleteSelected: () -> Unit
) {
    val c = IosTheme.colors
    val density = LocalDensity.current

    val previewBitmap = remember(doc, simulateThermal, ditherMode, threshold) {
        LabelRenderer.renderPreview(
            doc = doc,
            targetWidthPx = 720,
            simulateThermal = simulateThermal,
            ditherMode = ditherMode,
            threshold = threshold
        ).asImageBitmap()
    }

    var snapX by remember { mutableStateOf(false) }
    var snapY by remember { mutableStateOf(false) }
    var activeGestureLabel by remember { mutableStateOf<String?>(null) }
    val latestDoc by rememberUpdatedState(doc)
    val latestOnMove by rememberUpdatedState(onMoveElement)
    val latestOnResize by rememberUpdatedState(onResizeElement)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(c.canvasMat)
            .padding(vertical = 20.dp, horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        val maxWdp = maxWidth
        val maxHdp = 240.dp
        val aspect = doc.widthMm / doc.heightMm
        val canvasWdp = if (maxWdp / aspect <= maxHdp) maxWdp else maxHdp * aspect
        val canvasHdp = canvasWdp / aspect

        val canvasWpx = with(density) { canvasWdp.toPx() }
        val canvasHpx = with(density) { canvasHdp.toPx() }
        val pxPerMmX = canvasWpx / doc.widthMm
        val pxPerMmY = canvasHpx / doc.heightMm

        fun visualBoundsMm(el: LabelElement): FloatArray {
            val rotated = (el.rotationDeg % 180) != 0
            val vw = if (rotated) el.hMm else el.wMm
            val vh = if (rotated) el.wMm else el.hMm
            val cx = el.xMm + el.wMm / 2f
            val cy = el.yMm + el.hMm / 2f
            return floatArrayOf(cx - vw / 2f, cy - vh / 2f, vw, vh)
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // Outer unclipped container so the corner resize handle stays fully touchable even at canvas edges!
            Box(modifier = Modifier.size(canvasWdp, canvasHdp)) {
                // Paper surface (clipped to rounded corners)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .shadow(10.dp, RoundedCornerShape(10.dp), ambientColor = Color.Black.copy(alpha = 0.16f))
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White)
                        .pointerInput(pxPerMmX, pxPerMmY) {
                            detectTapGestures { offset ->
                                val tapXmm = offset.x / pxPerMmX
                                val tapYmm = offset.y / pxPerMmY
                                val hit = latestDoc.elements.lastOrNull { el ->
                                    val b = visualBoundsMm(el)
                                    tapXmm in (b[0] - 1.5f)..(b[0] + b[2] + 1.5f) &&
                                        tapYmm in (b[1] - 1.5f)..(b[1] + b[3] + 1.5f)
                                }
                                onSelectElement(hit?.id)
                            }
                        }
                ) {
                    Image(
                        bitmap = previewBitmap,
                        contentDescription = "标签画布预览",
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier.fillMaxSize()
                    )

                    // Magnetic center snap guide lines
                    if (snapX || snapY) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                            if (snapX) {
                                drawLine(
                                    color = Color(0xFF007AFF),
                                    start = Offset(size.width / 2f, 0f),
                                    end = Offset(size.width / 2f, size.height),
                                    strokeWidth = 2f,
                                    pathEffect = dash
                                )
                            }
                            if (snapY) {
                                drawLine(
                                    color = Color(0xFF007AFF),
                                    start = Offset(0f, size.height / 2f),
                                    end = Offset(size.width, size.height / 2f),
                                    strokeWidth = 2f,
                                    pathEffect = dash
                                )
                            }
                        }
                    }
                }

                // Active element selection box + unclipped 40dp bottom-right resize handle
                val active = doc.elements.firstOrNull { it.id == selectedId }
                if (active != null) {
                    val b = visualBoundsMm(active)
                    val leftPx = (b[0] * pxPerMmX).roundToInt()
                    val topPx = (b[1] * pxPerMmY).roundToInt()
                    val visWpx = (b[2] * pxPerMmX).roundToInt()
                    val visHpx = (b[3] * pxPerMmY).roundToInt()
                    val wDp = with(density) { visWpx.toDp() }
                    val hDp = with(density) { visHpx.toDp() }

                    // 1. Move box (tracks accumulated delta from drag start -> zero jitter!)
                    Box(
                        modifier = Modifier
                            .offset { IntOffset(leftPx, topPx) }
                            .size(wDp, hDp)
                            .border(1.6.dp, c.blue, RoundedCornerShape(4.dp))
                            .pointerInput(active.id, pxPerMmX, pxPerMmY) {
                                var startX = 0f
                                var startY = 0f
                                var accX = 0f
                                var accY = 0f
                                detectDragGestures(
                                    onDragStart = {
                                        val cur = latestDoc.elements.firstOrNull { it.id == active.id }
                                        if (cur != null) {
                                            startX = cur.xMm
                                            startY = cur.yMm
                                        }
                                        accX = 0f
                                        accY = 0f
                                    },
                                    onDragEnd = {
                                        snapX = false
                                        snapY = false
                                        activeGestureLabel = null
                                    },
                                    onDragCancel = {
                                        snapX = false
                                        snapY = false
                                        activeGestureLabel = null
                                    }
                                ) { change, dragAmount ->
                                    change.consume()
                                    val cur = latestDoc.elements.firstOrNull { it.id == active.id } ?: return@detectDragGestures
                                    accX += dragAmount.x / pxPerMmX
                                    accY += dragAmount.y / pxPerMmY
                                    var nx = (startX + accX).coerceIn(-3f, latestDoc.widthMm - cur.wMm + 3f)
                                    var ny = (startY + accY).coerceIn(-3f, latestDoc.heightMm - cur.hMm + 3f)

                                    val centerX = (latestDoc.widthMm - cur.wMm) / 2f
                                    val centerY = (latestDoc.heightMm - cur.hMm) / 2f
                                    snapX = abs(nx - centerX) < 0.7f
                                    snapY = abs(ny - centerY) < 0.7f
                                    if (snapX) nx = centerX
                                    if (snapY) ny = centerY

                                    activeGestureLabel = "X ${"%.1f".format(nx)} · Y ${"%.1f".format(ny)} mm"
                                    latestOnMove(active.id, nx, ny)
                                }
                            }
                    )

                    // 2. Top-right red iOS X delete button right on the selected element (unclipped 38dp touch target)
                    val delTouchSizePx = with(density) { 38.dp.roundToPx() }
                    val delLeftPx = leftPx + visWpx - delTouchSizePx / 2
                    val delTopPx = topPx - delTouchSizePx / 2

                    Box(
                        modifier = Modifier
                            .offset { IntOffset(delLeftPx, delTopPx) }
                            .size(38.dp)
                            .clickable(onClick = onDeleteSelected),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .shadow(4.dp, CircleShape)
                                .clip(CircleShape)
                                .background(c.red)
                                .border(2.dp, Color.White, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Rounded.Close,
                                contentDescription = "删除选中元素",
                                tint = Color.White,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }

                    // 3. Generous 42dp sibling touch handle centered on bottom-right corner (never clipped!)
                    val handleTouchSizePx = with(density) { 42.dp.roundToPx() }
                    val handleLeftPx = leftPx + visWpx - handleTouchSizePx / 2
                    val handleTopPx = topPx + visHpx - handleTouchSizePx / 2

                    Box(
                        modifier = Modifier
                            .offset { IntOffset(handleLeftPx, handleTopPx) }
                            .size(42.dp)
                            .pointerInput(active.id, pxPerMmX, pxPerMmY) {
                                var startW = 0f
                                var startH = 0f
                                var rotated = false
                                var accX = 0f
                                var accY = 0f
                                detectDragGestures(
                                    onDragStart = {
                                        val cur = latestDoc.elements.firstOrNull { it.id == active.id }
                                        if (cur != null) {
                                            startW = cur.wMm
                                            startH = cur.hMm
                                            rotated = (cur.rotationDeg % 180) != 0
                                        }
                                        accX = 0f
                                        accY = 0f
                                    },
                                    onDragEnd = { activeGestureLabel = null },
                                    onDragCancel = { activeGestureLabel = null }
                                ) { change, dragAmount ->
                                    change.consume()
                                    accX += dragAmount.x / pxPerMmX
                                    accY += dragAmount.y / pxPerMmY
                                    // Map visual drag delta into element's local (w, h) even when rotated 90°/270°
                                    val targetW = if (rotated) {
                                        (startW + accY).coerceIn(3f, latestDoc.heightMm * 1.4f)
                                    } else {
                                        (startW + accX).coerceIn(3f, latestDoc.widthMm * 1.4f)
                                    }
                                    val targetH = if (rotated) {
                                        (startH + accX).coerceIn(2f, latestDoc.widthMm * 1.4f)
                                    } else {
                                        (startH + accY).coerceIn(2f, latestDoc.heightMm * 1.4f)
                                    }
                                    activeGestureLabel = "${"%.1f".format(targetW)} × ${"%.1f".format(targetH)} mm"
                                    latestOnResize(active.id, targetW, targetH)
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .shadow(4.dp, CircleShape)
                                .clip(CircleShape)
                                .background(c.blue)
                                .border(2.dp, Color.White, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Rounded.OpenInFull,
                                contentDescription = "缩放大小",
                                tint = Color.White,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Text(
                text = activeGestureLabel
                    ?: ("${doc.widthMm.roundToInt()} × ${doc.heightMm.roundToInt()} mm · 300 DPI" +
                        if (simulateThermal) " · 热敏点阵模拟" else ""),
                color = if (activeGestureLabel != null) c.blue else c.secondaryText,
                fontSize = 11.5.sp,
                fontWeight = if (activeGestureLabel != null) FontWeight.SemiBold else FontWeight.Medium
            )
        }
    }
}

private data class DockTool(val label: String, val icon: ImageVector, val color: Color, val onClick: () -> Unit)

@Composable
private fun ElementInsertDock(
    onAddText: () -> Unit,
    onAddQr: () -> Unit,
    onAddBarcode: () -> Unit,
    onAddImage: () -> Unit,
    onAddDate: () -> Unit,
    onAddIcon: () -> Unit,
    onAddShape: () -> Unit,
    onAddTable: () -> Unit
) {
    val c = IosTheme.colors
    val tools = listOf(
        DockTool("文字", Icons.Rounded.TextFields, c.blue, onAddText),
        DockTool("二维码", Icons.Rounded.QrCode2, c.indigo, onAddQr),
        DockTool("条形码", Icons.Rounded.ViewWeek, Color(0xFF1C1C1E), onAddBarcode),
        DockTool("图片", Icons.Rounded.AddPhotoAlternate, c.green, onAddImage),
        DockTool("日期", Icons.Rounded.Schedule, c.orange, onAddDate),
        DockTool("图标", Icons.Rounded.EmojiSymbols, c.purple, onAddIcon),
        DockTool("边框线", Icons.Rounded.CropSquare, c.teal, onAddShape),
        DockTool("表格", Icons.Rounded.GridOn, c.red, onAddTable)
    )

    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(tools) { tool ->
            Column(
                modifier = Modifier
                    .width(62.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(c.cardBackground)
                    .clickable(onClick = tool.onClick)
                    .padding(vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(tool.color.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(tool.icon, contentDescription = tool.label, tint = tool.color, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.height(5.dp))
                Text(tool.label, color = c.primaryText, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun SelectedElementInspector(
    element: LabelElement,
    vm: PrinterAppViewModel
) {
    val c = IosTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Quick transform strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IosActionChip("删除", Icons.Rounded.DeleteOutline, tint = c.red, onClick = { vm.deleteSelectedElement() })
            IosActionChip("居中", Icons.Rounded.CenterFocusStrong, onClick = { vm.centerSelectedElement() })
            IosActionChip("旋转90°", Icons.Rounded.Rotate90DegreesCw, onClick = {
                vm.updateElement(element.id) { it.rotateBy90() }
            })
            IosActionChip("复制", Icons.Rounded.ContentCopy, onClick = { vm.duplicateSelectedElement() })
            IosActionChip("置顶", Icons.Rounded.FlipToFront, onClick = { vm.bringSelectedToFront() })
        }

        // Precise W x H size sliders (works alongside smooth corner drag)
        val doc by vm.document.collectAsState()
        val isSquare = element is QrCodeElement || element is IconElement
        IosGroupedSection(title = "尺寸微调 (${"%.1f".format(element.wMm)} × ${"%.1f".format(element.hMm)} mm)") {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (isSquare) "边长" else "宽度",
                        color = c.secondaryText,
                        fontSize = 13.sp,
                        modifier = Modifier.width(44.dp)
                    )
                    Slider(
                        value = element.wMm.coerceIn(3f, maxOf(doc.widthMm, doc.heightMm)),
                        onValueChange = { nw ->
                            vm.updateElement(element.id, recordUndo = false) { it.resizeTo(nw, it.hMm) }
                        },
                        valueRange = 3f..maxOf(doc.widthMm, doc.heightMm),
                        colors = SliderDefaults.colors(thumbColor = c.blue, activeTrackColor = c.blue),
                        modifier = Modifier.weight(1f)
                    )
                    Text("${"%.1f".format(element.wMm)}mm", color = c.primaryText, fontSize = 12.sp, modifier = Modifier.width(46.dp))
                }
                if (!isSquare) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("高度", color = c.secondaryText, fontSize = 13.sp, modifier = Modifier.width(44.dp))
                        Slider(
                            value = element.hMm.coerceIn(2f, maxOf(doc.widthMm, doc.heightMm)),
                            onValueChange = { nh ->
                                vm.updateElement(element.id, recordUndo = false) { it.resizeTo(it.wMm, nh) }
                            },
                            valueRange = 2f..maxOf(doc.widthMm, doc.heightMm),
                            colors = SliderDefaults.colors(thumbColor = c.blue, activeTrackColor = c.blue),
                            modifier = Modifier.weight(1f)
                        )
                        Text("${"%.1f".format(element.hMm)}mm", color = c.primaryText, fontSize = 12.sp, modifier = Modifier.width(46.dp))
                    }
                }
            }
            IosHairlineDivider()
            // 0.5mm precision nudge pad for fine alignment
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "位置微调 (0.5mm)",
                    color = c.secondaryText,
                    fontSize = 12.5.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NudgeButton(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "左移") { vm.nudgeSelectedElement(-0.5f, 0f) }
                    NudgeButton(Icons.Rounded.KeyboardArrowUp, "上移") { vm.nudgeSelectedElement(0f, -0.5f) }
                    NudgeButton(Icons.Rounded.KeyboardArrowDown, "下移") { vm.nudgeSelectedElement(0f, 0.5f) }
                    NudgeButton(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "右移") { vm.nudgeSelectedElement(0.5f, 0f) }
                }
            }
        }

        // Element-specific iOS grouped inspector
        when (element) {
            is TextElement -> TextInspector(element, vm)
            is QrCodeElement -> QrInspector(element, vm)
            is BarcodeElement -> BarcodeInspector(element, vm)
            is ImageElement -> ImageInspector(element, vm)
            is ShapeElement -> ShapeInspector(element, vm)
            is IconElement -> IconInspector(element, vm)
            is TableElement -> TableInspector(element, vm)
        }
    }
}

@Composable
private fun TextInspector(el: TextElement, vm: PrinterAppViewModel) {
    val c = IosTheme.colors
    IosGroupedSection(title = "文字属性") {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            IosTextField(
                value = el.text,
                onValueChange = { txt -> vm.updateElement(el.id, recordUndo = false) { el.copy(text = txt) } },
                placeholder = "输入标签内容（支持 {N} 批量变量）",
                singleLine = false,
                minLines = 2
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("字号 ${el.fontSizePt.roundToInt()} pt", color = c.secondaryText, fontSize = 13.sp, modifier = Modifier.width(74.dp))
                Slider(
                    value = el.fontSizePt,
                    onValueChange = { v -> vm.updateElement(el.id, recordUndo = false) { el.copy(fontSizePt = v) } },
                    valueRange = 5f..32f,
                    colors = SliderDefaults.colors(thumbColor = c.blue, activeTrackColor = c.blue),
                    modifier = Modifier.weight(1f)
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IosActionChip("加粗", Icons.Rounded.FormatBold, selected = el.bold) {
                    vm.updateElement(el.id) { el.copy(bold = !el.bold) }
                }
                IosActionChip("斜体", Icons.Rounded.FormatItalic, selected = el.italic) {
                    vm.updateElement(el.id) { el.copy(italic = !el.italic) }
                }
                IosActionChip("下划线", Icons.Rounded.FormatUnderlined, selected = el.underline) {
                    vm.updateElement(el.id) { el.copy(underline = !el.underline) }
                }
                IosActionChip("反白", Icons.Rounded.InvertColors, selected = el.inverted) {
                    vm.updateElement(el.id) { el.copy(inverted = !el.inverted) }
                }
            }

            IosSegmentedControl(
                items = TextAlignMode.entries.map { it.labelZh },
                selectedIndex = TextAlignMode.entries.indexOf(el.align),
                onSelect = { idx ->
                    vm.updateElement(el.id) { el.copy(align = TextAlignMode.entries[idx]) }
                }
            )
        }
    }
}

@Composable
private fun QrInspector(el: QrCodeElement, vm: PrinterAppViewModel) {
    val c = IosTheme.colors
    IosGroupedSection(title = "二维码属性", footer = "支持网址、中文文本、Wi-Fi 配网串及批量变量 {N}。") {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            IosTextField(
                value = el.content,
                onValueChange = { v -> vm.updateElement(el.id, recordUndo = false) { el.copy(content = v) } },
                placeholder = "输入二维码内容",
                singleLine = false,
                minLines = 2
            )
            IosTextField(
                value = el.centerLabel,
                onValueChange = { v -> vm.updateElement(el.id, recordUndo = false) { el.copy(centerLabel = v) } },
                placeholder = "二维码中心文字（可选，如格号 4，自动开启 H 级 30% 纠错）"
            )
            Text("纠错等级", color = c.secondaryText, fontSize = 13.sp)
            IosSegmentedControl(
                items = QrEccLevel.entries.map { it.labelZh },
                selectedIndex = QrEccLevel.entries.indexOf(el.eccLevel),
                onSelect = { idx -> vm.updateElement(el.id) { el.copy(eccLevel = QrEccLevel.entries[idx]) } }
            )
        }
    }
}

@Composable
private fun BarcodeInspector(el: BarcodeElement, vm: PrinterAppViewModel) {
    val c = IosTheme.colors
    IosGroupedSection(title = "条形码属性") {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            IosTextField(
                value = el.content,
                onValueChange = { v -> vm.updateElement(el.id, recordUndo = false) { el.copy(content = v) } },
                placeholder = "输入数字或字母（EAN-13 输入 12 位自动校验）"
            )
            IosSegmentedControl(
                items = BarcodeFormat.entries.map { it.labelZh },
                selectedIndex = BarcodeFormat.entries.indexOf(el.format),
                onSelect = { idx -> vm.updateElement(el.id) { el.copy(format = BarcodeFormat.entries[idx]) } }
            )
        }
        IosHairlineDivider()
        IosSettingsRow(
            title = "底部显示编号文字",
            trailing = {
                IosSwitch(checked = el.showText, onCheckedChange = { checked ->
                    vm.updateElement(el.id) { el.copy(showText = checked) }
                })
            }
        )
    }
}

@Composable
private fun ImageInspector(el: ImageElement, vm: PrinterAppViewModel) {
    val c = IosTheme.colors
    IosGroupedSection(title = "图片热敏优化", footer = "打印人物照片推荐「照片抖动」或「B2 Pro 灰度」，Logo 线稿推荐「锐利黑白」。") {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            IosSegmentedControl(
                items = DitherMode.entries.map { it.labelZh },
                selectedIndex = DitherMode.entries.indexOf(el.ditherMode),
                onSelect = { idx -> vm.updateElement(el.id) { el.copy(ditherMode = DitherMode.entries[idx]) } }
            )
            if (el.ditherMode != DitherMode.GRAYSCALE_16) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("黑度阈值 ${el.threshold}", color = c.secondaryText, fontSize = 13.sp, modifier = Modifier.width(86.dp))
                    Slider(
                        value = el.threshold.toFloat(),
                        onValueChange = { v -> vm.updateElement(el.id, recordUndo = false) { el.copy(threshold = v.roundToInt()) } },
                        valueRange = 40f..220f,
                        colors = SliderDefaults.colors(thumbColor = c.blue, activeTrackColor = c.blue),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun ShapeInspector(el: ShapeElement, vm: PrinterAppViewModel) {
    val c = IosTheme.colors
    IosGroupedSection(title = "图形与线条") {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            IosSegmentedControl(
                items = ShapeKind.entries.map { it.labelZh },
                selectedIndex = ShapeKind.entries.indexOf(el.kind),
                onSelect = { idx -> vm.updateElement(el.id) { el.copy(kind = ShapeKind.entries[idx]) } }
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("线宽 ${"%.2f".format(el.strokeWidthMm)}mm", color = c.secondaryText, fontSize = 13.sp, modifier = Modifier.width(92.dp))
                Slider(
                    value = el.strokeWidthMm,
                    onValueChange = { v -> vm.updateElement(el.id, recordUndo = false) { el.copy(strokeWidthMm = v) } },
                    valueRange = 0.15f..1.5f,
                    colors = SliderDefaults.colors(thumbColor = c.blue, activeTrackColor = c.blue),
                    modifier = Modifier.weight(1f)
                )
            }
        }
        if (el.kind != ShapeKind.LINE && el.kind != ShapeKind.DASHED_LINE) {
            IosHairlineDivider()
            IosSettingsRow(
                title = "纯黑填充",
                trailing = {
                    IosSwitch(checked = el.filled, onCheckedChange = { f ->
                        vm.updateElement(el.id) { el.copy(filled = f) }
                    })
                }
            )
        }
    }
}

@Composable
private fun IconInspector(el: IconElement, vm: PrinterAppViewModel) {
    val c = IosTheme.colors
    IosGroupedSection(title = "选择矢量图标") {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LabelIconKind.entries.chunked(5).forEach { rowItems ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    rowItems.forEach { kind ->
                        val selected = kind == el.icon
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) c.blue.copy(alpha = 0.16f) else c.tertiaryFill)
                                .border(
                                    width = if (selected) 1.dp else 0.5.dp,
                                    color = if (selected) c.blue else c.separator.copy(alpha = 0.5f),
                                    shape = RoundedCornerShape(10.dp)
                                )
                                .clickable { vm.updateElement(el.id) { el.copy(icon = kind) } }
                                .padding(vertical = 9.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = kind.labelZh,
                                color = if (selected) c.blue else c.primaryText,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                            )
                        }
                    }
                    repeat(5 - rowItems.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun TableInspector(el: TableElement, vm: PrinterAppViewModel) {
    val c = IosTheme.colors
    IosGroupedSection(title = "表格设置") {
        IosSettingsRow(
            title = "行数",
            trailing = {
                IosStepper(el.rows, 1, 6, onValueChange = { r ->
                    vm.updateElement(el.id) { el.withGridSize(r, el.cols) }
                })
            }
        )
        IosHairlineDivider()
        IosSettingsRow(
            title = "列数",
            trailing = {
                IosStepper(el.cols, 1, 4, onValueChange = { cols ->
                    vm.updateElement(el.id) { el.withGridSize(el.rows, cols) }
                })
            }
        )
        IosHairlineDivider()
        IosSettingsRow(
            title = "表头 / 首列加粗",
            trailing = {
                IosSwitch(checked = el.headerBold, onCheckedChange = { b ->
                    vm.updateElement(el.id) { el.copy(headerBold = b) }
                })
            }
        )
        IosHairlineDivider()
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("单元格内容", color = c.secondaryText, fontSize = 12.5.sp)
            for (r in 0 until el.rows) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (col in 0 until el.cols) {
                        IosTextField(
                            value = el.cellText(r, col),
                            onValueChange = { v ->
                                vm.updateElement(el.id, recordUndo = false) { el.withCell(r, col, v) }
                            },
                            placeholder = "R${r + 1}C${col + 1}",
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NudgeButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit
) {
    val c = IosTheme.colors
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(c.secondaryFill)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = description, tint = c.primaryText, modifier = Modifier.size(19.dp))
    }
}
