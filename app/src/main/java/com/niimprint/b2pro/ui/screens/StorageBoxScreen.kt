package com.niimprint.b2pro.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallSplit
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material.icons.rounded.ViewColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.niimprint.b2pro.model.BoxLabelTemplate
import com.niimprint.b2pro.model.LcscMaterialSlot
import com.niimprint.b2pro.model.LcscQrCodec
import com.niimprint.b2pro.model.LcscQuadSheet
import com.niimprint.b2pro.model.MaterialLabelTemplate
import com.niimprint.b2pro.model.StorageBox
import com.niimprint.b2pro.model.StoredMaterial
import java.util.Locale
import com.niimprint.b2pro.render.LabelRenderer
import com.niimprint.b2pro.ui.PrinterAppViewModel
import com.niimprint.b2pro.ui.components.BoxGridVisualizer
import com.niimprint.b2pro.ui.components.IosActionChip
import com.niimprint.b2pro.ui.components.IosGroupedSection
import com.niimprint.b2pro.ui.components.IosHairlineDivider
import com.niimprint.b2pro.ui.components.IosPrimaryButton
import com.niimprint.b2pro.ui.components.IosSearchBar
import com.niimprint.b2pro.ui.components.IosSecondaryButton
import com.niimprint.b2pro.ui.components.IosSegmentedControl
import com.niimprint.b2pro.ui.components.IosSettingsRow
import com.niimprint.b2pro.ui.components.IosSheetHandle
import com.niimprint.b2pro.ui.components.IosStepper
import com.niimprint.b2pro.ui.components.IosSwitch
import com.niimprint.b2pro.ui.components.IosTextField
import com.niimprint.b2pro.ui.theme.IosTheme

