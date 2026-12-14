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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ClearAll
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Rotate90DegreesCw
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.niimprint.b2pro.model.LcscQrCodec
import com.niimprint.b2pro.render.LabelRenderer
import com.niimprint.b2pro.ui.PrinterAppViewModel
import com.niimprint.b2pro.ui.components.BoxGridVisualizer
import com.niimprint.b2pro.ui.components.IosActionChip
import com.niimprint.b2pro.ui.components.IosGroupedSection
import com.niimprint.b2pro.ui.components.IosHairlineDivider
import com.niimprint.b2pro.ui.components.IosPrimaryButton
import com.niimprint.b2pro.ui.components.IosTextField
import com.niimprint.b2pro.ui.theme.IosTheme

@Composable
fun LcscMaterialScreen(
    vm: PrinterAppViewModel,
    scannedPmEvent: Pair<Long, String>?,
    onConsumeScannedPm: () -> Unit,
    onRequestScanLcscQr: () -> Unit,
    onRequestScanBoxLookup: () -> Unit,
    onRequestScanSelectBox: () -> Unit,
    onOpenBoxManager: () -> Unit
) {
    val c = IosTheme.colors
    val sheet by vm.lcscSheet.collectAsState()
    val activeSlotIdx by vm.activeQuadSlotIndex.collectAsState()
    val boxes by vm.storageBoxes.collectAsState()
    val selectedBoxId by vm.selectedBoxIdForLcsc.collectAsState()
    val scanAutoWrite by vm.scanAutoWrite.collectAsState()

    val selectedBox = boxes.firstOrNull { it.id == selectedBoxId } ?: boxes.firstOrNull()
    val activeSlots = sheet.normalizedSlots()
    val safeActiveIdx = activeSlotIdx.coerceIn(0, (sheet.slotCount - 1).coerceAtLeast(0))
    val currentSlot = activeSlots.getOrNull(safeActiveIdx)

    // Automatically ensure the active box's material template is applied when entering or switching boxes
    LaunchedEffect(selectedBox?.id, selectedBox?.materialTemplate) {
        if (selectedBox != null && sheet.template != selectedBox.materialTemplate) {
            vm.selectBoxForLcsc(selectedBox.id)
        }
    }

    val stagedBadgesForBox = remember(activeSlots, selectedBox?.id) {
        val map = LinkedHashMap<String, String>()
        activeSlots.forEachIndexed { idx, slot ->
            if (slot != null && slot.boxId == selectedBox?.id) {
                map[slot.cellId] = "#${idx + 1}"
            }
        }
        map
    }

    var pmDraft by remember(activeSlotIdx, currentSlot?.pm) { mutableStateOf(currentSlot?.pm.orEmpty()) }
    var pcDraft by remember(activeSlotIdx, currentSlot?.pc) { mutableStateOf(currentSlot?.pc.orEmpty()) }
    var hasPendingNewPm by remember(activeSlotIdx) { mutableStateOf(false) }
    var scannedBoxCellLock by remember { mutableStateOf<Pair<String, String>?>(null) } // (boxId, cellId)
    var chosenCellId by remember(activeSlotIdx, currentSlot?.cellId, selectedBox?.id, scannedBoxCellLock) {
        mutableStateOf(
            scannedBoxCellLock?.takeIf { it.first == selectedBox?.id }?.second
                ?: currentSlot?.takeIf { it.boxId == selectedBox?.id }?.cellId
                ?: selectedBox?.sortedCells()?.firstOrNull { it.items.isEmpty() }?.id
                ?: selectedBox?.cells?.firstOrNull()?.id
        )
    }

    // Consume camera-scanned QR result (supports BOTH original LCSC bag QR & our own printed material label QR!)
    LaunchedEffect(scannedPmEvent?.first) {
        if (scannedPmEvent != null) {
            val raw = scannedPmEvent.second
            val parsed = LcscQrCodec.parse(raw)
            val extractedPm = parsed.pm ?: raw.trim()
            pmDraft = extractedPm
            pcDraft = parsed.pc.orEmpty()
            hasPendingNewPm = true

            var targetBox = selectedBox
            var targetCellId = chosenCellId
            var matchedSlotLabel: String? = null
            if (!parsed.boxCode.isNullOrBlank()) {
                val matchedBox = boxes.firstOrNull { it.boxCode.equals(parsed.boxCode, ignoreCase = true) }
                if (matchedBox != null) {
                    vm.selectBoxForLcsc(matchedBox.id)
                    targetBox = matchedBox
                    val matchedCell = parsed.slotLabel?.let { matchedBox.findCellByLabel(it) }
                    if (matchedCell != null) {
                        scannedBoxCellLock = matchedBox.id to matchedCell.id
                        chosenCellId = matchedCell.id
                        targetCellId = matchedCell.id
                        matchedSlotLabel = matchedCell.label
                    }
                }
            }

            if (scanAutoWrite && targetBox != null && targetCellId != null) {
                // Fast scan-to-slot mode: auto-write immediately & jump to next empty cell!
                vm.assignLcscSlot(
                    slotIndex = activeSlotIdx,
                    pm = extractedPm,
                    pc = parsed.pc.orEmpty(),
                    boxId = targetBox.id,
                    cellId = targetCellId,
                    autoAdvance = true
                )
                hasPendingNewPm = false
                scannedBoxCellLock = null
                // Move chosenCellId to next empty cell in column-major order for the next bag
                val ordered = targetBox.sortedCells()
                val curIdx = ordered.indexOfFirst { it.id == targetCellId }
                val nextEmptyCell = ordered.drop((curIdx + 1).coerceAtLeast(0))
                    .firstOrNull { it.items.isEmpty() }
                    ?: ordered.firstOrNull { it.items.isEmpty() && it.id != targetCellId }
                if (nextEmptyCell != null) {
                    chosenCellId = nextEmptyCell.id
                }
            } else if (matchedSlotLabel != null && targetBox != null) {
                vm.showToast("已识别物料标签：$extractedPm · ${targetBox.name} 格$matchedSlotLabel")
            } else {
                vm.showToast("已识别型号：$extractedPm")
            }
            onConsumeScannedPm()
        }
    }

    val previewDoc = remember(sheet) { sheet.toLabelDocument() }
    val previewBmp = remember(previewDoc) {
        LabelRenderer.renderPreview(previewDoc, targetWidthPx = 720).asImageBitmap()
    }

    val tpl = sheet.template
    val slotLabels = remember(tpl.safeCols, tpl.safeRows) {
        when {
            tpl.slotCount == 1 -> listOf("① 单张")
            tpl.safeCols == 2 && tpl.safeRows == 2 -> listOf("① 左上", "② 右上", "③ 左下", "④ 右下")
            tpl.safeCols == 2 && tpl.safeRows == 1 -> listOf("① 左侧", "② 右侧")
            tpl.safeCols == 1 && tpl.safeRows == 2 -> listOf("① 上半", "② 下半")
            else -> (1..tpl.slotCount).map { "格 $it" }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.groupedBackground)
            .verticalScroll(rememberScrollState())
            .padding(bottom = 24.dp)
    ) {
        // 1. Top Quick Action Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IosActionChip(
                label = "扫码查盒",
                icon = Icons.Rounded.Search,
                tint = c.blue,
                onClick = onRequestScanBoxLookup
            )
            IosActionChip(
                label = if (scanAutoWrite) "连扫快录:开" else "连扫快录",
                icon = Icons.Rounded.Bolt,
                selected = scanAutoWrite,
                tint = if (scanAutoWrite) c.blue else c.orange,
                onClick = { vm.toggleScanAutoWrite(!scanAutoWrite) }
            )
            IosActionChip(
                label = "裁剪虚线",
                icon = Icons.Rounded.ContentCut,
                selected = sheet.showCutLines,
                onClick = { vm.toggleLcscCutLines() }
            )
            IosActionChip(
                label = if (sheet.rotatePmText) "文字竖排" else "文字横排",
                icon = Icons.Rounded.Rotate90DegreesCw,
                selected = sheet.rotatePmText,
                onClick = { vm.toggleLcscRotateText() }
            )
            IosActionChip(
                label = "清空待打",
                icon = Icons.Rounded.ClearAll,
                tint = c.red,
                onClick = { vm.clearAllLcscSlots() }
            )
        }

        // 2. Live Dynamic Multi-Split Interactive Preview (automatically matches selected box's MaterialLabelTemplate!)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(c.canvasMat)
                .padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio((tpl.widthMm / tpl.heightMm).coerceIn(0.6f, 2.6f))
                    .shadow(8.dp, RoundedCornerShape(10.dp), ambientColor = Color.Black.copy(alpha = 0.14f))
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.White)
            ) {
                Image(
                    bitmap = previewBmp,
                    contentDescription = "物料标签实时预览",
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier.fillMaxSize()
                )

                // Dynamic splitCols x splitRows clickable overlay
                Column(modifier = Modifier.fillMaxSize()) {
                    for (r in 0 until tpl.safeRows) {
                        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            for (col in 0 until tpl.safeCols) {
                                val idx = r * tpl.safeCols + col
                                val isSelected = idx == safeActiveIdx
                                val item = activeSlots.getOrNull(idx)
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxSize()
                                        .border(
                                            width = if (isSelected) 2.2.dp else 0.5.dp,
                                            color = if (isSelected) c.blue else Color.Transparent,
                                            shape = RoundedCornerShape(4.dp)
                                        )
                                        .background(
                                            if (isSelected) c.blue.copy(alpha = 0.08f) else Color.Transparent
                                        )
                                        .clickable { vm.selectQuadSlot(idx) }
                                        .padding(4.dp)
                                ) {
                                    if (item == null) {
                                        Column(
                                            modifier = Modifier.align(Alignment.Center),
                                            horizontalAlignment = Alignment.CenterHorizontally
                                        ) {
                                            Text(
                                                text = slotLabels.getOrElse(idx) { "#${idx + 1}" },
                                                color = if (isSelected) c.blue else c.tertiaryText,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Text(
                                                text = "点击录入",
                                                color = c.tertiaryText,
                                                fontSize = 10.sp
                                            )
                                        }
                                    } else {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopStart)
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(if (isSelected) c.blue else Color(0xCC1C1C1E))
                                                .padding(horizontal = 4.dp, vertical = 1.dp)
                                        ) {
                                            Text(
                                                text = "${idx + 1}·${item.slotLabel}",
                                                color = Color.White,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = (selectedBox?.let { "已自动套用「${it.name}」模板：" } ?: "") +
                    "${tpl.summaryLabel()} · 已填 ${sheet.filledCount}/${sheet.slotCount}",
                color = c.secondaryText,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium
            )
        }

        Spacer(Modifier.height(12.dp))

        // 3. Active Slot Editor Card
        Column(
            modifier = Modifier.padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            IosGroupedSection(
                title = "编辑第 ${safeActiveIdx + 1} 格物料信息（点击上方预览可切换槽位）",
                footer = "二维码将自动生成仿立创紧凑格式：{pm:型号,box:盒号,slot:格号}，并自动套用所选盒子的物料标签尺寸与拼版。"
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("物料型号 (pm)", color = c.secondaryText, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                        if (currentSlot != null) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(c.red.copy(alpha = 0.10f))
                                    .clickable {
                                        vm.clearLcscSlot(activeSlotIdx)
                                        pmDraft = ""
                                        pcDraft = ""
                                        hasPendingNewPm = false
                                        scannedBoxCellLock = null
                                    }
                                    .padding(horizontal = 7.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "清除此格", tint = c.red, modifier = Modifier.size(13.dp))
                                Text("清除此格", color = c.red, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }

                    // PM Model Input + Right-side QR Scan Button (supports LCSC bag QR & our material label QR)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IosTextField(
                            value = pmDraft,
                            onValueChange = {
                                pmDraft = it
                                hasPendingNewPm = it.isNotBlank()
                            },
                            placeholder = "扫描立创码/物料标签码，或手动输入",
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(c.blue.copy(alpha = 0.14f))
                                .clickable(onClick = onRequestScanLcscQr),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.QrCodeScanner,
                                contentDescription = "扫描嘉立创或物料标签二维码",
                                tint = c.blue,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                    }
                }

                IosHairlineDivider()

                // Box & Cell Picker inside card
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("存放盒子与格子", color = c.secondaryText, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = "扫盒码",
                                color = c.blue,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable { onRequestScanSelectBox() }
                            )
                            Text(
                                text = "管理盒子",
                                color = c.blue,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable { onOpenBoxManager() }
                            )
                        }
                    }

                    if (boxes.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(c.tertiaryFill)
                                .clickable { onOpenBoxManager() }
                                .padding(16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("暂无物料盒，点此去创建盒子和大小格子", color = c.blue, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        }
                    } else {
                        // Box selector chips
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            boxes.forEach { box ->
                                val isChosen = box.id == selectedBox?.id
                                Row(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(if (isChosen) c.blue.copy(alpha = 0.14f) else c.tertiaryFill)
                                        .border(
                                            width = 0.8.dp,
                                            color = if (isChosen) c.blue else c.separator.copy(alpha = 0.5f),
                                            shape = CircleShape
                                        )
                                        .clickable {
                                            scannedBoxCellLock = null
                                            vm.selectBoxForLcsc(box.id)
                                        }
                                        .padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.Inventory2,
                                        contentDescription = null,
                                        tint = if (isChosen) c.blue else c.secondaryText,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = "${box.name} (${box.boxCode})",
                                        color = if (isChosen) c.blue else c.primaryText,
                                        fontSize = 12.5.sp,
                                        fontWeight = if (isChosen) FontWeight.SemiBold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        // Visual Grid of the Selected Box (shows Big & Small cells!)
                        if (selectedBox != null) {
                            BoxGridVisualizer(
                                box = selectedBox,
                                selectedCellId = chosenCellId,
                                stagedSlotBadges = stagedBadgesForBox,
                                cellHeight = 52.dp,
                                onCellClick = { cell ->
                                    scannedBoxCellLock = null
                                    chosenCellId = cell.id
                                    // If user hasn't just scanned/typed a fresh new PM and taps an occupied cell,
                                    // automatically record that cell's material into the current quadrant!
                                    if (!hasPendingNewPm && cell.items.isNotEmpty()) {
                                        if (cell.items.size == 1) {
                                            val existing = cell.items.first()
                                            pmDraft = existing.pm
                                            pcDraft = existing.pc
                                            vm.assignLcscSlot(
                                                slotIndex = activeSlotIdx,
                                                pm = existing.pm,
                                                pc = existing.pc,
                                                boxId = selectedBox.id,
                                                cellId = cell.id,
                                                autoAdvance = true
                                            )
                                        } else {
                                            // Multiple materials in this cell: prefill first & let user tap any chip below
                                            val first = cell.items.first()
                                            pmDraft = first.pm
                                            pcDraft = first.pc
                                            vm.showToast("格位 ${cell.label} 有 ${cell.items.size} 种物料，点下方型号一键录入")
                                        }
                                    }
                                }
                            )

                            val targetCell = selectedBox.findCellById(chosenCellId.orEmpty())

                            // If the selected cell has multiple existing materials, show 1-tap quick pick chips
                            if (targetCell != null && targetCell.items.size > 1) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = "格位「${targetCell.label}」已有物料（点击一键录入）：",
                                        color = c.secondaryText,
                                        fontSize = 12.sp
                                    )
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        targetCell.items.forEach { item ->
                                            IosActionChip(
                                                label = item.pm,
                                                icon = Icons.Rounded.Check,
                                                tint = c.green,
                                                onClick = {
                                                    pmDraft = item.pm
                                                    pcDraft = item.pc
                                                    hasPendingNewPm = false
                                                    vm.assignLcscSlot(
                                                        slotIndex = activeSlotIdx,
                                                        pm = item.pm,
                                                        pc = item.pc,
                                                        boxId = selectedBox.id,
                                                        cellId = targetCell.id,
                                                        autoAdvance = true
                                                    )
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            val previewQrText = if (pmDraft.isNotBlank() && targetCell != null) {
                                LcscQrCodec.encodeMaterialQr(pmDraft, selectedBox.boxCode, targetCell.label)
                            } else {
                                "点击已有物料的格子可直接自动录入，或扫码后选空格写入"
                            }
                            Text(
                                text = "二维码内容：$previewQrText",
                                color = c.tertiaryText,
                                fontSize = 11.5.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )

                            IosPrimaryButton(
                                text = "确认写入 ${slotLabels.getOrElse(safeActiveIdx) { "第 ${safeActiveIdx + 1} 格" }} 并入库",
                                icon = Icons.Rounded.Check,
                                color = c.green,
                                enabled = pmDraft.isNotBlank() && targetCell != null,
                                onClick = {
                                    if (targetCell != null) {
                                        hasPendingNewPm = false
                                        vm.assignLcscSlot(
                                            slotIndex = safeActiveIdx,
                                            pm = pmDraft,
                                            pc = pcDraft,
                                            boxId = selectedBox.id,
                                            cellId = targetCell.id,
                                            autoAdvance = true
                                        )
                                    }
                                }
                            )
                        }
                    }
                }
            }

            // 5. Big Print Label Button
            IosPrimaryButton(
                text = "打印物料标签 (${sheet.filledCount}/${sheet.slotCount} · ${tpl.widthMm.toInt()}×${tpl.heightMm.toInt()}mm)",
                icon = Icons.Rounded.Print,
                enabled = sheet.filledCount > 0,
                onClick = { vm.sendLcscSheetToPrint() }
            )
        }
    }
}
