package com.niimprint.b2pro.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeveloperBoard
import androidx.compose.material.icons.rounded.Flip
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LocalOffer
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.niimprint.b2pro.model.BoxMaterialMatch
import com.niimprint.b2pro.model.LcscQrCodec
import com.niimprint.b2pro.model.PcbBoard
import com.niimprint.b2pro.model.PcbBomGroup
import com.niimprint.b2pro.model.PcbComponent
import com.niimprint.b2pro.model.PcbInventoryMatcher
import com.niimprint.b2pro.model.StorageBox
import com.niimprint.b2pro.ui.PrinterAppViewModel
import com.niimprint.b2pro.ui.components.BoxGridVisualizer
import com.niimprint.b2pro.ui.components.IosActionChip
import com.niimprint.b2pro.ui.components.IosGroupedSection
import com.niimprint.b2pro.ui.components.IosHairlineDivider
import com.niimprint.b2pro.ui.components.IosPrimaryButton
import com.niimprint.b2pro.ui.components.IosSearchBar
import com.niimprint.b2pro.ui.components.IosSecondaryButton
import com.niimprint.b2pro.ui.components.IosSegmentedControl
import com.niimprint.b2pro.ui.components.IosSheetHandle
import com.niimprint.b2pro.ui.components.JlcCloudProjectBrowserSheet
import com.niimprint.b2pro.ui.components.JlcCloudUiState
import com.niimprint.b2pro.ui.components.JlcWebLoginDialog
import com.niimprint.b2pro.ui.components.PcbCanvasViewer
import com.niimprint.b2pro.ui.components.PcbLayerVisibility
import com.niimprint.b2pro.ui.components.PcbViewSide
import com.niimprint.b2pro.ui.theme.IosTheme
import java.util.Locale

