package com.niimprint.b2pro.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DeveloperBoard
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.RestoreFromTrash
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.niimprint.b2pro.model.BoxConflictResolution
import com.niimprint.b2pro.model.BoxRestoreCheck
import com.niimprint.b2pro.model.DeletedBoxEntry
import com.niimprint.b2pro.model.DeletedMaterialEntry
import com.niimprint.b2pro.model.DeletedPcbEntry
import com.niimprint.b2pro.model.MaterialRestoreCheck
import com.niimprint.b2pro.model.PcbConflictResolution
import com.niimprint.b2pro.model.PcbRestoreCheck
import com.niimprint.b2pro.model.RecycleBinConflictChecker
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
import com.niimprint.b2pro.ui.components.IosTextField
import com.niimprint.b2pro.ui.theme.IosTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun RecycleBinScreen(vm: PrinterAppViewModel) {
    val c = IosTheme.colors
    val bin by vm.recycleBin.collectAsState()
    val activeBoxes by vm.storageBoxes.collectAsState()
    val activePcbs by vm.pcbBoards.collectAsState()

    var subTab by remember { mutableIntStateOf(0) } // 0=物料, 1=物料盒, 2=PCB
    var searchQuery by remember { mutableStateOf("") }
    var showEmptyConfirm by remember { mutableStateOf(false) }

    // Conflict resolution sheet states
    var pendingBoxConflict by remember { mutableStateOf<Pair<DeletedBoxEntry, BoxRestoreCheck.BoxCodeConflict>?>(null) }
    var pendingMatConflict by remember { mutableStateOf<Pair<DeletedMaterialEntry, MaterialRestoreCheck>?>(null) }
    var pendingMatRelocate by remember { mutableStateOf<DeletedMaterialEntry?>(null) }
    var pendingPcbConflict by remember { mutableStateOf<Pair<DeletedPcbEntry, PcbRestoreCheck.ExistingPcbConflict>?>(null) }

    val dateFmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.CHINA) }

    val filteredMaterials = remember(bin.deletedMaterials, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) bin.deletedMaterials
        else bin.deletedMaterials.filter {
            it.material.pm.contains(q, ignoreCase = true) ||
                it.material.pc.contains(q, ignoreCase = true) ||
                it.sourceBoxName.contains(q, ignoreCase = true) ||
                it.sourceBoxCode.contains(q, ignoreCase = true) ||
                it.sourceCellLabel.contains(q, ignoreCase = true)
        }
    }

    val filteredBoxes = remember(bin.deletedBoxes, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) bin.deletedBoxes
        else bin.deletedBoxes.filter {
            it.box.name.contains(q, ignoreCase = true) ||
                it.box.boxCode.contains(q, ignoreCase = true) ||
                it.box.cells.any { cell -> cell.items.any { m -> m.pm.contains(q, ignoreCase = true) } }
        }
    }

    val filteredPcbs = remember(bin.deletedPcbs, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) bin.deletedPcbs
        else bin.deletedPcbs.filter {
            it.board.title.contains(q, ignoreCase = true)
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
        // 1. Compact Stats & Empty Bin Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(c.cardBackground)
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                TrashStatItem("已删物料", "${bin.deletedMaterials.size}", c.orange)
                TrashStatItem("已删物料盒", "${bin.deletedBoxes.size}", c.blue)
                TrashStatItem("已删 PCB", "${bin.deletedPcbs.size}", c.purple)
            }
            if (bin.totalCount > 0) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .background(c.red.copy(alpha = 0.11f))
                        .clickable { showEmptyConfirm = true }
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.Rounded.DeleteSweep, contentDescription = "清空回收站", tint = c.red, modifier = Modifier.size(16.dp))
                    Text("清空", color = c.red, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // 2. Category Segmented Control
        IosSegmentedControl(
            items = listOf(
                "物料 (${bin.deletedMaterials.size})",
                "物料盒 (${bin.deletedBoxes.size})",
                "PCB (${bin.deletedPcbs.size})"
            ),
            selectedIndex = subTab,
            onSelect = { subTab = it }
        )

        // 3. Search Bar
        IosSearchBar(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = "搜索已删除的物料型号、盒号或 PCB 名称"
        )

        // 4. Content List by Category
        when (subTab) {
            0 -> {
                IosGroupedSection(
                    title = "已删除的物料 (${filteredMaterials.size})",
                    footer = "恢复时自动检查原格位状态：若原格位空闲直接放回；若已被其他物料占用或原盒已删，会引导你共存、替换或另选新格位。"
                ) {
                    if (filteredMaterials.isEmpty()) {
                        EmptyTrashPlaceholder("暂无已删除的物料记录")
                    } else {
                        filteredMaterials.forEachIndexed { idx, entry ->
                            val check = remember(entry, activeBoxes, bin.deletedBoxes) {
                                RecycleBinConflictChecker.checkMaterialRestore(entry, activeBoxes, bin.deletedBoxes)
                            }
                            val (statusText, statusColor) = when (check) {
                                is MaterialRestoreCheck.CleanRestore -> "原位空闲" to c.green
                                is MaterialRestoreCheck.SamePmInCell -> "原位已有同型号" to c.blue
                                is MaterialRestoreCheck.CellOccupiedByOther -> "原位已被占用" to c.orange
                                is MaterialRestoreCheck.SourceMissing -> {
                                    if (check.deletedSourceBoxEntry != null) "原盒在回收站" to c.orange
                                    else "原格已不存在" to c.red
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(c.orange.copy(alpha = 0.13f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Rounded.Memory, contentDescription = null, tint = c.orange, modifier = Modifier.size(20.dp))
                                }
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = entry.material.pm,
                                        color = c.primaryText,
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "原位置：${entry.sourceBoxName} (${entry.sourceBoxCode}) · 格 ${entry.sourceCellLabel}",
                                        color = c.secondaryText,
                                        fontSize = 11.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = statusText,
                                            color = statusColor,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(statusColor.copy(alpha = 0.13f))
                                                .padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                        Text(
                                            text = "删于 ${dateFmt.format(Date(entry.deletedAt))}",
                                            color = c.tertiaryText,
                                            fontSize = 10.5.sp
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(c.green.copy(alpha = 0.14f))
                                        .clickable {
                                            when (check) {
                                                is MaterialRestoreCheck.CleanRestore -> {
                                                    vm.restoreDeletedMaterialToLocation(
                                                        entryId = entry.id,
                                                        targetBoxId = check.targetBox.id,
                                                        targetCellId = check.targetCell.id,
                                                        replaceExistingInCell = false
                                                    )
                                                }
                                                else -> {
                                                    pendingMatConflict = entry to check
                                                }
                                            }
                                        }
                                        .padding(horizontal = 9.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Icon(Icons.Rounded.Restore, contentDescription = "恢复", tint = c.green, modifier = Modifier.size(15.dp))
                                    Text("恢复", color = c.green, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "彻底删除",
                                    tint = c.red,
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clickable { vm.permanentlyDeleteMaterialFromBin(entry.id) }
                                )
                            }
                            if (idx < filteredMaterials.lastIndex) IosHairlineDivider(startIndent = 62.dp)
                        }
                    }
                }
            }

            1 -> {
                IosGroupedSection(
                    title = "已删除的物料盒 (${filteredBoxes.size})",
                    footer = "若恢复的物料盒与现有盒子编号冲突，可自由选择「合并到现有盒子」「生成新编号另存」或「覆盖现有盒子（原盒转入回收站）」。"
                ) {
                    if (filteredBoxes.isEmpty()) {
                        EmptyTrashPlaceholder("暂无已删除的物料盒")
                    } else {
                        filteredBoxes.forEachIndexed { idx, entry ->
                            val check = remember(entry, activeBoxes) {
                                RecycleBinConflictChecker.checkBoxRestore(entry, activeBoxes)
                            }
                            val hasConflict = check is BoxRestoreCheck.BoxCodeConflict
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(c.blue.copy(alpha = 0.13f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Rounded.Inventory2, contentDescription = null, tint = c.blue, modifier = Modifier.size(22.dp))
                                }
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = entry.box.name,
                                            color = c.primaryText,
                                            fontSize = 14.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = entry.box.boxCode,
                                            color = c.blue,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(c.blue.copy(alpha = 0.12f))
                                                .padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                    Text(
                                        text = "${entry.box.gridRows}×${entry.box.gridCols} (${entry.box.cells.size}格) · 含 ${entry.box.totalMaterialsCount} 种物料",
                                        color = c.secondaryText,
                                        fontSize = 11.5.sp
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = if (hasConflict) "盒号与现有冲突" else "可直接恢复",
                                            color = if (hasConflict) c.orange else c.green,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(4.dp))
                                                .background((if (hasConflict) c.orange else c.green).copy(alpha = 0.13f))
                                                .padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                        Text(
                                            text = "删于 ${dateFmt.format(Date(entry.deletedAt))}",
                                            color = c.tertiaryText,
                                            fontSize = 10.5.sp
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(c.green.copy(alpha = 0.14f))
                                        .clickable {
                                            when (check) {
                                                BoxRestoreCheck.NoConflict -> vm.restoreDeletedBoxDirect(entry.id)
                                                is BoxRestoreCheck.BoxCodeConflict -> pendingBoxConflict = entry to check
                                            }
                                        }
                                        .padding(horizontal = 9.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Icon(Icons.Rounded.Restore, contentDescription = "恢复", tint = c.green, modifier = Modifier.size(15.dp))
                                    Text("恢复", color = c.green, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "彻底删除",
                                    tint = c.red,
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clickable { vm.permanentlyDeleteBoxFromBin(entry.id) }
                                )
                            }
                            if (idx < filteredBoxes.lastIndex) IosHairlineDivider(startIndent = 64.dp)
                        }
                    }
                }
            }

            else -> {
                IosGroupedSection(
                    title = "已删除的 PCB 项目 (${filteredPcbs.size})",
                    footer = "恢复 PCB 时完整保留原有焊接打勾进度；若与现有同名 PCB 冲突，可合并进度、另存副本或覆盖。"
                ) {
                    if (filteredPcbs.isEmpty()) {
                        EmptyTrashPlaceholder("暂无已删除的 PCB 项目")
                    } else {
                        filteredPcbs.forEachIndexed { idx, entry ->
                            val check = remember(entry, activePcbs) {
                                RecycleBinConflictChecker.checkPcbRestore(entry, activePcbs)
                            }
                            val hasConflict = check is PcbRestoreCheck.ExistingPcbConflict
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(c.purple.copy(alpha = 0.13f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Rounded.DeveloperBoard, contentDescription = null, tint = c.purple, modifier = Modifier.size(22.dp))
                                }
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = entry.board.title,
                                        color = c.primaryText,
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = String.format(
                                            Locale.US,
                                            "%.1f×%.1fmm · %d 颗元件 · 已焊 %d 颗",
                                            entry.board.widthMm,
                                            entry.board.heightMm,
                                            entry.board.components.size,
                                            entry.board.solderedCount
                                        ),
                                        color = c.secondaryText,
                                        fontSize = 11.5.sp
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = if (hasConflict) "已有同名 PCB" else "可直接恢复",
                                            color = if (hasConflict) c.orange else c.green,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(4.dp))
                                                .background((if (hasConflict) c.orange else c.green).copy(alpha = 0.13f))
                                                .padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                        Text(
                                            text = "删于 ${dateFmt.format(Date(entry.deletedAt))}",
                                            color = c.tertiaryText,
                                            fontSize = 10.5.sp
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(c.green.copy(alpha = 0.14f))
                                        .clickable {
                                            when (check) {
                                                PcbRestoreCheck.NoConflict -> vm.restoreDeletedPcbDirect(entry.id)
                                                is PcbRestoreCheck.ExistingPcbConflict -> pendingPcbConflict = entry to check
                                            }
                                        }
                                        .padding(horizontal = 9.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Icon(Icons.Rounded.Restore, contentDescription = "恢复", tint = c.green, modifier = Modifier.size(15.dp))
                                    Text("恢复", color = c.green, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "彻底删除",
                                    tint = c.red,
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clickable { vm.permanentlyDeletePcbFromBin(entry.id) }
                                )
                            }
                            if (idx < filteredPcbs.lastIndex) IosHairlineDivider(startIndent = 64.dp)
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
    }

    // ==================== Dialogs & Conflict Resolution Sheets ====================

    // 1. Empty Recycle Bin Double Confirm
    if (showEmptyConfirm) {
        AlertDialog(
            onDismissRequest = { showEmptyConfirm = false },
            containerColor = c.cardBackground,
            title = { Text("确认清空回收站？", color = c.primaryText, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "将永久清除回收站内的 ${bin.deletedMaterials.size} 条物料、${bin.deletedBoxes.size} 个物料盒与 ${bin.deletedPcbs.size} 块 PCB，以及所有格子的灰态残留记录，操作不可撤销。",
                    color = c.secondaryText,
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.emptyRecycleBin()
                    showEmptyConfirm = false
                }) { Text("彻底清空", color = c.red, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showEmptyConfirm = false }) { Text("取消", color = c.secondaryText) }
            }
        )
    }

    // 2. Box Code Conflict Resolution Sheet
    val boxConflict = pendingBoxConflict
    if (boxConflict != null) {
        BoxRestoreConflictSheet(
            entry = boxConflict.first,
            conflict = boxConflict.second,
            onResolve = { resolution, customCode ->
                vm.restoreDeletedBoxWithResolution(boxConflict.first.id, resolution, customCode)
                pendingBoxConflict = null
            },
            onDismiss = { pendingBoxConflict = null }
        )
    }

    // 3. Material Restore Conflict Sheet
    val matConflict = pendingMatConflict
    if (matConflict != null) {
        MaterialRestoreConflictSheet(
            entry = matConflict.first,
            check = matConflict.second,
            onCoexist = { boxId, cellId ->
                vm.restoreDeletedMaterialToLocation(matConflict.first.id, boxId, cellId, replaceExistingInCell = false)
                pendingMatConflict = null
            },
            onReplace = { boxId, cellId ->
                vm.restoreDeletedMaterialToLocation(matConflict.first.id, boxId, cellId, replaceExistingInCell = true)
                pendingMatConflict = null
            },
            onRestoreWithDeletedBox = { deletedBoxEntryId ->
                vm.restoreDeletedMaterialAlongWithBox(matConflict.first.id, deletedBoxEntryId)
                pendingMatConflict = null
            },
            onPickOtherLocation = {
                val targetEntry = matConflict.first
                pendingMatConflict = null
                pendingMatRelocate = targetEntry
            },
            onDismiss = { pendingMatConflict = null }
        )
    }

    // 4. Relocate Deleted Material to Any Box & Cell Picker
    val relocateEntry = pendingMatRelocate
    if (relocateEntry != null) {
        RelocateMaterialToBoxSheet(
            entry = relocateEntry,
            boxes = activeBoxes,
            onConfirm = { boxId, cellId ->
                vm.restoreDeletedMaterialToLocation(relocateEntry.id, boxId, cellId, replaceExistingInCell = false)
                pendingMatRelocate = null
            },
            onDismiss = { pendingMatRelocate = null }
        )
    }

    // 5. PCB Conflict Resolution Sheet
    val pcbConflict = pendingPcbConflict
    if (pcbConflict != null) {
        PcbRestoreConflictSheet(
            entry = pcbConflict.first,
            conflict = pcbConflict.second,
            onResolve = { resolution ->
                vm.restoreDeletedPcbWithResolution(pcbConflict.first.id, resolution)
                pendingPcbConflict = null
            },
            onDismiss = { pendingPcbConflict = null }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BoxRestoreConflictSheet(
    entry: DeletedBoxEntry,
    conflict: BoxRestoreCheck.BoxCodeConflict,
    onResolve: (BoxConflictResolution, String?) -> Unit,
    onDismiss: () -> Unit
) {
    val c = IosTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var newCodeDraft by remember(conflict.suggestedNewCode) { mutableStateOf(conflict.suggestedNewCode) }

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
            Text("物料盒编号冲突", color = c.primaryText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(c.orange.copy(alpha = 0.13f))
                    .padding(12.dp)
            ) {
                Text(
                    text = "当前已存在编号为「${conflict.existingBox.boxCode}」的物料盒（${conflict.existingBox.name}，含 ${conflict.existingBox.totalMaterialsCount} 种物料）。\n要恢复的盒子「${entry.box.name}」含 ${entry.box.totalMaterialsCount} 种物料，请选择处理方式：",
                    color = c.orange,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp
                )
            }

            IosPrimaryButton(
                text = "合并物料到现有盒子（保留双方 · 推荐）",
                onClick = { onResolve(BoxConflictResolution.MERGE_INTO_EXISTING, null) }
            )

            IosGroupedSection(title = "或使用新编号恢复为独立盒子") {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    IosTextField(
                        value = newCodeDraft,
                        onValueChange = { newCodeDraft = it },
                        placeholder = "新盒子编号（如 ${conflict.suggestedNewCode}）"
                    )
                    IosPrimaryButton(
                        text = "以编号「${newCodeDraft.ifBlank { conflict.suggestedNewCode }}」另存恢复",
                        color = c.green,
                        onClick = { onResolve(BoxConflictResolution.RENAME_AS_NEW, newCodeDraft) }
                    )
                }
            }

            IosSecondaryButton(
                text = "覆盖现有盒子（原盒自动移入回收站）",
                tint = c.red,
                onClick = { onResolve(BoxConflictResolution.OVERWRITE_EXISTING, null) },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MaterialRestoreConflictSheet(
    entry: DeletedMaterialEntry,
    check: MaterialRestoreCheck,
    onCoexist: (boxId: String, cellId: String) -> Unit,
    onReplace: (boxId: String, cellId: String) -> Unit,
    onRestoreWithDeletedBox: (deletedBoxEntryId: String) -> Unit,
    onPickOtherLocation: () -> Unit,
    onDismiss: () -> Unit
) {
    val c = IosTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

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
            Text("恢复物料冲突处理", color = c.primaryText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(
                text = "待恢复物料：${entry.material.pm}" +
                    if (entry.material.pc.isNotBlank()) " (${entry.material.pc})" else "",
                color = c.blue,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold
            )

            when (check) {
                is MaterialRestoreCheck.CellOccupiedByOther -> {
                    val currentPms = check.occupyingItems.joinToString("、") { it.pm }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(c.orange.copy(alpha = 0.13f))
                            .padding(12.dp)
                    ) {
                        Text(
                            text = "原格位「${check.targetBox.name} · 格 ${check.targetCell.label}」目前已有其他物料：$currentPms",
                            color = c.orange,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp
                        )
                    }
                    IosPrimaryButton(
                        text = "恢复到其他盒子 / 空格位（推荐）",
                        onClick = onPickOtherLocation
                    )
                    IosPrimaryButton(
                        text = "与现有物料共存于原格位「${check.targetCell.label}」",
                        color = c.green,
                        onClick = { onCoexist(check.targetBox.id, check.targetCell.id) }
                    )
                    IosSecondaryButton(
                        text = "替换原格位物料（被替换物料移入回收站）",
                        tint = c.red,
                        onClick = { onReplace(check.targetBox.id, check.targetCell.id) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                is MaterialRestoreCheck.SamePmInCell -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(c.blue.copy(alpha = 0.12f))
                            .padding(12.dp)
                    ) {
                        Text(
                            text = "原格位「${check.targetBox.name} · 格 ${check.targetCell.label}」中已存在相同型号「${entry.material.pm}」。",
                            color = c.blue,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp
                        )
                    }
                    IosPrimaryButton(
                        text = "更新合并原格位中的同型号记录",
                        onClick = { onCoexist(check.targetBox.id, check.targetCell.id) }
                    )
                    IosSecondaryButton(
                        text = "改为恢复到其他盒子 / 格位",
                        onClick = onPickOtherLocation,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                is MaterialRestoreCheck.SourceMissing -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(c.orange.copy(alpha = 0.13f))
                            .padding(12.dp)
                    ) {
                        Text(
                            text = "原位置「${entry.sourceBoxName} (${entry.sourceBoxCode}) · 格 ${entry.sourceCellLabel}」当前已不存在。",
                            color = c.orange,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp
                        )
                    }
                    val deletedBox = check.deletedSourceBoxEntry
                    if (deletedBox != null) {
                        IosPrimaryButton(
                            text = "连同原物料盒「${deletedBox.box.name}」一起恢复",
                            color = c.green,
                            onClick = { onRestoreWithDeletedBox(deletedBox.id) }
                        )
                    }
                    IosPrimaryButton(
                        text = "选择现有物料盒与格位恢复",
                        onClick = onPickOtherLocation
                    )
                }

                is MaterialRestoreCheck.CleanRestore -> {
                    IosPrimaryButton(
                        text = "直接恢复到原格位",
                        onClick = { onCoexist(check.targetBox.id, check.targetCell.id) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RelocateMaterialToBoxSheet(
    entry: DeletedMaterialEntry,
    boxes: List<StorageBox>,
    onConfirm: (boxId: String, cellId: String) -> Unit,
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
            Text("选择恢复目标位置", color = c.primaryText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("物料：${entry.material.pm}", color = c.blue, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)

            if (activeBox == null) {
                Text("当前没有任何有效物料盒，请先在「物料盒」页面新建或先恢复已删除的物料盒。", color = c.orange, fontSize = 13.sp)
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
                val chosen = activeBox.findCellById(selectedCellId.orEmpty())
                IosPrimaryButton(
                    text = "恢复到「${activeBox.name} · 格 ${chosen?.label ?: ""}」",
                    icon = Icons.Rounded.Restore,
                    color = c.green,
                    enabled = selectedCellId != null,
                    onClick = { selectedCellId?.let { cid -> onConfirm(activeBox.id, cid) } }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PcbRestoreConflictSheet(
    entry: DeletedPcbEntry,
    conflict: PcbRestoreCheck.ExistingPcbConflict,
    onResolve: (PcbConflictResolution) -> Unit,
    onDismiss: () -> Unit
) {
    val c = IosTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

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
            Text("PCB 项目冲突处理", color = c.primaryText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(c.orange.copy(alpha = 0.13f))
                    .padding(12.dp)
            ) {
                Text(
                    text = "当前已存在同 ID 或同名 PCB「${conflict.existingBoard.title}」（已焊 ${conflict.existingBoard.solderedCount}/${conflict.existingBoard.components.size} 颗）。\n待恢复 PCB 已焊 ${entry.board.solderedCount}/${entry.board.components.size} 颗，请选择：",
                    color = c.orange,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp
                )
            }
            IosPrimaryButton(
                text = "合并焊接打勾进度到现有 PCB（推荐）",
                onClick = { onResolve(PcbConflictResolution.MERGE_SOLDER_PROGRESS) }
            )
            IosPrimaryButton(
                text = "另存为副本保留两份 PCB",
                color = c.green,
                onClick = { onResolve(PcbConflictResolution.RESTORE_AS_COPY) }
            )
            IosSecondaryButton(
                text = "覆盖现有 PCB（原 PCB 自动移入回收站）",
                tint = c.red,
                onClick = { onResolve(PcbConflictResolution.OVERWRITE_EXISTING) },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun EmptyTrashPlaceholder(text: String) {
    val c = IosTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(Icons.Rounded.RestoreFromTrash, contentDescription = null, tint = c.tertiaryText, modifier = Modifier.size(38.dp))
        Text(text, color = c.tertiaryText, fontSize = 13.5.sp)
    }
}

@Composable
private fun TrashStatItem(label: String, value: String, accent: Color) {
    val c = IosTheme.colors
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = accent, fontSize = 15.5.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(1.dp))
        Text(label, color = c.tertiaryText, fontSize = 11.sp)
    }
}