@Composable
fun StorageBoxScreen(
    vm: PrinterAppViewModel,
    scannedBoxCodeEvent: Pair<Long, String>?,
    onConsumeScannedBoxCode: () -> Unit,
    scannedCellMaterialEvent: Pair<Long, String>?,
    onConsumeScannedCellMaterial: () -> Unit,
    onRequestScanBoxLookup: () -> Unit,
    onRequestScanBoxCodeForNew: () -> Unit,
    onRequestScanMaterialForCell: () -> Unit
) {
    val c = IosTheme.colors
    val boxes by vm.storageBoxes.collectAsState()
    val inspectedBoxId by vm.inspectedBoxId.collectAsState()
    val highlightedCellId by vm.highlightedCellId.collectAsState()

    var searchQuery by remember { mutableStateOf("") }
    var showCreateBoxSheet by remember { mutableStateOf(false) }
    var createBoxCodeDraft by remember { mutableStateOf("") }

    LaunchedEffect(scannedBoxCodeEvent?.first) {
        if (scannedBoxCodeEvent != null) {
            val parsed = LcscQrCodec.parse(scannedBoxCodeEvent.second)
            createBoxCodeDraft = parsed.boxCode ?: scannedBoxCodeEvent.second.trim()
            onConsumeScannedBoxCode()
        }
    }

    val searchMatches = remember(boxes, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) emptyList()
        else boxes.flatMap { box ->
            box.cells.flatMap { cell ->
                cell.items.filter {
                    it.pm.contains(q, ignoreCase = true) ||
                        it.pc.contains(q, ignoreCase = true) ||
                        it.note.contains(q, ignoreCase = true)
                }.map { item -> Triple(box, cell, item) }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.groupedBackground)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 0. iOS Compact Inventory Stats Bar
        val totalCells = boxes.sumOf { it.cells.size }
        val occupiedCells = boxes.sumOf { it.occupiedCellsCount }
        val totalMaterials = boxes.sumOf { it.totalMaterialsCount }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(c.cardBackground)
                .padding(vertical = 11.dp, horizontal = 12.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            BoxStatColumn("物料盒", "${boxes.size}", c.blue)
            BoxStatColumn("已用格位", "$occupiedCells/$totalCells", c.green)
            BoxStatColumn("库存物料", "$totalMaterials 种", c.orange)
        }

        // 1. Global Material Search across all boxes + quick box-code scan
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IosSearchBar(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = "搜索所有盒子里的物料型号 / 备注",
                modifier = Modifier.weight(1f)
            )
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(c.blue.copy(alpha = 0.14f))
                    .clickable(onClick = onRequestScanBoxLookup),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Rounded.QrCodeScanner,
                    contentDescription = "扫盒码查物料",
                    tint = c.blue,
                    modifier = Modifier.size(21.dp)
                )
            }
        }

        if (searchQuery.isNotBlank()) {
            IosGroupedSection(title = "搜索结果 (${searchMatches.size})") {
                if (searchMatches.isEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                        Text("未在任何盒子中找到「$searchQuery」", color = c.tertiaryText, fontSize = 14.sp)
                    }
                } else {
                    searchMatches.forEachIndexed { idx, (box, cell, item) ->
                        IosSettingsRow(
                            title = item.pm,
                            subtitle = "${box.name} (${box.boxCode}) · 格位 ${cell.label}" +
                                if (item.note.isNotBlank()) " · ${item.note}" else "",
                            icon = Icons.Rounded.Inventory2,
                            iconTint = c.green,
                            showChevron = true,
                            onClick = { vm.setInspectedBox(box.id, cell.id) }
                        )
                        if (idx < searchMatches.lastIndex) IosHairlineDivider(startIndent = 58.dp)
                    }
                }
            }
        }

        // 2. Storage Box List
        IosGroupedSection(
            title = "我的物料盒 (${boxes.size})",
            titleTrailing = {
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(c.blue.copy(alpha = 0.14f))
                        .clickable {
                            createBoxCodeDraft = "BOX${(boxes.size + 1).toString().padStart(2, '0')}"
                            showCreateBoxSheet = true
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.Add,
                        contentDescription = "新建盒子",
                        tint = c.blue,
                        modifier = Modifier.size(17.dp)
                    )
                }
            },
        ) {
            if (boxes.isEmpty()) {
                Box(modifier = Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                    Text("还没有物料盒，点击标题右侧的「+」开始", color = c.tertiaryText, fontSize = 14.sp)
                }
            } else {
                boxes.forEachIndexed { idx, box ->
                    val bigCount = box.cells.count { it.isBigCell }
                    val occupancyText = buildString {
                        append("${box.occupiedCellsCount}/${box.cells.size} 格")
                        if (bigCount > 0) append(" · ${bigCount}大格")
                        if (box.totalMaterialsCount != box.occupiedCellsCount) append(" · ${box.totalMaterialsCount}项")
                    }
                    val occupancyRatio = if (box.cells.isEmpty()) 0f else box.occupiedCellsCount.toFloat() / box.cells.size.toFloat()
                    val occupancyTint = when {
                        occupancyRatio >= 0.9f -> c.orange
                        box.occupiedCellsCount > 0 -> c.green
                        else -> c.tertiaryText
                    }
                    val boxTplText = "盒签 ${box.boxTemplate.widthMm.toInt()}×${box.boxTemplate.heightMm.toInt()}mm · 码${box.boxTemplate.qrSizeMm.toInt()}"
                    val matSplit = if (box.materialTemplate.slotCount == 1) "单张" else "${box.materialTemplate.slotCount}联"
                    val matTplText = "料签 ${box.materialTemplate.widthMm.toInt()}×${box.materialTemplate.heightMm.toInt()}mm · $matSplit"

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { vm.setInspectedBox(box.id, null) }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        // Row 1: Icon + Box Name / Single-line Code & Occupancy + Print Box QR pill
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(c.blue.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.Inventory2, contentDescription = null, tint = c.blue, modifier = Modifier.size(23.dp))
                            }
                            Spacer(Modifier.width(11.dp))
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = box.name,
                                    color = c.primaryText,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = box.boxCode,
                                        color = c.blue,
                                        fontSize = 11.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .weight(1f, fill = false)
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(c.blue.copy(alpha = 0.11f))
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                    Text(
                                        text = occupancyText,
                                        color = occupancyTint,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(c.blue.copy(alpha = 0.11f))
                                    .clickable { vm.sendBoxQrToPrint(box) }
                                    .padding(horizontal = 10.dp, vertical = 7.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(Icons.Rounded.QrCode2, contentDescription = null, tint = c.blue, modifier = Modifier.size(15.dp))
                                    Text("打盒码", color = c.blue, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                }
                            }
                        }

                        // Row 2: Full-width compact template spec bar (never truncated!)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(9.dp))
                                .background(c.tertiaryFill)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = boxTplText,
                                color = c.secondaryText,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 8.dp)
                                    .width(1.dp)
                                    .height(10.dp)
                                    .background(c.separator)
                            )
                            Text(
                                text = matTplText,
                                color = c.secondaryText,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                        }
                    }
                    if (idx < boxes.lastIndex) IosHairlineDivider(startIndent = 14.dp)
                }
            }
        }

        Spacer(Modifier.height(14.dp))
    }

    // Create Box Sheet
    if (showCreateBoxSheet) {
        CreateBoxSheet(
            initialCode = createBoxCodeDraft,
            onScanBoxCode = onRequestScanBoxCodeForNew,
            onCreate = { name, code, rows, cols, numeric, boxTpl, matTpl ->
                val created = vm.createStorageBox(name, code, rows, cols, numeric, boxTpl, matTpl)
                showCreateBoxSheet = false
                vm.setInspectedBox(created.id, null)
            },
            onDismiss = { showCreateBoxSheet = false }
        )
    }

    // Box Detail, Custom Big/Small Cell Editor & Scanned Box Inspector Sheet
    val inspectedBox = boxes.firstOrNull { it.id == inspectedBoxId }
    if (inspectedBox != null) {
        BoxDetailSheet(
            box = inspectedBox,
            highlightedCellId = highlightedCellId,
            vm = vm,
            scannedCellMaterialEvent = scannedCellMaterialEvent,
            onConsumeScannedCellMaterial = onConsumeScannedCellMaterial,
            onRequestScanMaterialForCell = onRequestScanMaterialForCell,
            onDismiss = { vm.setInspectedBox(null) }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CreateBoxSheet(
    initialCode: String,
    onScanBoxCode: () -> Unit,
    onCreate: (
        name: String,
        code: String,
        rows: Int,
        cols: Int,
        numericLabels: Boolean,
        boxTemplate: BoxLabelTemplate,
        materialTemplate: MaterialLabelTemplate
    ) -> Unit,
    onDismiss: () -> Unit
) {
    val c = IosTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var name by remember { mutableStateOf("") }
    var code by remember(initialCode) { mutableStateOf(initialCode) }
    var rowsText by remember { mutableStateOf("2") }
    var colsText by remember { mutableStateOf("3") }
    var labelStyle by remember { mutableIntStateOf(0) } // 0 = 纯数字 (1↓2, 3↓4, 5↓6), 1 = 字母+数字 (A1↓A2, B1↓B2)
    var boxTemplate by remember { mutableStateOf(BoxLabelTemplate.DEFAULT) }
    var materialTemplate by remember { mutableStateOf(MaterialLabelTemplate.DEFAULT) }
    val rows = rowsText.toIntOrNull()?.coerceAtLeast(1) ?: 1
    val cols = colsText.toIntOrNull()?.coerceAtLeast(1) ?: 1

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = c.groupedBackground,
        dragHandle = { IosSheetHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("新建物料收纳盒", color = c.primaryText, fontSize = 19.sp, fontWeight = FontWeight.Bold)

            IosGroupedSection(title = "盒子基本信息") {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("盒子名称", color = c.secondaryText, fontSize = 12.5.sp)
                    IosTextField(value = name, onValueChange = { name = it }, placeholder = "如：0603 电阻盒 / IC 芯片盒")

                    Text("盒子二维码编号", color = c.secondaryText, fontSize = 12.5.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        IosTextField(
                            value = code,
                            onValueChange = { code = it },
                            placeholder = "如 BOX01",
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(c.blue.copy(alpha = 0.14f))
                                .clickable(onClick = onScanBoxCode),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.QrCodeScanner, contentDescription = "扫描已有盒码", tint = c.blue, modifier = Modifier.size(21.dp))
                        }
                    }
                }
                IosHairlineDivider()
                IosSettingsRow(
                    title = "基础行数（不限）",
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            IosTextField(
                                value = rowsText,
                                onValueChange = { v -> rowsText = v.filter { it.isDigit() } },
                                placeholder = "行数",
                                modifier = Modifier.width(64.dp)
                            )
                            IosStepper(rows, 1, Int.MAX_VALUE, onValueChange = { rowsText = it.toString() })
                        }
                    }
                )
                IosHairlineDivider()
                IosSettingsRow(
                    title = "基础列数（不限）",
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            IosTextField(
                                value = colsText,
                                onValueChange = { v -> colsText = v.filter { it.isDigit() } },
                                placeholder = "列数",
                                modifier = Modifier.width(64.dp)
                            )
                            IosStepper(cols, 1, Int.MAX_VALUE, onValueChange = { colsText = it.toString() })
                        }
                    }
                )
                IosHairlineDivider()
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("格子默认编号风格", color = c.secondaryText, fontSize = 12.5.sp)
                    IosSegmentedControl(
                        items = listOf("纯数字 (1↓2, 3↓4, 5↓6)", "字母+数字 (A1↓A2, B1↓B2)"),
                        selectedIndex = labelStyle,
                        onSelect = { labelStyle = it }
                    )
                }
            }

            BoxTemplateEditorSection(
                sampleBoxCode = code.ifBlank { "BOX01" },
                template = boxTemplate,
                onChange = { boxTemplate = it }
            )

            MaterialTemplateEditorSection(
                sampleBoxCode = code.ifBlank { "BOX01" },
                template = materialTemplate,
                onChange = { materialTemplate = it }
            )

            IosPrimaryButton(
                text = "创建盒子 (${rows}×${cols} · 料签 ${materialTemplate.summaryLabel()})",
                icon = Icons.Rounded.Add,
                onClick = {
                    onCreate(
                        name.ifBlank { "收纳盒 ${code.ifBlank { "01" }}" },
                        code.ifBlank { "BOX01" },
                        rows,
                        cols,
                        labelStyle == 0,
                        boxTemplate,
                        materialTemplate
                    )
                }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BoxDetailSheet(
    box: StorageBox,
    highlightedCellId: String?,
    vm: PrinterAppViewModel,
    scannedCellMaterialEvent: Pair<Long, String>?,
    onConsumeScannedCellMaterial: () -> Unit,
    onRequestScanMaterialForCell: () -> Unit,
    onDismiss: () -> Unit
) {
    val c = IosTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var mode by remember { mutableIntStateOf(0) } // 0 = 查看/放入物料, 1 = 自定义大小格子
    var selectedCellId by remember(box.id, highlightedCellId) {
        mutableStateOf(highlightedCellId ?: box.sortedCells().firstOrNull()?.id)
    }
    var newPmDraft by remember { mutableStateOf("") }
    var newNoteDraft by remember { mutableStateOf("") }
    var showRenameCellDialog by remember { mutableStateOf(false) }
    var renameCellDraft by remember { mutableStateOf("") }
    var showDeleteBoxConfirm by remember { mutableStateOf(false) }
    var showRedefineBoxDialog by remember { mutableStateOf(false) }
    var redefineNameDraft by remember(box.name) { mutableStateOf(box.name) }
    var redefineCodeDraft by remember(box.boxCode) { mutableStateOf(box.boxCode) }
    var redefineRowsDraft by remember(box.gridRows) { mutableStateOf(box.gridRows.toString()) }
    var redefineColsDraft by remember(box.gridCols) { mutableStateOf(box.gridCols.toString()) }
    var redefineNumeric by remember(box.useNumericLabels) { mutableStateOf(box.useNumericLabels) }
    var redefineKeepMerges by remember { mutableStateOf(true) }
    var redefineBoxTemplate by remember(box.boxTemplate) { mutableStateOf(box.boxTemplate) }
    var redefineMaterialTemplate by remember(box.materialTemplate) { mutableStateOf(box.materialTemplate) }
    var editingMaterial by remember { mutableStateOf<StoredMaterial?>(null) }
    var editMatPm by remember { mutableStateOf("") }
    var editMatPc by remember { mutableStateOf("") }
    var editMatNote by remember { mutableStateOf("") }

    val boxUndoCounts by vm.boxUndoCounts.collectAsState()
    val undoDepth = boxUndoCounts[box.id] ?: 0
    val selectedCell = box.findCellById(selectedCellId.orEmpty()) ?: box.sortedCells().firstOrNull()

    LaunchedEffect(scannedCellMaterialEvent?.first) {
        if (scannedCellMaterialEvent != null) {
            val parsed = LcscQrCodec.parse(scannedCellMaterialEvent.second)
            newPmDraft = parsed.pm ?: scannedCellMaterialEvent.second.trim()
            if (!parsed.pc.isNullOrBlank()) newNoteDraft = parsed.pc
            onConsumeScannedCellMaterial()
        }
    }

    val boxQrPreview = remember(box.boxCode, box.boxTemplate) {
        LabelRenderer.renderPreview(box.toBoxQrDocument(), targetWidthPx = 320).asImageBitmap()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = c.groupedBackground,
        dragHandle = { IosSheetHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header Box Card with Print Box Label button at top-right & QR preview
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(c.cardBackground)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            box.name,
                            color = c.primaryText,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Icon(
                            Icons.Rounded.Edit,
                            contentDescription = "重定义盒子与标签模板",
                            tint = c.blue,
                            modifier = Modifier
                                .size(17.dp)
                                .clickable {
                                    redefineNameDraft = box.name
                                    redefineCodeDraft = box.boxCode
                                    redefineRowsDraft = box.gridRows.toString()
                                    redefineColsDraft = box.gridCols.toString()
                                    redefineNumeric = box.useNumericLabels
                                    redefineKeepMerges = true
                                    redefineBoxTemplate = box.boxTemplate
                                    redefineMaterialTemplate = box.materialTemplate
                                    showRedefineBoxDialog = true
                                }
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(c.blue)
                            .clickable {
                                onDismiss()
                                vm.sendBoxQrToPrint(box)
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Print,
                            contentDescription = "打印盒子标签",
                            tint = Color.White,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "打印盒子标签",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Image(
                        bitmap = boxQrPreview,
                        contentDescription = "${box.boxTemplate.summaryLabel()} 盒子标签预览",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .width(80.dp)
                            .aspectRatio((box.boxTemplate.widthMm / box.boxTemplate.heightMm).coerceIn(0.6f, 2.6f))
                            .shadow(2.dp, RoundedCornerShape(8.dp))
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.White)
                            .padding(2.dp)
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text("盒码：${LcscQrCodec.encodeBoxQr(box.boxCode)}", color = c.blue, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                        Text("共 ${box.cells.size} 格 · 已存 ${box.totalMaterialsCount} 种物料", color = c.secondaryText, fontSize = 12.sp)
                        Text(
                            "盒签 ${box.boxTemplate.summaryLabel()} · 料签 ${box.materialTemplate.summaryLabel()}",
                            color = c.tertiaryText,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Mode Segmented Control
            IosSegmentedControl(
                items = listOf("查看 / 录入物料", "自定义大小格子"),
                selectedIndex = mode,
                onSelect = { mode = it }
            )

            // Proportional Interactive Grid (shows Big & Small cells!)
            IosGroupedSection(title = "盒子格位布局 (${box.gridRows}×${box.gridCols})") {
                Box(modifier = Modifier.padding(12.dp)) {
                    BoxGridVisualizer(
                        box = box,
                        selectedCellId = selectedCellId,
                        highlightedCellId = highlightedCellId,
                        cellHeight = 58.dp,
                        onCellClick = { cell -> selectedCellId = cell.id }
                    )
                }
            }

            if (selectedCell != null) {
                if (mode == 1) {
                    // Big / Small Cell Customization Controls
                    IosGroupedSection(
                        title = "调整「${selectedCell.label}」(${selectedCell.sizeTag})"
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                val canRight = box.canMergeRight(selectedCell.id)
                                val canDown = box.canMergeDown(selectedCell.id)
                                IosActionChip(
                                    label = "向右合并(大格)",
                                    icon = Icons.Rounded.ViewColumn,
                                    tint = if (canRight) c.blue else c.tertiaryText,
                                    onClick = { if (canRight) vm.mergeBoxCellRight(box.id, selectedCell.id) }
                                )
                                IosActionChip(
                                    label = "向下合并(大格)",
                                    icon = Icons.Rounded.UnfoldMore,
                                    tint = if (canDown) c.blue else c.tertiaryText,
                                    onClick = { if (canDown) vm.mergeBoxCellDown(box.id, selectedCell.id) }
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                IosActionChip(
                                    label = "拆回小格",
                                    icon = Icons.AutoMirrored.Rounded.CallSplit,
                                    tint = if (selectedCell.isBigCell) c.orange else c.tertiaryText,
                                    onClick = { if (selectedCell.isBigCell) vm.splitBoxCell(box.id, selectedCell.id) }
                                )
                                IosActionChip(
                                    label = "重命名格号",
                                    icon = Icons.Rounded.Edit,
                                    tint = c.primaryText,
                                    onClick = {
                                        renameCellDraft = selectedCell.label
                                        showRenameCellDialog = true
                                    }
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                IosActionChip(
                                    label = "+ 加一行 (${box.gridRows + 1})",
                                    icon = Icons.Rounded.Add,
                                    tint = c.green,
                                    onClick = { vm.addRowToBox(box.id) }
                                )
                                IosActionChip(
                                    label = "+ 加一列 (${box.gridCols + 1})",
                                    icon = Icons.Rounded.Add,
                                    tint = c.green,
                                    onClick = { vm.addColumnToBox(box.id) }
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                val canDelRow = box.gridRows > 1
                                val canDelCol = box.gridCols > 1
                                IosActionChip(
                                    label = "- 删一行",
                                    icon = Icons.Rounded.Remove,
                                    tint = if (canDelRow) c.red else c.tertiaryText,
                                    onClick = { if (canDelRow) vm.removeRowFromBox(box.id) }
                                )
                                IosActionChip(
                                    label = "- 删一列",
                                    icon = Icons.Rounded.Remove,
                                    tint = if (canDelCol) c.red else c.tertiaryText,
                                    onClick = { if (canDelCol) vm.removeColumnFromBox(box.id) }
                                )
                                IosActionChip(
                                    label = if (undoDepth > 0) "回退 ($undoDepth)" else "回退",
                                    icon = Icons.AutoMirrored.Rounded.Undo,
                                    tint = if (undoDepth > 0) c.orange else c.tertiaryText,
                                    onClick = { if (undoDepth > 0) vm.undoBoxLayout(box.id) }
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                IosActionChip(
                                    label = "按列重编 A1↓A2",
                                    icon = Icons.Rounded.Edit,
                                    tint = c.blue,
                                    onClick = { vm.renumberBoxCells(box.id, numericLabels = false) }
                                )
                                IosActionChip(
                                    label = "按列重编 1↓2↓3",
                                    icon = Icons.Rounded.Edit,
                                    tint = c.blue,
                                    onClick = { vm.renumberBoxCells(box.id, numericLabels = true) }
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(c.tertiaryFill)
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    Icon(Icons.Rounded.ContentCut, contentDescription = null, tint = c.blue, modifier = Modifier.size(17.dp))
                                    Text("裁剪虚线", color = c.primaryText, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                                }
                                IosSwitch(
                                    checked = box.materialTemplate.showCutLines,
                                    onCheckedChange = { vm.setBoxMaterialCutLines(box.id, it) }
                                )
                            }
                            IosPrimaryButton(
                                text = "重新定义盒子规格与标签模板",
                                icon = Icons.Rounded.GridOn,
                                onClick = {
                                    redefineNameDraft = box.name
                                    redefineCodeDraft = box.boxCode
                                    redefineRowsDraft = box.gridRows.toString()
                                    redefineColsDraft = box.gridCols.toString()
                                    redefineNumeric = box.useNumericLabels
                                    redefineKeepMerges = true
                                    redefineBoxTemplate = box.boxTemplate
                                    redefineMaterialTemplate = box.materialTemplate
                                    showRedefineBoxDialog = true
                                }
                            )
                        }
                    }
                } else {
                    // Inspect / Add Materials in Selected Cell
                    IosGroupedSection(title = "格位「${selectedCell.label}」存放的物料 (${selectedCell.items.size})") {
                        if (selectedCell.items.isEmpty()) {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (selectedCell.archivedItems.isNotEmpty()) "原物料已标灰移出" else "此格为空",
                                    color = c.tertiaryText,
                                    fontSize = 13.sp
                                )
                            }
                        } else {
                            selectedCell.items.forEachIndexed { idx, mat ->
                                IosSettingsRow(
                                    title = mat.pm,
                                    subtitle = listOfNotNull(
                                        mat.pc.takeIf { it.isNotBlank() }?.let { "立创号 $it" },
                                        mat.note.takeIf { it.isNotBlank() }
                                    ).joinToString(" · ").ifBlank { "点击可编辑备注 · ${LcscQrCodec.encodeMaterialQr(mat.pm, box.boxCode, selectedCell.label)}" },
                                    trailing = {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(c.blue.copy(alpha = 0.12f))
                                                    .clickable {
                                                        vm.queueStoredMaterialToLcscSheet(box, selectedCell.id, mat.pm, mat.pc)
                                                    }
                                                    .padding(horizontal = 8.dp, vertical = 5.dp)
                                            ) {
                                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                                    Icon(Icons.Rounded.Print, contentDescription = "补打标签", tint = c.blue, modifier = Modifier.size(14.dp))
                                                    Text("补打", color = c.blue, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                                                }
                                            }
                                            Icon(
                                                Icons.Rounded.DeleteOutline,
                                                contentDescription = "移出物料",
                                                tint = c.red,
                                                modifier = Modifier
                                                    .size(20.dp)
                                                    .clickable { vm.removeMaterialFromBoxCell(box.id, selectedCell.id, mat.id) }
                                            )
                                        }
                                    },
                                    onClick = {
                                        editingMaterial = mat
                                        editMatPm = mat.pm
                                        editMatPc = mat.pc
                                        editMatNote = mat.note
                                    }
                                )
                                if (idx < selectedCell.items.lastIndex) IosHairlineDivider()
                            }
                        }

                        // Gray archived (removed) material history — stays visible & restorable until overwritten!
                        if (selectedCell.archivedItems.isNotEmpty()) {
                            IosHairlineDivider()
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Color(0xFF8E8E93).copy(alpha = 0.10f))
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "已移出原物料（灰态保留 · 可恢复）",
                                        color = c.secondaryText,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .clickable { vm.clearArchivedMaterialsFromBoxCell(box.id, selectedCell.id) }
                                            .padding(horizontal = 4.dp, vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Icon(Icons.Rounded.Close, contentDescription = "彻底清除", tint = c.tertiaryText, modifier = Modifier.size(13.dp))
                                        Text("清空记录", color = c.tertiaryText, fontSize = 11.sp)
                                    }
                                }
                                selectedCell.archivedItems.forEach { arch ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(c.cardBackground.copy(alpha = 0.75f))
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = arch.pm,
                                                color = c.secondaryText,
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            val meta = listOfNotNull(
                                                arch.pc.takeIf { it.isNotBlank() },
                                                arch.note.takeIf { it.isNotBlank() }
                                            ).joinToString(" · ")
                                            if (meta.isNotBlank()) {
                                                Text(meta, color = c.tertiaryText, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                        Row(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(c.green.copy(alpha = 0.14f))
                                                .clickable { vm.restoreArchivedMaterialFromBoxCell(box.id, selectedCell.id, arch.id) }
                                                .padding(horizontal = 9.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            Icon(Icons.Rounded.Restore, contentDescription = "恢复原物料", tint = c.green, modifier = Modifier.size(14.dp))
                                            Text("恢复", color = c.green, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                            }
                        }

                        IosHairlineDivider()

                        // Quick Add Material right into this cell
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("放入新物料到此格", color = c.secondaryText, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                IosTextField(
                                    value = newPmDraft,
                                    onValueChange = { newPmDraft = it },
                                    placeholder = "扫描或输入型号 pm",
                                    modifier = Modifier.weight(1f)
                                )
                                Box(
                                    modifier = Modifier
                                        .size(42.dp)
                                        .clip(RoundedCornerShape(11.dp))
                                        .background(c.blue.copy(alpha = 0.14f))
                                        .clickable(onClick = onRequestScanMaterialForCell),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Rounded.QrCodeScanner, contentDescription = "扫码识别", tint = c.blue, modifier = Modifier.size(21.dp))
                                }
                            }
                            IosTextField(
                                value = newNoteDraft,
                                onValueChange = { newNoteDraft = it },
                                placeholder = "备注（可选，如 10K 1% / 数量）"
                            )
                            IosPrimaryButton(
                                text = "记录到格位「${selectedCell.label}」",
                                color = c.green,
                                enabled = newPmDraft.isNotBlank(),
                                onClick = {
                                    vm.addMaterialToBoxCell(box.id, selectedCell.id, newPmDraft, note = newNoteDraft)
                                    newPmDraft = ""
                                    newNoteDraft = ""
                                    vm.showToast("已记录到 ${box.name} · ${selectedCell.label}")
                                }
                            )
                        }
                    }
                }
            }

            // Delete Box button (triggers double-confirm dialog)
            IosSecondaryButton(
                text = "删除此物料盒",
                tint = c.red,
                onClick = { showDeleteBoxConfirm = true },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    if (showDeleteBoxConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteBoxConfirm = false },
            containerColor = c.cardBackground,
            title = { Text("确认删除物料盒？", color = c.primaryText, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = buildString {
                        append("确定要删除「${box.name} (${box.boxCode})」并移入回收站吗？")
                        if (box.totalMaterialsCount > 0) {
                            append("\n\n当前盒内共存放 ${box.totalMaterialsCount} 种物料（占 ${box.occupiedCellsCount}/${box.cells.size} 格），删除后将完整保留在底部「回收站」中，可随时恢复。")
                        } else {
                            append("\n\n该盒子目前为空，删除后可在底部「回收站」中随时恢复或彻底清除。")
                        }
                    },
                    color = c.secondaryText,
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteBoxConfirm = false
                    onDismiss()
                    vm.deleteStorageBox(box.id)
                }) { Text("确认删除", color = c.red, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteBoxConfirm = false }) { Text("取消", color = c.secondaryText) }
            }
        )
    }

    if (showRenameCellDialog && selectedCell != null) {
        AlertDialog(
            onDismissRequest = { showRenameCellDialog = false },
            containerColor = c.cardBackground,
            title = { Text("重命名格子", color = c.primaryText, fontWeight = FontWeight.Bold) },
            text = {
                IosTextField(value = renameCellDraft, onValueChange = { renameCellDraft = it }, placeholder = "如 A1 / 大格1")
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.renameBoxCell(box.id, selectedCell.id, renameCellDraft)
                    showRenameCellDialog = false
                }) { Text("确定", color = c.blue, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showRenameCellDialog = false }) { Text("取消", color = c.secondaryText) }
            }
        )
    }

    if (showRedefineBoxDialog) {
        val targetR = redefineRowsDraft.toIntOrNull()?.coerceAtLeast(1) ?: 1
        val targetC = redefineColsDraft.toIntOrNull()?.coerceAtLeast(1) ?: 1
        val outOfBoundsMaterials = box.cells
            .filter { it.row >= targetR || it.col >= targetC }
            .sumOf { it.items.size }
        val redefineSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

        ModalBottomSheet(
            onDismissRequest = { showRedefineBoxDialog = false },
            sheetState = redefineSheetState,
            containerColor = c.groupedBackground,
            dragHandle = { IosSheetHandle() }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text("重新定义盒子与标签模板", color = c.primaryText, fontSize = 19.sp, fontWeight = FontWeight.Bold)

                IosGroupedSection(title = "基本信息与网格规格") {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("盒子名称", color = c.secondaryText, fontSize = 12.sp)
                        IosTextField(value = redefineNameDraft, onValueChange = { redefineNameDraft = it }, placeholder = "盒子名称")

                        Text("盒子二维码编号", color = c.secondaryText, fontSize = 12.sp)
                        IosTextField(value = redefineCodeDraft, onValueChange = { redefineCodeDraft = it }, placeholder = "盒子编号")
                    }
                    IosHairlineDivider()
                    IosSettingsRow(
                        title = "行数（不限）",
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                IosTextField(
                                    value = redefineRowsDraft,
                                    onValueChange = { v -> redefineRowsDraft = v.filter { it.isDigit() } },
                                    placeholder = "行",
                                    modifier = Modifier.width(60.dp)
                                )
                                IosStepper(targetR, 1, Int.MAX_VALUE, onValueChange = { redefineRowsDraft = it.toString() })
                            }
                        }
                    )
                    IosHairlineDivider()
                    IosSettingsRow(
                        title = "列数（不限）",
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                IosTextField(
                                    value = redefineColsDraft,
                                    onValueChange = { v -> redefineColsDraft = v.filter { it.isDigit() } },
                                    placeholder = "列",
                                    modifier = Modifier.width(60.dp)
                                )
                                IosStepper(targetC, 1, Int.MAX_VALUE, onValueChange = { redefineColsDraft = it.toString() })
                            }
                        }
                    )
                    IosHairlineDivider()
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("格子编号风格", color = c.secondaryText, fontSize = 12.sp)
                        IosSegmentedControl(
                            items = listOf("纯数字 (1↓2, 3↓4)", "字母+数字 (A1↓A2)"),
                            selectedIndex = if (redefineNumeric) 0 else 1,
                            onSelect = { redefineNumeric = (it == 0) }
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("保留已有大格子合并", color = c.primaryText, fontSize = 13.5.sp)
                                Text("关闭则重置为全部 1×1 小格", color = c.tertiaryText, fontSize = 11.5.sp)
                            }
                            IosSwitch(checked = redefineKeepMerges, onCheckedChange = { redefineKeepMerges = it })
                        }

                        // Only show preservation notice when shrinking would migrate out-of-bounds materials
                        if (outOfBoundsMaterials > 0) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(c.orange.copy(alpha = 0.14f))
                                    .padding(10.dp)
                            ) {
                                Text(
                                    text = "$outOfBoundsMaterials 种物料超出新尺寸，保存时将自动迁入最近的保留格。",
                                    color = c.orange,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp
                                )
                            }
                        }
                    }
                }

                BoxTemplateEditorSection(
                    sampleBoxCode = redefineCodeDraft.ifBlank { box.boxCode },
                    template = redefineBoxTemplate,
                    onChange = { redefineBoxTemplate = it }
                )

                MaterialTemplateEditorSection(
                    sampleBoxCode = redefineCodeDraft.ifBlank { box.boxCode },
                    template = redefineMaterialTemplate,
                    onChange = { redefineMaterialTemplate = it }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    IosSecondaryButton(
                        text = "取消",
                        onClick = { showRedefineBoxDialog = false },
                        modifier = Modifier.weight(0.35f)
                    )
                    IosPrimaryButton(
                        text = "保存重定义",
                        onClick = {
                            vm.redefineStorageBox(
                                boxId = box.id,
                                newName = redefineNameDraft,
                                newBoxCode = redefineCodeDraft,
                                newRows = targetR,
                                newCols = targetC,
                                useNumericLabels = redefineNumeric,
                                keepMergedBigCells = redefineKeepMerges,
                                newBoxTemplate = redefineBoxTemplate,
                                newMaterialTemplate = redefineMaterialTemplate
                            )
                            showRedefineBoxDialog = false
                        },
                        modifier = Modifier.weight(0.65f)
                    )
                }
            }
        }
    }

    val matToEdit = editingMaterial
    if (matToEdit != null && selectedCell != null) {
        AlertDialog(
            onDismissRequest = { editingMaterial = null },
            containerColor = c.cardBackground,
            title = { Text("编辑格位「${selectedCell.label}」物料", color = c.primaryText, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("物料型号 (pm)", color = c.secondaryText, fontSize = 12.sp)
                    IosTextField(value = editMatPm, onValueChange = { editMatPm = it }, placeholder = "如 0603WAF1002T5E")
                    Text("立创商品编号 (可选)", color = c.secondaryText, fontSize = 12.sp)
                    IosTextField(value = editMatPc, onValueChange = { editMatPc = it }, placeholder = "如 C25804")
                    Text("备注 / 数量 (可选)", color = c.secondaryText, fontSize = 12.sp)
                    IosTextField(value = editMatNote, onValueChange = { editMatNote = it }, placeholder = "如 10K 1% · 余 80 颗")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.updateStoredMaterialMeta(box.id, selectedCell.id, matToEdit.id, editMatPm, editMatPc, editMatNote)
                    editingMaterial = null
                }) { Text("保存", color = c.blue, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { editingMaterial = null }) { Text("取消", color = c.secondaryText) }
            }
        )
    }
}