private enum class BomFilter(val label: String) {
    ALL("全部"),
    IN_STOCK("已入盒"),
    MISSING("缺料"),
    UNSOLDERED("未焊")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PcbScreen(
    vm: PrinterAppViewModel,
    scannedPcbMaterialEvent: Pair<Long, String>?,
    onConsumeScannedPcbMaterial: () -> Unit,
    scannedCellMaterialEvent: Pair<Long, String>?,
    onConsumeScannedCellMaterial: () -> Unit,
    onRequestImportPcbFile: () -> Unit,
    onRequestScanPcbMaterial: () -> Unit,
    onRequestScanMaterialForCell: () -> Unit,
    onJumpToLcscPrint: () -> Unit
) {
    val c = IosTheme.colors
    val boards by vm.pcbBoards.collectAsState()
    val activePcbId by vm.activePcbId.collectAsState()
    val isImporting by vm.isImportingPcb.collectAsState()
    val boxes by vm.storageBoxes.collectAsState()
    val jlcState by vm.jlcCloudState.collectAsState()
    val showJlcLogin by vm.showJlcLoginDialog.collectAsState()
    val showJlcBrowser by vm.showJlcProjectBrowser.collectAsState()

    val activeBoard = boards.firstOrNull { it.id == activePcbId } ?: boards.firstOrNull()

    var viewSide by remember(activeBoard?.id) { mutableStateOf(PcbViewSide.TOP) }
    var mirrorHorizontal by remember(activeBoard?.id) { mutableStateOf(false) }
    var layerVis by remember { mutableStateOf(PcbLayerVisibility()) }
    var expandedCanvas by remember { mutableStateOf(false) }
    var resetViewTrigger by remember { mutableIntStateOf(0) }

    var selectedCompId by remember(activeBoard?.id) { mutableStateOf<String?>(null) }
    var highlightedBomKey by remember(activeBoard?.id) { mutableStateOf<String?>(null) }
    var bomFilter by remember { mutableStateOf(BomFilter.ALL) }
    var searchQuery by remember { mutableStateOf("") }

    var showDeleteConfirm by remember { mutableStateOf(false) }
    var pendingAssignPart by remember { mutableStateOf<Pair<String, String>?>(null) } // (pm, lcscCode)
    var showBatchMissingSheet by remember { mutableStateOf(false) }
    // Keep BoxDetailSheet directly overlaid on PcbScreen so dismissing preserves exact PCB scroll position!
    var inspectedBoxOnPcb by remember { mutableStateOf<Pair<String, String>?>(null) } // (boxId, cellId)

    // Auto mirror when switching to bottom layer (classic soldering flip)
    LaunchedEffect(viewSide) {
        mirrorHorizontal = (viewSide == PcbViewSide.BOTTOM)
    }

    // Handle QR scan right from PCB search bar (supports original LCSC QR & our own material QR)
    LaunchedEffect(scannedPcbMaterialEvent?.first) {
        if (scannedPcbMaterialEvent != null) {
            val raw = scannedPcbMaterialEvent.second
            onConsumeScannedPcbMaterial()
            val parsed = LcscQrCodec.parse(raw)
            val scannedPm = parsed.pm?.trim().orEmpty()
            val scannedPc = parsed.pc?.trim().orEmpty()
            val fallbackQuery = scannedPm.ifBlank { scannedPc.ifBlank { raw.trim() } }

            val board = activeBoard
            if (board != null && fallbackQuery.isNotBlank()) {
                val normPm = normalizeScanToken(scannedPm)
                val normPc = normalizeScanToken(scannedPc)
                val normRaw = normalizeScanToken(fallbackQuery)
                val bomGroups = PcbInventoryMatcher.buildBomGroups(board, boxes)

                val matchedGroup = bomGroups.firstOrNull { g ->
                    val gPm = normalizeScanToken(g.pm)
                    val gPc = normalizeScanToken(g.lcscCode)
                    (normPm.isNotEmpty() && gPm.isNotEmpty() && (gPm == normPm || gPm.contains(normPm) || normPm.contains(gPm))) ||
                        (normPc.isNotEmpty() && gPc.isNotEmpty() && gPc == normPc) ||
                        (normRaw.isNotEmpty() && (gPm == normRaw || gPc == normRaw || g.components.any { normalizeScanToken(it.designator) == normRaw }))
                } ?: bomGroups.firstOrNull { g ->
                    val q = fallbackQuery
                    g.pm.contains(q, ignoreCase = true) ||
                        g.lcscCode.contains(q, ignoreCase = true) ||
                        g.description.contains(q, ignoreCase = true)
                }

                bomFilter = BomFilter.ALL
                if (matchedGroup != null) {
                    searchQuery = matchedGroup.pm.ifBlank { matchedGroup.lcscCode.ifBlank { fallbackQuery } }
                    highlightedBomKey = matchedGroup.groupKey
                    val firstComp = matchedGroup.components.firstOrNull()
                    selectedCompId = firstComp?.id
                    if (matchedGroup.components.all { !it.isTopLayer }) {
                        viewSide = PcbViewSide.BOTTOM
                    } else if (matchedGroup.components.all { it.isTopLayer }) {
                        viewSide = PcbViewSide.TOP
                    }
                    val desList = matchedGroup.components.take(6).joinToString(",") { it.designator } +
                        if (matchedGroup.components.size > 6) "…" else ""
                    vm.showToast("已定位「${matchedGroup.displayTitle}」· 共 ${matchedGroup.totalCount} 处 ($desList)")
                } else {
                    searchQuery = fallbackQuery
                    vm.showToast("当前 PCB 未找到「$fallbackQuery」")
                }
            } else if (fallbackQuery.isNotBlank()) {
                searchQuery = fallbackQuery
            }
        }
    }

    if (activeBoard == null) {
        PcbEmptyState(
            isImporting = isImporting,
            jlcState = jlcState,
            onOpenJlcCloud = { vm.openJlcCloudFlow() },
            onImport = onRequestImportPcbFile
        )
    } else {
        PcbLoadedWorkspace(
            vm = vm,
            activeBoard = activeBoard,
            boards = boards,
            boxes = boxes,
            isImporting = isImporting,
            jlcState = jlcState,
            viewSide = viewSide,
            onViewSideChange = { viewSide = it },
            mirrorHorizontal = mirrorHorizontal,
            onMirrorChange = { mirrorHorizontal = it },
            layerVis = layerVis,
            onLayerVisChange = { layerVis = it },
            expandedCanvas = expandedCanvas,
            onExpandedChange = { expandedCanvas = it },
            resetViewTrigger = resetViewTrigger,
            onResetView = { resetViewTrigger++ },
            selectedCompId = selectedCompId,
            onSelectedCompIdChange = { selectedCompId = it },
            highlightedBomKey = highlightedBomKey,
            onHighlightedBomKeyChange = { highlightedBomKey = it },
            bomFilter = bomFilter,
            onBomFilterChange = { bomFilter = it },
            searchQuery = searchQuery,
            onSearchQueryChange = { searchQuery = it },
            onRequestScanPcbMaterial = onRequestScanPcbMaterial,
            onRequestImportPcbFile = onRequestImportPcbFile,
            onOpenJlcCloud = { vm.openJlcCloudFlow() },
            onRequestDelete = { showDeleteConfirm = true },
            onPendingAssignPart = { pendingAssignPart = it },
            onShowBatchMissing = { showBatchMissingSheet = true },
            onInspectBoxCellInline = { boxId, cellId ->
                inspectedBoxOnPcb = boxId to cellId
            },
            onJumpToLcscPrint = onJumpToLcscPrint
        )
    }

    // Inline Storage Box Detail Sheet right over PCB page (preserves exact PCB scroll & zoom on dismiss!)
    val inlineBoxTarget = inspectedBoxOnPcb
    val inlineBox = inlineBoxTarget?.let { (bId, _) -> boxes.firstOrNull { it.id == bId } }
    if (inlineBox != null && inlineBoxTarget != null) {
        BoxDetailSheet(
            box = inlineBox,
            highlightedCellId = inlineBoxTarget.second,
            vm = vm,
            scannedCellMaterialEvent = scannedCellMaterialEvent,
            onConsumeScannedCellMaterial = onConsumeScannedCellMaterial,
            onRequestScanMaterialForCell = onRequestScanMaterialForCell,
            onDismiss = { inspectedBoxOnPcb = null }
        )
    }

    // JLC Cloud Login WebView Dialog
    if (showJlcLogin) {
        JlcWebLoginDialog(
            onAuthCodeCaptured = { code, cookie -> vm.onJlcAuthCodeCaptured(code, cookie) },
            onCheckCookiesLogin = { cookie -> vm.checkJlcCookiesAfterWebLogin(cookie) },
            onDismiss = { vm.dismissJlcLoginDialog() }
        )
    }

    // JLC Cloud Project & PCB Selector Sheet
    if (showJlcBrowser) {
        JlcCloudProjectBrowserSheet(
            state = jlcState,
            onRefreshProjects = { vm.refreshJlcProjects() },
            onSelectProject = { proj -> vm.selectJlcCloudProject(proj) },
            onBackToProjects = { vm.backToJlcProjectList() },
            onSelectPcb = { bundle, pcb -> vm.downloadAndLoadJlcPcb(bundle, pcb) },
            onLogout = { vm.logoutJlcAccount() },
            onDismiss = { vm.dismissJlcProjectBrowser() }
        )
    }

    // Delete PCB Confirm Dialog
    if (showDeleteConfirm && activeBoard != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = c.cardBackground,
            title = { Text("删除 PCB 项目？", color = c.primaryText, fontWeight = FontWeight.Bold) },
            text = { Text("将把「${activeBoard.title}」及其焊接勾选记录移入底部「回收站」（可随时恢复），不影响你的物料盒库存。", color = c.secondaryText, fontSize = 13.5.sp) },
            confirmButton = {
                TextButton(onClick = {
                    vm.deletePcbBoard(activeBoard.id)
                    showDeleteConfirm = false
                }) { Text("删除", color = c.red, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("取消", color = c.secondaryText) }
            }
        )
    }

    // Single Missing Part -> Assign to Box & Cell + Send to LCSC Label Sheet
    val assignPart = pendingAssignPart
    if (assignPart != null) {
        AssignPcbPartToBoxSheet(
            pm = assignPart.first,
            lcscCode = assignPart.second,
            boxes = boxes,
            onAssignAndQueue = { boxId, cellId ->
                vm.sendPcbMaterialToLcscSheet(
                    pm = assignPart.first,
                    lcscCode = assignPart.second,
                    boxId = boxId,
                    cellId = cellId,
                    alsoSaveToBox = true
                )
                pendingAssignPart = null
                onJumpToLcscPrint()
            },
            onDismiss = { pendingAssignPart = null }
        )
    }

    // Batch Queue All Missing Parts -> Pick Target Box
    if (showBatchMissingSheet && activeBoard != null) {
        val missingGroups = remember(activeBoard, boxes) {
            PcbInventoryMatcher.buildBomGroups(activeBoard, boxes).filter { !it.hasStock }
        }
        BatchAssignMissingSheet(
            missingGroups = missingGroups,
            boxes = boxes,
            onConfirmBox = { targetBoxId ->
                vm.batchQueueMissingPcbMaterialsToBox(
                    items = missingGroups.map { it.displayTitle to it.lcscCode },
                    targetBoxId = targetBoxId
                )
                showBatchMissingSheet = false
                onJumpToLcscPrint()
            },
            onDismiss = { showBatchMissingSheet = false }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PcbLoadedWorkspace(
    vm: PrinterAppViewModel,
    activeBoard: PcbBoard,
    boards: List<PcbBoard>,
    boxes: List<StorageBox>,
    isImporting: Boolean,
    jlcState: JlcCloudUiState,
    viewSide: PcbViewSide,
    onViewSideChange: (PcbViewSide) -> Unit,
    mirrorHorizontal: Boolean,
    onMirrorChange: (Boolean) -> Unit,
    layerVis: PcbLayerVisibility,
    onLayerVisChange: (PcbLayerVisibility) -> Unit,
    expandedCanvas: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    resetViewTrigger: Int,
    onResetView: () -> Unit,
    selectedCompId: String?,
    onSelectedCompIdChange: (String?) -> Unit,
    highlightedBomKey: String?,
    onHighlightedBomKeyChange: (String?) -> Unit,
    bomFilter: BomFilter,
    onBomFilterChange: (BomFilter) -> Unit,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onRequestScanPcbMaterial: () -> Unit,
    onRequestImportPcbFile: () -> Unit,
    onOpenJlcCloud: () -> Unit,
    onRequestDelete: () -> Unit,
    onPendingAssignPart: (Pair<String, String>) -> Unit,
    onShowBatchMissing: () -> Unit,
    onInspectBoxCellInline: (boxId: String, cellId: String) -> Unit,
    onJumpToLcscPrint: () -> Unit
) {
    val c = IosTheme.colors

    val bomGroups = remember(activeBoard, boxes) {
        PcbInventoryMatcher.buildBomGroups(activeBoard, boxes)
    }
    val inStockGroups = remember(bomGroups) { bomGroups.count { it.hasStock } }
    val missingGroups = remember(bomGroups) { bomGroups.filter { !it.hasStock } }
    val selectedComp = activeBoard.components.firstOrNull { it.id == selectedCompId }
    val selectedGroup = selectedComp?.let { comp -> bomGroups.firstOrNull { it.groupKey == comp.bomGroupKey } }
        ?: highlightedBomKey?.let { key -> bomGroups.firstOrNull { it.groupKey == key } }

    val filteredGroups = remember(bomGroups, bomFilter, searchQuery) {
        val q = searchQuery.trim()
        bomGroups.filter { group ->
            val passFilter = when (bomFilter) {
                BomFilter.ALL -> true
                BomFilter.IN_STOCK -> group.hasStock
                BomFilter.MISSING -> !group.hasStock
                BomFilter.UNSOLDERED -> !group.allSoldered
            }
            if (!passFilter) return@filter false
            if (q.isEmpty()) return@filter true
            group.pm.contains(q, ignoreCase = true) ||
                group.lcscCode.contains(q, ignoreCase = true) ||
                group.footprintName.contains(q, ignoreCase = true) ||
                group.description.contains(q, ignoreCase = true) ||
                group.components.any { it.designator.contains(q, ignoreCase = true) }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.groupedBackground)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. JLC Cloud + Local Import Row + PCB Dropdown Selector
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IosActionChip(
                label = when {
                    jlcState.isCheckingSession -> "验证登录…"
                    jlcState.user != null -> "嘉立创云端 · ${jlcState.user.displayName}"
                    else -> "登录嘉立创拉取"
                },
                icon = Icons.Rounded.CloudDownload,
                tint = c.green,
                onClick = onOpenJlcCloud
            )
            IosActionChip(
                label = if (isImporting) "解析中…" else "本地文件",
                icon = Icons.Rounded.Add,
                tint = c.blue,
                onClick = { if (!isImporting) onRequestImportPcbFile() }
            )
        }

        // Dropdown selector for switching between multiple loaded PCBs
        var pcbDropdownExpanded by remember { mutableStateOf(false) }
        Box(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(13.dp))
                    .background(c.cardBackground)
                    .border(0.75.dp, c.separator.copy(alpha = 0.7f), RoundedCornerShape(13.dp))
                    .clickable { pcbDropdownExpanded = true }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(c.blue.copy(alpha = 0.13f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.DeveloperBoard, contentDescription = null, tint = c.blue, modifier = Modifier.size(18.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = activeBoard.title,
                        color = c.primaryText,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = String.format(
                            Locale.US,
                            "当前 PCB (共 %d 个) · %.1f×%.1fmm · %d 颗元件",
                            boards.size,
                            activeBoard.widthMm,
                            activeBoard.heightMm,
                            activeBoard.components.size
                        ),
                        color = c.secondaryText,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "切换 PCB",
                    tint = c.secondaryText,
                    modifier = Modifier.size(22.dp)
                )
            }

            DropdownMenu(
                expanded = pcbDropdownExpanded,
                onDismissRequest = { pcbDropdownExpanded = false },
                modifier = Modifier
                    .fillMaxWidth(0.88f)
                    .background(c.cardBackground)
            ) {
                boards.forEach { board ->
                    val selected = board.id == activeBoard.id
                    DropdownMenuItem(
                        text = {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = board.title,
                                        color = if (selected) c.blue else c.primaryText,
                                        fontSize = 14.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = String.format(
                                            Locale.US,
                                            "%.1f×%.1fmm · %d 颗元件 · %s",
                                            board.widthMm,
                                            board.heightMm,
                                            board.components.size,
                                            board.sourceFormat.uppercase()
                                        ),
                                        color = c.tertiaryText,
                                        fontSize = 11.sp
                                    )
                                }
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = "已选中",
                                        tint = c.blue,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        },
                        onClick = {
                            pcbDropdownExpanded = false
                            vm.selectActivePcb(board.id)
                        }
                    )
                }
            }
        }

        // 2. Interactive 2D PCB Canvas Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(c.cardBackground)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Board Header + Quick Actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = activeBoard.title,
                        color = c.primaryText,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = String.format(
                            Locale.US,
                            "%.1f×%.1fmm · %d 颗元件 · %d 种BOM · %s",
                            activeBoard.widthMm,
                            activeBoard.heightMm,
                            activeBoard.components.size,
                            bomGroups.size,
                            activeBoard.sourceFormat.uppercase()
                        ),
                        color = c.secondaryText,
                        fontSize = 11.5.sp
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.Print,
                    contentDescription = "打印PCB丝印贴纸",
                    tint = c.blue,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(c.blue.copy(alpha = 0.12f))
                        .clickable { vm.sendPcbAssemblyStickerToPrint(activeBoard, viewSide) }
                        .padding(7.dp)
                )
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "删除PCB项目",
                    tint = c.red,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(c.red.copy(alpha = 0.10f))
                        .clickable { onRequestDelete() }
                        .padding(7.dp)
                )
            }

            // View Side Switch (Top / Bottom / Both)
            IosSegmentedControl(
                items = PcbViewSide.entries.map { it.label },
                selectedIndex = PcbViewSide.entries.indexOf(viewSide),
                onSelect = { idx -> onViewSideChange(PcbViewSide.entries[idx]) }
            )

            // Interactive 2D Canvas
            PcbCanvasViewer(
                board = activeBoard,
                viewSide = viewSide,
                mirrorHorizontal = mirrorHorizontal,
                layers = layerVis,
                selectedComponentId = selectedCompId,
                highlightedBomKey = highlightedBomKey,
                resetViewTrigger = resetViewTrigger,
                onSelectComponent = { comp ->
                    onSelectedCompIdChange(comp?.id)
                    onHighlightedBomKeyChange(comp?.bomGroupKey)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (expandedCanvas) 440.dp else 255.dp)
            )

            // Canvas Toolbar: Zoom Reset, Mirror, Expand, Layer toggles
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IosActionChip(
                    label = if (expandedCanvas) "收起画布" else "放大画布",
                    icon = if (expandedCanvas) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                    selected = expandedCanvas,
                    onClick = { onExpandedChange(!expandedCanvas) }
                )
                IosActionChip(
                    label = "复位视角",
                    icon = Icons.Rounded.CenterFocusStrong,
                    onClick = onResetView
                )
                IosActionChip(
                    label = "水平镜像",
                    icon = Icons.Rounded.Flip,
                    selected = mirrorHorizontal,
                    onClick = { onMirrorChange(!mirrorHorizontal) }
                )
                IosActionChip(
                    label = "走线",
                    icon = Icons.Rounded.Layers,
                    selected = layerVis.showTraces,
                    onClick = { onLayerVisChange(layerVis.copy(showTraces = !layerVis.showTraces)) }
                )
                IosActionChip(
                    label = "丝印",
                    icon = Icons.Rounded.Layers,
                    selected = layerVis.showSilk,
                    onClick = { onLayerVisChange(layerVis.copy(showSilk = !layerVis.showSilk)) }
                )
                IosActionChip(
                    label = "位号",
                    icon = Icons.Rounded.Layers,
                    selected = layerVis.showDesignators,
                    onClick = { onLayerVisChange(layerVis.copy(showDesignators = !layerVis.showDesignators)) }
                )
            }
        }

        // 3. Selected Component / BOM Inspector Card (instant box location & quick solder toggle!)
        if (selectedGroup != null) {
            SelectedPartInspectorCard(
                board = activeBoard,
                comp = selectedComp,
                group = selectedGroup,
                onToggleCompSoldered = { comp ->
                    vm.togglePcbComponentSoldered(activeBoard.id, comp.id)
                },
                onToggleGroupSoldered = { soldered ->
                    vm.setPcbBomGroupSoldered(activeBoard.id, selectedGroup.components.map { it.id }, soldered)
                },
                onJumpToBoxCell = onInspectBoxCellInline,
                onPrintOrAssignLabel = {
                    val firstMatch = selectedGroup.boxMatches.firstOrNull()
                    if (firstMatch != null) {
                        vm.sendPcbMaterialToLcscSheet(
                            pm = selectedGroup.displayTitle,
                            lcscCode = selectedGroup.lcscCode,
                            boxId = firstMatch.boxId,
                            cellId = firstMatch.cellId,
                            alsoSaveToBox = false
                        )
                        onJumpToLcscPrint()
                    } else {
                        onPendingAssignPart(selectedGroup.displayTitle to selectedGroup.lcscCode)
                    }
                }
            )
        }

        // 4. Soldering Progress & Inventory Match Summary Card
        val totalComps = activeBoard.components.size.coerceAtLeast(1)
        val solderedCount = activeBoard.solderedCount
        val progress = solderedCount.toFloat() / totalComps.toFloat()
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
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "焊接进度：$solderedCount / ${activeBoard.components.size} 颗 (${(progress * 100).toInt()}%)",
                    color = c.primaryText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                if (solderedCount > 0) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .background(c.secondaryFill)
                            .clickable { vm.resetPcbSolderProgress(activeBoard.id) }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(Icons.Rounded.RestartAlt, contentDescription = null, tint = c.secondaryText, modifier = Modifier.size(14.dp))
                        Text("重置", color = c.secondaryText, fontSize = 11.5.sp)
                    }
                }
            }
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(7.dp)
                    .clip(CircleShape),
                color = c.green,
                trackColor = c.secondaryFill
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                PcbStatItem("已入盒", "$inStockGroups 种", c.green)
                PcbStatItem("缺料未入盒", "${missingGroups.size} 种", if (missingGroups.isEmpty()) c.tertiaryText else c.orange)
                PcbStatItem("BOM 总计", "${bomGroups.size} 种", c.blue)
            }
            if (missingGroups.isNotEmpty() && boxes.isNotEmpty()) {
                IosSecondaryButton(
                    text = "一键将 ${missingGroups.size} 种缺料录入物料盒并打标",
                    tint = c.orange,
                    onClick = onShowBatchMissing,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // 5. BOM Search + QR Locate Scan Button + Filter Chips
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IosSearchBar(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                placeholder = "搜位号/型号/立创号，或右侧扫码定位",
                modifier = Modifier.weight(1f)
            )
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(c.blue.copy(alpha = 0.14f))
                    .clickable(onClick = onRequestScanPcbMaterial),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.QrCodeScanner,
                    contentDescription = "扫码定位物料",
                    tint = c.blue,
                    modifier = Modifier.size(21.dp)
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            BomFilter.entries.forEach { filter ->
                val count = when (filter) {
                    BomFilter.ALL -> bomGroups.size
                    BomFilter.IN_STOCK -> inStockGroups
                    BomFilter.MISSING -> missingGroups.size
                    BomFilter.UNSOLDERED -> bomGroups.count { !it.allSoldered }
                }
                IosActionChip(
                    label = "${filter.label} ($count)",
                    icon = when (filter) {
                        BomFilter.IN_STOCK -> Icons.Rounded.Inventory2
                        BomFilter.MISSING -> Icons.Rounded.WarningAmber
                        BomFilter.UNSOLDERED -> Icons.Rounded.RadioButtonUnchecked
                        BomFilter.ALL -> Icons.Rounded.DeveloperBoard
                    },
                    selected = bomFilter == filter,
                    onClick = { onBomFilterChange(filter) }
                )
            }
        }

        // 6. Grouped BOM List with Live Box Matching & Per-Component Soldering Chips
        IosGroupedSection(
            title = "BOM 物料清单 (${filteredGroups.size})",
            footer = "点击型号或位号可在上方 PCB 图联动高亮全部同型号焊盘；点击绿色盒格标签可直接跳转到对应物料盒。"
        ) {
            if (filteredGroups.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("没有符合条件的 BOM 物料", color = c.tertiaryText, fontSize = 13.5.sp)
                }
            } else {
                filteredGroups.forEachIndexed { idx, group ->
                    val isGroupHighlighted = highlightedBomKey == group.groupKey
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(if (isGroupHighlighted) c.blue.copy(alpha = 0.08f) else Color.Transparent)
                            .clickable {
                                onHighlightedBomKeyChange(group.groupKey)
                                onSelectedCompIdChange(group.components.firstOrNull()?.id)
                            }
                            .padding(horizontal = 12.dp, vertical = 11.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            Icon(
                                imageVector = if (group.allSoldered) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                contentDescription = "标记整组已焊",
                                tint = if (group.allSoldered) c.green else c.tertiaryText,
                                modifier = Modifier
                                    .size(23.dp)
                                    .clickable {
                                        vm.setPcbBomGroupSoldered(
                                            activeBoard.id,
                                            group.components.map { it.id },
                                            !group.allSoldered
                                        )
                                    }
                            )

                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = group.displayTitle,
                                        color = if (group.allSoldered) c.tertiaryText else c.primaryText,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    Text(
                                        text = "×${group.totalCount}",
                                        color = c.blue,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(c.blue.copy(alpha = 0.12f))
                                            .padding(horizontal = 5.dp, vertical = 1.dp)
                                    )
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (group.lcscCode.isNotBlank()) {
                                        Text(group.lcscCode, color = c.blue, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                    }
                                    if (group.footprintName.isNotBlank()) {
                                        Text(
                                            group.footprintName,
                                            color = c.secondaryText,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                if (group.description.isNotBlank()) {
                                    Text(
                                        text = group.description,
                                        color = c.tertiaryText,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(c.blue.copy(alpha = 0.12f))
                                    .clickable {
                                        val firstMatch = group.boxMatches.firstOrNull()
                                        if (firstMatch != null) {
                                            vm.sendPcbMaterialToLcscSheet(
                                                pm = group.displayTitle,
                                                lcscCode = group.lcscCode,
                                                boxId = firstMatch.boxId,
                                                cellId = firstMatch.cellId,
                                                alsoSaveToBox = false
                                            )
                                            onJumpToLcscPrint()
                                        } else {
                                            onPendingAssignPart(group.displayTitle to group.lcscCode)
                                        }
                                    }
                                    .padding(horizontal = 8.dp, vertical = 5.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Icon(Icons.Rounded.LocalOffer, contentDescription = null, tint = c.blue, modifier = Modifier.size(13.dp))
                                    Text(
                                        text = if (group.hasStock) "打标" else "入盒打标",
                                        color = c.blue,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.padding(start = 32.dp)
                        ) {
                            if (group.boxMatches.isEmpty()) {
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(c.orange.copy(alpha = 0.13f))
                                        .clickable { onPendingAssignPart(group.displayTitle to group.lcscCode) }
                                        .padding(horizontal = 7.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = c.orange, modifier = Modifier.size(12.dp))
                                    Text("未在物料盒中找到 · 点此入盒", color = c.orange, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                }
                            } else {
                                group.boxMatches.forEach { m ->
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(c.green.copy(alpha = 0.14f))
                                            .clickable { onInspectBoxCellInline(m.boxId, m.cellId) }
                                            .padding(horizontal = 7.dp, vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(Icons.Rounded.Inventory2, contentDescription = null, tint = c.green, modifier = Modifier.size(12.dp))
                                        Text(
                                            text = "${m.boxName} (${m.boxCode}) · 格 ${m.cellLabel}",
                                            color = c.green,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.padding(start = 32.dp)
                        ) {
                            group.components.forEach { comp ->
                                val isSel = comp.id == selectedCompId
                                val isSol = comp.id in activeBoard.solderedIds
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(7.dp))
                                        .background(
                                            when {
                                                isSel -> c.blue
                                                isSol -> c.green.copy(alpha = 0.15f)
                                                else -> c.secondaryFill
                                            }
                                        )
                                        .clickable {
                                            onSelectedCompIdChange(comp.id)
                                            onHighlightedBomKeyChange(group.groupKey)
                                            if (viewSide == PcbViewSide.TOP && !comp.isTopLayer) onViewSideChange(PcbViewSide.BOTTOM)
                                            if (viewSide == PcbViewSide.BOTTOM && comp.isTopLayer) onViewSideChange(PcbViewSide.TOP)
                                        }
                                        .padding(horizontal = 7.dp, vertical = 3.5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Text(
                                        text = comp.designator,
                                        color = when {
                                            isSel -> Color.White
                                            isSol -> c.green
                                            else -> c.primaryText
                                        },
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Icon(
                                        imageVector = if (isSol) Icons.Rounded.Check else Icons.Rounded.RadioButtonUnchecked,
                                        contentDescription = "切换已焊",
                                        tint = when {
                                            isSel -> Color.White
                                            isSol -> c.green
                                            else -> c.tertiaryText
                                        },
                                        modifier = Modifier
                                            .size(13.dp)
                                            .clickable { vm.togglePcbComponentSoldered(activeBoard.id, comp.id) }
                                    )
                                }
                            }
                        }
                    }
                    if (idx < filteredGroups.lastIndex) IosHairlineDivider(startIndent = 44.dp)
                }
            }
        }

        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun PcbEmptyState(
    isImporting: Boolean,
    jlcState: JlcCloudUiState,
    onOpenJlcCloud: () -> Unit,
    onImport: () -> Unit
) {
    val c = IosTheme.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.groupedBackground)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Spacer(Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .size(74.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(c.blue.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            if (isImporting || jlcState.isCheckingSession) {
                CircularProgressIndicator(color = c.blue, modifier = Modifier.size(34.dp), strokeWidth = 3.dp)
            } else {
                Icon(Icons.Rounded.DeveloperBoard, contentDescription = null, tint = c.blue, modifier = Modifier.size(40.dp))
            }
        }
        Text("加载嘉立创 PCB 工程", color = c.primaryText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(
            text = "支持直接登录嘉立创账号自动拉取云端所有项目并选择 PCB，也支持离线导入 .epro2 / .epro 本地工程文件。",
            color = c.secondaryText,
            fontSize = 13.5.sp,
            lineHeight = 19.sp
        )

        IosPrimaryButton(
            text = when {
                jlcState.isCheckingSession -> "正在检查登录状态…"
                jlcState.user != null -> "从嘉立创云端选择项目 (${jlcState.user.displayName})"
                else -> "登录嘉立创 · 自动拉取云端项目"
            },
            icon = Icons.Rounded.CloudDownload,
            color = c.green,
            enabled = !jlcState.isCheckingSession,
            onClick = onOpenJlcCloud
        )

        IosSecondaryButton(
            text = if (isImporting) "正在解析本地文件…" else "从本地导入 .epro2 / .epro 文件",
            onClick = onImport,
            modifier = Modifier.fillMaxWidth()
        )

        IosGroupedSection(
            title = "支持的核心功能",
            footer = "小提示：登录嘉立创后会记住登录状态，随时可切换云端任意项目中的 PCB；也支持从微信/QQ直接用轻印 Pro 打开本地工程。"
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PcbFeatureLine("嘉立创云端直连", "一键登录并拉取个人及团队空间全部项目，自由挑选任意项目中的 PCB")
                PcbFeatureLine("交互式 2D PCB 视图", "支持板框、焊盘、走线、过孔、丝印，双指缩放与顶/底层镜像切换")
                PcbFeatureLine("同型号全高亮 + 找料联动", "点选任意位号或 BOM 行，自动高亮全部同型号焊盘并显示在哪个物料盒哪一格")
                PcbFeatureLine("焊接进度 + 一键打标", "离线打勾焊接进度，缺料一键入盒打标或打印 40×30mm PCB 丝印贴纸")
            }
        }
    }
}

@Composable
private fun PcbFeatureLine(title: String, desc: String) {
    val c = IosTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("• $title", color = c.primaryText, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
        Text(desc, color = c.tertiaryText, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(start = 10.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SelectedPartInspectorCard(
    board: PcbBoard,
    comp: PcbComponent?,
    group: PcbBomGroup,
    onToggleCompSoldered: (PcbComponent) -> Unit,
    onToggleGroupSoldered: (Boolean) -> Unit,
    onJumpToBoxCell: (String, String) -> Unit,
    onPrintOrAssignLabel: () -> Unit
) {
    val c = IosTheme.colors
    val compSoldered = comp != null && comp.id in board.solderedIds
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(c.cardBackground)
            .border(1.dp, c.blue.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 1. Header Row: Designator pill + Part model + Top-right Label Action Pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (comp != null) {
                Text(
                    text = comp.designator,
                    color = Color.White,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (compSoldered) c.green else c.blue)
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                )
            }
            Text(
                text = group.displayTitle,
                color = c.primaryText,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(c.blue.copy(alpha = 0.12f))
                    .clickable(onClick = onPrintOrAssignLabel)
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(Icons.Rounded.LocalOffer, contentDescription = null, tint = c.blue, modifier = Modifier.size(14.dp))
                Text(
                    text = if (group.hasStock) "去打标" else "入盒打标",
                    color = c.blue,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }

        // 2. Clean atomic metadata chips (never splits words across lines!)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (comp != null) {
                Text(
                    text = if (comp.isTopLayer) "顶层" else "底层",
                    color = c.secondaryText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(c.tertiaryFill)
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                )
            }
            Text(
                text = "同型号 ${group.totalCount} 颗",
                color = c.blue,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(c.blue.copy(alpha = 0.10f))
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            )
            if (group.lcscCode.isNotBlank()) {
                Text(
                    text = group.lcscCode,
                    color = c.secondaryText,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(c.tertiaryFill)
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                )
            }
            if (group.footprintName.isNotBlank()) {
                Text(
                    text = group.footprintName,
                    color = c.secondaryText,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(c.tertiaryFill)
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                )
            }
        }

        if (group.description.isNotBlank()) {
            Text(
                text = group.description,
                color = c.tertiaryText,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        // 3. Storage box stock status / location banner
        if (group.boxMatches.isEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(c.orange.copy(alpha = 0.12f))
                    .clickable(onClick = onPrintOrAssignLabel)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "⚠ 物料盒中暂无此型号",
                    color = c.orange,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
                Text(
                    text = "去入盒 →",
                    color = c.orange,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                group.boxMatches.forEach { m ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(c.green.copy(alpha = 0.13f))
                            .clickable { onJumpToBoxCell(m.boxId, m.cellId) }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Rounded.Inventory2, contentDescription = null, tint = c.green, modifier = Modifier.size(14.dp))
                        Text(
                            text = "${m.boxName} (${m.boxCode}) · 第 ${m.cellLabel} 格",
                            color = c.green,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "查看 →",
                            color = c.green,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // 4. Symmetric equal-width solder toggle buttons (zero crowding / zero vertical wrap)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (comp != null) {
                IosActionChip(
                    label = if (compSoldered) "已焊 ${comp.designator}" else "标为已焊 ${comp.designator}",
                    icon = if (compSoldered) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                    selected = compSoldered,
                    tint = if (compSoldered) c.green else c.primaryText,
                    modifier = Modifier.weight(1f),
                    onClick = { onToggleCompSoldered(comp) }
                )
            }
            if (group.totalCount > 1) {
                IosActionChip(
                    label = if (group.allSoldered) "取消整组已焊" else "整组(${group.totalCount})已焊",
                    icon = Icons.Rounded.Check,
                    selected = group.allSoldered,
                    modifier = Modifier.weight(1f),
                    onClick = { onToggleGroupSoldered(!group.allSoldered) }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AssignPcbPartToBoxSheet(
    pm: String,
    lcscCode: String,
    boxes: List<StorageBox>,
    onAssignAndQueue: (boxId: String, cellId: String) -> Unit,
    onDismiss: () -> Unit
) {
    val c = IosTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedBoxId by remember(boxes) { mutableStateOf(boxes.firstOrNull()?.id) }
    val activeBox = boxes.firstOrNull { it.id == selectedBoxId } ?: boxes.firstOrNull()
    var selectedCellId by remember(activeBox?.id) {
        mutableStateOf(
            activeBox?.sortedCells()?.firstOrNull { it.items.isEmpty() }?.id
                ?: activeBox?.sortedCells()?.firstOrNull()?.id
        )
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("选定收纳盒与格位并打标", color = c.primaryText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(
                text = "物料：$pm" + if (lcscCode.isNotBlank()) " ($lcscCode)" else "",
                color = c.blue,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold
            )

            if (activeBox == null) {
                Text("请先在「物料盒」页面新建至少一个收纳盒。", color = c.orange, fontSize = 13.5.sp)
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    boxes.forEach { box ->
                        IosActionChip(
                            label = "${box.name} (${box.boxCode})",
                            icon = Icons.Rounded.Inventory2,
                            selected = box.id == activeBox.id,
                            onClick = { selectedBoxId = box.id }
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(c.cardBackground)
                        .padding(10.dp)
                ) {
                    BoxGridVisualizer(
                        box = activeBox,
                        selectedCellId = selectedCellId,
                        highlightedCellId = null,
                        cellHeight = 52.dp,
                        onCellClick = { cell -> selectedCellId = cell.id }
                    )
                }
                IosPrimaryButton(
                    text = "录入格位并送入「打印」打标",
                    icon = Icons.Rounded.LocalOffer,
                    enabled = selectedCellId != null,
                    onClick = {
                        selectedCellId?.let { cid -> onAssignAndQueue(activeBox.id, cid) }
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BatchAssignMissingSheet(
    missingGroups: List<PcbBomGroup>,
    boxes: List<StorageBox>,
    onConfirmBox: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val c = IosTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedBoxId by remember(boxes) { mutableStateOf(boxes.firstOrNull()?.id) }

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
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("一键入盒并打标 (${missingGroups.size} 种缺料)", color = c.primaryText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(
                text = "将按顺序自动分配到目标盒子的空格位，并按该盒标签模板自动填入「打印」待打区：",
                color = c.secondaryText,
                fontSize = 13.sp
            )
            IosGroupedSection(title = "选择目标物料盒") {
                boxes.forEachIndexed { idx, box ->
                    val emptyCnt = box.cells.count { it.items.isEmpty() }
                    val selected = box.id == selectedBoxId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedBoxId = box.id }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${box.name} (${box.boxCode})", color = c.primaryText, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                            Text("剩余 $emptyCnt 个空格 · 料签 ${box.materialTemplate.summaryLabel()}", color = c.secondaryText, fontSize = 12.sp)
                        }
                        Icon(
                            imageVector = if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                            contentDescription = null,
                            tint = if (selected) c.blue else c.tertiaryText,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    if (idx < boxes.lastIndex) IosHairlineDivider()
                }
            }
            IosPrimaryButton(
                text = "确认入盒并前往打标",
                icon = Icons.Rounded.LocalOffer,
                enabled = selectedBoxId != null,
                onClick = { selectedBoxId?.let(onConfirmBox) }
            )
        }
    }
}

@Composable
private fun PcbStatItem(label: String, value: String, accent: Color) {
    val c = IosTheme.colors
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(1.dp))
        Text(label, color = c.tertiaryText, fontSize = 11.sp)
    }
}

private fun normalizeScanToken(raw: String): String =
    raw.trim().uppercase().replace(" ", "").replace("_", "").replace("-", "")