@Composable
private fun BoxTemplateEditorSection(
    sampleBoxCode: String,
    template: BoxLabelTemplate,
    onChange: (BoxLabelTemplate) -> Unit
) {
    val c = IosTheme.colors
    var widthText by remember(template.widthMm) { mutableStateOf(formatMmInput(template.widthMm)) }
    var heightText by remember(template.heightMm) { mutableStateOf(formatMmInput(template.heightMm)) }
    var qrText by remember(template.qrSizeMm) { mutableStateOf(formatMmInput(template.qrSizeMm)) }

    val samplePreview = remember(sampleBoxCode, template) {
        val sampleBox = StorageBox.createGrid(
            name = "示例",
            boxCode = sampleBoxCode,
            rows = 1,
            cols = 1,
            boxTemplate = template
        )
        LabelRenderer.renderPreview(sampleBox.toBoxQrDocument(), targetWidthPx = 280).asImageBitmap()
    }

    IosGroupedSection(title = "盒子标签模板") {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Image(
                    bitmap = samplePreview,
                    contentDescription = "盒子标签模板实时预览",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .width(78.dp)
                        .aspectRatio((template.widthMm / template.heightMm).coerceIn(0.6f, 2.6f))
                        .shadow(2.dp, RoundedCornerShape(6.dp))
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.White)
                        .padding(2.dp)
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(template.summaryLabel(), color = c.primaryText, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            // Box Code Text Orientation Selector (0° horizontal default, 270° QR-top, 90° QR-bottom)
            val rotOptions = listOf(0, 270, 90)
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("盒号文字方向", color = c.secondaryText, fontSize = 11.5.sp)
                IosSegmentedControl(
                    items = listOf("编码横排 (0°)", "竖排 · 码在上 (270°)", "竖排 · 码在下 (90°)"),
                    selectedIndex = rotOptions.indexOf(template.codeRotationDeg).coerceAtLeast(0),
                    onSelect = { idx -> onChange(template.copy(codeRotationDeg = rotOptions[idx])) }
                )
            }

            // Quick Presets
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                BoxLabelTemplate.PRESETS.forEach { preset ->
                    val selected = kotlin.math.abs(template.widthMm - preset.widthMm) < 0.1f &&
                        kotlin.math.abs(template.heightMm - preset.heightMm) < 0.1f
                    IosActionChip(
                        label = "${preset.widthMm.toInt()}×${preset.heightMm.toInt()}mm",
                        icon = Icons.Rounded.QrCode2,
                        selected = selected,
                        onClick = {
                            onChange(preset.copy(codeRotationDeg = template.codeRotationDeg))
                        }
                    )
                }
            }

            // Custom dimensions row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("标签宽 (mm)", color = c.secondaryText, fontSize = 11.5.sp)
                    IosTextField(
                        value = widthText,
                        onValueChange = { raw ->
                            val clean = raw.filter { it.isDigit() || it == '.' }
                            widthText = clean
                            clean.toFloatOrNull()?.let { v ->
                                val w = v.coerceIn(15f, 100f)
                                val maxQr = minOf(w, template.heightMm)
                                onChange(template.copy(widthMm = w, qrSizeMm = template.qrSizeMm.coerceIn(8f, maxQr)))
                            }
                        },
                        placeholder = "40"
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("标签高 (mm)", color = c.secondaryText, fontSize = 11.5.sp)
                    IosTextField(
                        value = heightText,
                        onValueChange = { raw ->
                            val clean = raw.filter { it.isDigit() || it == '.' }
                            heightText = clean
                            clean.toFloatOrNull()?.let { v ->
                                val h = v.coerceIn(12f, 50f)
                                val maxQr = minOf(template.widthMm, h)
                                onChange(template.copy(heightMm = h, qrSizeMm = template.qrSizeMm.coerceIn(8f, maxQr)))
                            }
                        },
                        placeholder = "30"
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("二维码 (mm)", color = c.secondaryText, fontSize = 11.5.sp)
                    IosTextField(
                        value = qrText,
                        onValueChange = { raw ->
                            val clean = raw.filter { it.isDigit() || it == '.' }
                            qrText = clean
                            clean.toFloatOrNull()?.let { v ->
                                val maxQr = minOf(template.widthMm, template.heightMm)
                                onChange(template.copy(qrSizeMm = v.coerceIn(8f, maxQr)))
                            }
                        },
                        placeholder = "30"
                    )
                }
            }
        }
    }
}

@Composable
private fun MaterialTemplateEditorSection(
    sampleBoxCode: String,
    template: MaterialLabelTemplate,
    onChange: (MaterialLabelTemplate) -> Unit
) {
    val c = IosTheme.colors
    var widthText by remember(template.widthMm) { mutableStateOf(formatMmInput(template.widthMm)) }
    var heightText by remember(template.heightMm) { mutableStateOf(formatMmInput(template.heightMm)) }
    var qrText by remember(template.qrSizeMm) { mutableStateOf(formatMmInput(template.qrSizeMm)) }

    val samplePreview = remember(sampleBoxCode, template) {
        val sampleSlots = List(template.slotCount) { idx ->
            LcscMaterialSlot(
                pm = if (idx == 0) "0603WAF1002T5E" else "C${25804 + idx}",
                boxId = "sample",
                boxName = "示例盒",
                boxCode = sampleBoxCode,
                cellId = "c$idx",
                slotLabel = "${idx + 1}"
            )
        }
        val doc = LcscQuadSheet(template = template, slots = sampleSlots).toLabelDocument()
        LabelRenderer.renderPreview(doc, targetWidthPx = 300).asImageBitmap()
    }

    IosGroupedSection(title = "物料标签模板") {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Image(
                    bitmap = samplePreview,
                    contentDescription = "物料标签模板实时预览",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .width(84.dp)
                        .aspectRatio((template.widthMm / template.heightMm).coerceIn(0.6f, 2.6f))
                        .shadow(2.dp, RoundedCornerShape(6.dp))
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.White)
                        .padding(2.dp)
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(template.summaryLabel(), color = c.primaryText, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        String.format(
                            Locale.US,
                            "单枚 %.1f×%.1fmm · 二维码 %.1fmm",
                            template.subCellWidthMm,
                            template.subCellHeightMm,
                            template.qrSizeMm
                        ),
                        color = c.blue,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            // Quick Presets
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                MaterialLabelTemplate.PRESETS.forEach { preset ->
                    val selected = kotlin.math.abs(template.widthMm - preset.widthMm) < 0.1f &&
                        kotlin.math.abs(template.heightMm - preset.heightMm) < 0.1f &&
                        template.safeCols == preset.safeCols &&
                        template.safeRows == preset.safeRows
                    IosActionChip(
                        label = preset.summaryLabel(),
                        icon = Icons.Rounded.GridOn,
                        selected = selected,
                        onClick = {
                            onChange(
                                preset.copy(
                                    showSlotInQrCenter = template.showSlotInQrCenter,
                                    showCutLines = template.showCutLines,
                                    rotatePmText = template.rotatePmText
                                )
                            )
                        }
                    )
                }
            }

            // Custom Paper & QR size inputs
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("纸宽 (mm)", color = c.secondaryText, fontSize = 11.5.sp)
                    IosTextField(
                        value = widthText,
                        onValueChange = { raw ->
                            val clean = raw.filter { it.isDigit() || it == '.' }
                            widthText = clean
                            clean.toFloatOrNull()?.let { v ->
                                val next = template.copy(widthMm = v.coerceIn(15f, 100f))
                                onChange(next.copy(qrSizeMm = next.recommendedQrMm()))
                            }
                        },
                        placeholder = "40"
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("纸高 (mm)", color = c.secondaryText, fontSize = 11.5.sp)
                    IosTextField(
                        value = heightText,
                        onValueChange = { raw ->
                            val clean = raw.filter { it.isDigit() || it == '.' }
                            heightText = clean
                            clean.toFloatOrNull()?.let { v ->
                                val next = template.copy(heightMm = v.coerceIn(12f, 50f))
                                onChange(next.copy(qrSizeMm = next.recommendedQrMm()))
                            }
                        },
                        placeholder = "30"
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("二维码 (mm)", color = c.secondaryText, fontSize = 11.5.sp)
                    IosTextField(
                        value = qrText,
                        onValueChange = { raw ->
                            val clean = raw.filter { it.isDigit() || it == '.' }
                            qrText = clean
                            clean.toFloatOrNull()?.let { v ->
                                val maxQr = minOf(template.subCellWidthMm, template.subCellHeightMm)
                                onChange(template.copy(qrSizeMm = v.coerceIn(6f, maxQr.coerceAtLeast(6f))))
                            }
                        },
                        placeholder = "14.6"
                    )
                }
            }
        }

        IosHairlineDivider()
        IosSettingsRow(
            title = "横向拼版列数",
            subtitle = "每张标签横向切分成几列（1-4）",
            trailing = {
                IosStepper(template.safeCols, 1, 4, onValueChange = { newCols ->
                    val next = template.copy(splitCols = newCols)
                    onChange(next.copy(qrSizeMm = next.recommendedQrMm()))
                })
            }
        )
        IosHairlineDivider()
        IosSettingsRow(
            title = "纵向拼版行数",
            subtitle = "每张标签纵向切分成几行（1-4）",
            trailing = {
                IosStepper(template.safeRows, 1, 4, onValueChange = { newRows ->
                    val next = template.copy(splitRows = newRows)
                    onChange(next.copy(qrSizeMm = next.recommendedQrMm()))
                })
            }
        )
        IosHairlineDivider()
        IosSettingsRow(
            title = "二维码中心显示格号",
            trailing = {
                IosSwitch(
                    checked = template.showSlotInQrCenter,
                    onCheckedChange = { onChange(template.copy(showSlotInQrCenter = it)) }
                )
            }
        )
        IosHairlineDivider()
        IosSettingsRow(
            title = "裁剪虚线",
            trailing = {
                IosSwitch(
                    checked = template.showCutLines,
                    onCheckedChange = { onChange(template.copy(showCutLines = it)) }
                )
            }
        )
        IosHairlineDivider()
        IosSettingsRow(
            title = "型号文字竖排",
            trailing = {
                IosSwitch(
                    checked = template.rotatePmText,
                    onCheckedChange = { onChange(template.copy(rotatePmText = it)) }
                )
            }
        )
    }
}

private fun formatMmInput(value: Float): String {
    val rounded = kotlin.math.round(value * 10f) / 10f
    return if (kotlin.math.abs(rounded - rounded.toInt()) < 0.05f) {
        rounded.toInt().toString()
    } else {
        String.format(Locale.US, "%.1f", rounded)
    }
}

@Composable
private fun BoxStatColumn(label: String, value: String, accent: Color) {
    val c = IosTheme.colors
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = accent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(2.dp))
        Text(label, color = c.tertiaryText, fontSize = 11.5.sp)
    }
}
