package com.niimprint.b2pro.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.niimprint.b2pro.BuildConfig
import com.niimprint.b2pro.model.AppBackupBundle
import com.niimprint.b2pro.model.BackupSelection
import com.niimprint.b2pro.model.ImportStrategy
import com.niimprint.b2pro.model.LabelSizePreset
import com.niimprint.b2pro.protocol.ConnectionStatus
import com.niimprint.b2pro.protocol.DitherMode
import com.niimprint.b2pro.render.LabelRenderer
import com.niimprint.b2pro.ui.PrinterAppViewModel
import com.niimprint.b2pro.ui.theme.IosTheme
import com.niimprint.b2pro.update.UpdateStage
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BluetoothConnectSheet(
    vm: PrinterAppViewModel,
    onRequestBlePermissionsAndScan: () -> Unit,
    onDismiss: () -> Unit
) {
    val c = IosTheme.colors
    val devices by vm.scannedDevices.collectAsState()
    val isScanning by vm.isScanning.collectAsState()
    val includeAll by vm.includeAllBle.collectAsState()
    val deviceState by vm.deviceState.collectAsState()
    val lastPrinter by vm.lastPrinter.collectAsState()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    LaunchedEffect(Unit) {
        onRequestBlePermissionsAndScan()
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
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("连接精臣打印机", color = c.primaryText, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(c.secondaryFill)
                        .clickable { onRequestBlePermissionsAndScan() }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (isScanning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = c.blue
                        )
                        Text("扫描中", color = c.blue, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    } else {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, tint = c.blue, modifier = Modifier.size(15.dp))
                        Text("重新扫描", color = c.blue, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            val savedPrinter = lastPrinter
            if (savedPrinter != null && deviceState.status == ConnectionStatus.DISCONNECTED) {
                IosGroupedSection(title = "快速重连") {
                    IosSettingsRow(
                        title = "一键重连 ${savedPrinter.name}",
                        subtitle = "${savedPrinter.address} · 无需等待扫描",
                        icon = Icons.Rounded.Bluetooth,
                        iconTint = c.green,
                        showChevron = true,
                        onClick = { vm.reconnectLastPrinter() }
                    )
                }
            }

            IosGroupedSection {
                IosSettingsRow(
                    title = "显示全部周边蓝牙设备",
                    subtitle = "若你的 B2 Pro 改过蓝牙名，可开启此项",
                    trailing = {
                        IosSwitch(checked = includeAll, onCheckedChange = { vm.toggleIncludeAllBle(it) })
                    }
                )
            }

            if (deviceState.status == ConnectionStatus.CONNECTING) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(c.cardBackground)
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp, color = c.blue)
                    Column {
                        Text("正在握手连接 ${deviceState.deviceName}…", color = c.primaryText, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        Text("正在读取打印头规格、电量与协议版本", color = c.secondaryText, fontSize = 12.5.sp)
                    }
                }
            }

            IosGroupedSection(title = "发现的设备 (${devices.size})") {
                if (devices.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp, horizontal = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(Icons.Rounded.Bluetooth, contentDescription = null, tint = c.tertiaryText, modifier = Modifier.size(38.dp))
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = if (isScanning) "正在搜索附近的精臣 B2 Pro…" else "未发现蓝牙打印机",
                            color = c.secondaryText,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "请确认打印机已开机且未被官方 App 占用连接",
                            color = c.tertiaryText,
                            fontSize = 12.sp
                        )
                    }
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 280.dp)) {
                        items(devices, key = { it.address }) { dev ->
                            val isCurrent = deviceState.status == ConnectionStatus.CONNECTED &&
                                deviceState.deviceAddress == dev.address
                            IosSettingsRow(
                                title = dev.name,
                                subtitle = "${dev.address} · 信号 ${dev.rssi} dBm" + if (dev.isNiimbotLikely) " · 精臣设备" else "",
                                icon = Icons.Rounded.Bluetooth,
                                iconTint = if (dev.isNiimbotLikely) c.blue else c.secondaryText,
                                trailing = {
                                    if (isCurrent) {
                                        Text("已连接", color = c.green, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    } else {
                                        Icon(Icons.Rounded.SignalCellularAlt, contentDescription = null, tint = c.tertiaryText, modifier = Modifier.size(18.dp))
                                    }
                                },
                                onClick = { vm.connectToPrinter(dev) }
                            )
                            IosHairlineDivider(startIndent = 58.dp)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrintConfirmAndProgressSheet(
    vm: PrinterAppViewModel,
    onDismiss: () -> Unit
) {
    val c = IosTheme.colors
    val doc by vm.document.collectAsState()
    val config by vm.printConfig.collectAsState()
    val deviceState by vm.deviceState.collectAsState()
    val job by vm.printJobState.collectAsState()
    val lastWasLcsc by vm.lastPrintWasLcscQuad.collectAsState()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val connected = deviceState.status == ConnectionStatus.CONNECTED

    val previewBmp = remember(doc, config.ditherMode, config.threshold) {
        LabelRenderer.renderPreview(
            doc = doc,
            targetWidthPx = 600,
            simulateThermal = true,
            ditherMode = config.ditherMode,
            threshold = config.threshold
        ).asImageBitmap()
    }

    ModalBottomSheet(
        onDismissRequest = { if (!job.isPrinting) onDismiss() },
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
                .padding(bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = when {
                    job.isPrinting -> "正在打印"
                    job.completed -> "打印完成"
                    else -> "打印预览与确认"
                },
                color = c.primaryText,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold
            )

            if (job.isPrinting || job.completed || job.error != null) {
                // Live Progress View
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(c.cardBackground)
                        .padding(vertical = 26.dp, horizontal = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    when {
                        job.isPrinting -> {
                            CircularProgressIndicator(
                                progress = { job.progress.coerceIn(0.05f, 1f) },
                                color = c.blue,
                                trackColor = c.secondaryFill,
                                strokeWidth = 5.dp,
                                modifier = Modifier.size(64.dp)
                            )
                            Text(
                                text = "${(job.progress * 100).roundToInt()}%",
                                color = c.primaryText,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(job.statusText, color = c.secondaryText, fontSize = 14.sp)
                        }
                        job.completed -> {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = c.green, modifier = Modifier.size(62.dp))
                            Text("已成功打印 ${job.totalPages} 张标签", color = c.primaryText, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        }
                        job.error != null -> {
                            Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = c.red, modifier = Modifier.size(58.dp))
                            Text(job.error.orEmpty(), color = c.red, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }

                if (job.isPrinting) {
                    IosPrimaryButton(
                        text = "取消打印",
                        color = c.red,
                        onClick = { vm.cancelPrint() }
                    )
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        IosSecondaryButton(
                            text = if (job.completed && lastWasLcsc) "保留4格" else "关闭",
                            onClick = onDismiss,
                            modifier = Modifier.weight(1f)
                        )
                        if (job.completed && lastWasLcsc) {
                            IosPrimaryButton(
                                text = "清空4格打下批",
                                color = c.green,
                                onClick = {
                                    vm.clearAllLcscSlots()
                                    onDismiss()
                                },
                                modifier = Modifier.weight(1f)
                            )
                        } else {
                            IosPrimaryButton(
                                text = "再打一次",
                                onClick = { vm.printCurrentDocument() },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            } else {
                // Pre-print Preview + Quick Settings
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(148.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(c.canvasMat)
                        .padding(14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        bitmap = previewBmp,
                        contentDescription = "最终热敏打印预览",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .shadow(6.dp, RoundedCornerShape(8.dp))
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.White)
                            .aspectRatio((doc.widthMm / doc.heightMm).coerceIn(0.6f, 2.6f))
                    )
                }

                IosGroupedSection {
                    IosSettingsRow(
                        title = "目标打印机",
                        value = if (connected) deviceState.modelSpec.name else "未连接（点击连接）",
                        showChevron = !connected,
                        onClick = if (!connected) {
                            {
                                onDismiss()
                                vm.setShowBluetoothSheet(true)
                            }
                        } else null
                    )
                    IosHairlineDivider()
                    IosSettingsRow(
                        title = "打印份数",
                        trailing = {
                            IosStepper(config.copies, 1, 99, suffix = " 份", onValueChange = { n ->
                                vm.updatePrintConfig { it.copy(copies = n) }
                            })
                        }
                    )
                    IosHairlineDivider()
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("浓度 (${config.density} 档)", color = c.secondaryText, fontSize = 12.5.sp)
                        IosSegmentedControl(
                            items = listOf("1", "2", "3", "4", "5"),
                            selectedIndex = (config.density - 1).coerceIn(0, 4),
                            onSelect = { idx -> vm.updatePrintConfig { it.copy(density = idx + 1) } }
                        )
                        Text("热敏模式", color = c.secondaryText, fontSize = 12.5.sp)
                        IosSegmentedControl(
                            items = DitherMode.entries.map { it.labelZh },
                            selectedIndex = DitherMode.entries.indexOf(config.ditherMode),
                            onSelect = { idx -> vm.updatePrintConfig { it.copy(ditherMode = DitherMode.entries[idx]) } }
                        )
                    }
                }

                IosPrimaryButton(
                    text = if (connected) "立即打印 (${config.copies} 份)" else "先连接打印机",
                    icon = Icons.Rounded.Print,
                    onClick = {
                        if (connected) {
                            vm.printCurrentDocument()
                        } else {
                            onDismiss()
                            vm.setShowBluetoothSheet(true)
                        }
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LabelSizeSheet(
    vm: PrinterAppViewModel,
    onDismiss: () -> Unit
) {
    val c = IosTheme.colors
    val doc by vm.document.collectAsState()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var customW by remember(doc.widthMm) { mutableFloatStateOf(doc.widthMm) }
    var customH by remember(doc.heightMm) { mutableFloatStateOf(doc.heightMm) }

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
                .padding(bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("标签纸尺寸规格", color = c.primaryText, fontSize = 19.sp, fontWeight = FontWeight.Bold)

            IosGroupedSection(title = "常用精臣 B2 Pro 规格") {
                LabelSizePreset.ALL.forEachIndexed { idx, preset ->
                    val selected = doc.widthMm.roundToInt() == preset.widthMm.roundToInt() &&
                        doc.heightMm.roundToInt() == preset.heightMm.roundToInt()
                    IosSettingsRow(
                        title = preset.title,
                        subtitle = preset.subtitle,
                        trailing = {
                            if (selected) {
                                Icon(Icons.Rounded.Check, contentDescription = null, tint = c.blue, modifier = Modifier.size(20.dp))
                            }
                        },
                        onClick = {
                            vm.setLabelSize(preset.widthMm, preset.heightMm)
                            onDismiss()
                        }
                    )
                    if (idx < LabelSizePreset.ALL.lastIndex) IosHairlineDivider()
                }
            }

            IosGroupedSection(
                title = "自定义尺寸",
                footer = "精臣 B2 Pro 最大支持 50mm 纸宽（有效打印宽度 48mm / 576px）。"
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("宽度 ${customW.roundToInt()} mm", color = c.primaryText, fontSize = 14.sp, modifier = Modifier.width(88.dp))
                        Slider(
                            value = customW,
                            onValueChange = { customW = it },
                            valueRange = 15f..50f,
                            colors = SliderDefaults.colors(thumbColor = c.blue, activeTrackColor = c.blue),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("高度 ${customH.roundToInt()} mm", color = c.primaryText, fontSize = 14.sp, modifier = Modifier.width(88.dp))
                        Slider(
                            value = customH,
                            onValueChange = { customH = it },
                            valueRange = 12f..120f,
                            colors = SliderDefaults.colors(thumbColor = c.blue, activeTrackColor = c.blue),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    IosPrimaryButton(
                        text = "应用自定义尺寸 (${customW.roundToInt()} × ${customH.roundToInt()} mm)",
                        onClick = {
                            vm.setLabelSize(customW.roundToInt().toFloat(), customH.roundToInt().toFloat())
                            onDismiss()
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SoftwareUpdateSheet(
    vm: PrinterAppViewModel,
    onDismiss: () -> Unit
) {
    val c = IosTheme.colors
    val state by vm.updateState.collectAsState()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var serverDraft by remember(state.serverUrl) { mutableStateOf(state.serverUrl) }

    ModalBottomSheet(
        onDismissRequest = { if (state.stage != UpdateStage.DOWNLOADING) onDismiss() },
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
            Text("软件更新", color = c.primaryText, fontSize = 19.sp, fontWeight = FontWeight.Bold)

            // Main iOS Software Update Status Card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(c.cardBackground)
                    .padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            when (state.stage) {
                                UpdateStage.UP_TO_DATE -> c.green.copy(alpha = 0.14f)
                                UpdateStage.ERROR -> c.red.copy(alpha = 0.14f)
                                else -> c.blue.copy(alpha = 0.14f)
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    when (state.stage) {
                        UpdateStage.CHECKING -> CircularProgressIndicator(
                            modifier = Modifier.size(26.dp),
                            strokeWidth = 2.8.dp,
                            color = c.blue
                        )
                        UpdateStage.UP_TO_DATE -> Icon(
                            Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = c.green,
                            modifier = Modifier.size(32.dp)
                        )
                        UpdateStage.ERROR -> Icon(
                            Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = c.red,
                            modifier = Modifier.size(32.dp)
                        )
                        else -> Icon(
                            Icons.Rounded.SystemUpdate,
                            contentDescription = null,
                            tint = c.blue,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                }

                when (state.stage) {
                    UpdateStage.CHECKING -> {
                        Text("正在检查更新…", color = c.primaryText, fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold)
                        Text("当前版本 v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", color = c.secondaryText, fontSize = 13.sp)
                    }
                    UpdateStage.UP_TO_DATE -> {
                        Text("轻印 Pro 已是最新版本", color = c.primaryText, fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold)
                        Text("当前版本 v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})", color = c.secondaryText, fontSize = 13.sp)
                    }
                    UpdateStage.UPDATE_AVAILABLE -> {
                        val rel = state.release
                        Text(
                            text = "发现新版本 ${rel?.versionName.orEmpty()}",
                            color = c.primaryText,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                        val sizeText = if ((rel?.sizeBytes ?: 0L) > 0L) {
                            " · ${"%.2f".format(rel!!.sizeBytes / (1024f * 1024f))} MB"
                        } else ""
                        Text(
                            text = "当前 v${BuildConfig.VERSION_NAME} → 新版 ${rel?.versionName} (Build ${rel?.versionCode})$sizeText",
                            color = c.secondaryText,
                            fontSize = 12.5.sp
                        )
                        if (!rel?.releaseNotes.isNullOrBlank()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(c.tertiaryFill)
                                    .padding(12.dp)
                            ) {
                                Text(
                                    text = rel!!.releaseNotes,
                                    color = c.primaryText,
                                    fontSize = 13.5.sp,
                                    lineHeight = 20.sp
                                )
                            }
                        }
                    }
                    UpdateStage.DOWNLOADING -> {
                        val pct = (state.downloadProgress * 100).roundToInt()
                        Text("正在下载更新 ($pct%)", color = c.primaryText, fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold)
                        LinearProgressIndicator(
                            progress = { state.downloadProgress.coerceIn(0.02f, 1f) },
                            color = c.blue,
                            trackColor = c.secondaryFill,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(7.dp)
                                .clip(CircleShape)
                        )
                        val dlMb = state.downloadedBytes / (1024f * 1024f)
                        val totalMb = if (state.totalBytes > 0) state.totalBytes / (1024f * 1024f) else 0f
                        Text(
                            text = if (totalMb > 0f) "${"%.2f".format(dlMb)} / ${"%.2f".format(totalMb)} MB" else "${"%.2f".format(dlMb)} MB",
                            color = c.secondaryText,
                            fontSize = 12.5.sp
                        )
                    }
                    UpdateStage.READY_TO_INSTALL -> {
                        Text("安装包已就绪", color = c.primaryText, fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold)
                        Text("点击下方按钮调起系统安装器完成升级", color = c.secondaryText, fontSize = 13.sp)
                    }
                    UpdateStage.ERROR -> {
                        Text("检查或下载更新失败", color = c.red, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Text(state.errorMessage.orEmpty(), color = c.secondaryText, fontSize = 13.sp)
                    }
                    UpdateStage.IDLE -> {
                        Text("当前版本 v${BuildConfig.VERSION_NAME}", color = c.primaryText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Text("点击下方按钮检查局域网或服务器上的新版本", color = c.secondaryText, fontSize = 13.sp)
                    }
                }
            }

            // Action Buttons
            when (state.stage) {
                UpdateStage.UPDATE_AVAILABLE -> {
                    IosPrimaryButton(
                        text = "下载并安装",
                        icon = Icons.Rounded.Download,
                        onClick = { vm.startDownloadUpdate() }
                    )
                }
                UpdateStage.DOWNLOADING -> {
                    IosPrimaryButton(
                        text = "取消下载",
                        color = c.red,
                        onClick = { vm.cancelDownloadUpdate() }
                    )
                }
                UpdateStage.READY_TO_INSTALL -> {
                    IosPrimaryButton(
                        text = "立即安装",
                        icon = Icons.Rounded.SystemUpdate,
                        onClick = { vm.installDownloadedUpdate() }
                    )
                }
                else -> {
                    IosPrimaryButton(
                        text = if (state.stage == UpdateStage.CHECKING) "检查中…" else "检查更新",
                        icon = Icons.Rounded.Refresh,
                        enabled = state.stage != UpdateStage.CHECKING,
                        onClick = { vm.checkForUpdates(silent = false) }
                    )
                }
            }

            // Editable Update Server URL
            IosGroupedSection(
                title = "更新服务器地址",
                footer = "支持局域网地址（如 http://192.168.19.103:8899）或公网 HTTPS version.json 清单地址。"
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    IosTextField(
                        value = serverDraft,
                        onValueChange = { serverDraft = it },
                        placeholder = "http://192.168.19.103:8899/version.json"
                    )
                    IosSecondaryButton(
                        text = "保存地址并重新检查",
                        onClick = { vm.updateServerUrl(serverDraft) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DataImportConfirmSheet(
    bundle: AppBackupBundle,
    onConfirm: (ImportStrategy, BackupSelection) -> Unit,
    onDismiss: () -> Unit
) {
    val c = IosTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val timeText = remember(bundle.exportedAt) {
        java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault())
            .format(java.util.Date(bundle.exportedAt))
    }

    var includeBoxes by remember(bundle) { mutableStateOf(bundle.boxes.isNotEmpty()) }
    var includeTemplates by remember(bundle) { mutableStateOf(bundle.userTemplates.isNotEmpty()) }
    var includePcbs by remember(bundle) { mutableStateOf(bundle.pcbBoards.isNotEmpty()) }
    var includeRecycleBin by remember(bundle) { mutableStateOf(bundle.recycleBin.totalCount > 0) }
    var includeJlcSession by remember(bundle) { mutableStateOf(bundle.hasJlcSession) }

    val selection = BackupSelection(
        includeBoxes = includeBoxes && bundle.boxes.isNotEmpty(),
        includeTemplates = includeTemplates && bundle.userTemplates.isNotEmpty(),
        includePcbs = includePcbs && bundle.pcbBoards.isNotEmpty(),
        includeRecycleBin = includeRecycleBin && bundle.recycleBin.totalCount > 0,
        includeJlcSession = includeJlcSession && bundle.hasJlcSession
    )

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
            Text("确认导入同步数据", color = c.primaryText, fontSize = 19.sp, fontWeight = FontWeight.Bold)

            IosGroupedSection(
                title = "勾选需要导入的数据项",
                footer = "「合并导入」会保留本机已有数据并补充新项（PCB 焊接打勾进度自动合并）；「覆盖恢复」会用所勾选的数据替换本机对应数据。回收站记录按记录 ID 去重合并，不会丢弃本机已有删除记录。"
            ) {
                IosSettingsRow(
                    title = "数据时间",
                    value = timeText,
                    icon = Icons.Rounded.FileOpen,
                    iconTint = c.blue
                )
                IosHairlineDivider(startIndent = 58.dp)
                IosSettingsRow(
                    title = "物料盒与库存",
                    subtitle = "${bundle.boxes.size} 个盒子 · ${bundle.totalMaterialsCount} 种物料",
                    trailing = {
                        IosSwitch(
                            checked = includeBoxes && bundle.boxes.isNotEmpty(),
                            onCheckedChange = { if (bundle.boxes.isNotEmpty()) includeBoxes = it }
                        )
                    }
                )
                IosHairlineDivider()
                IosSettingsRow(
                    title = "自定义标签模板",
                    subtitle = "${bundle.userTemplates.size} 个模板",
                    trailing = {
                        IosSwitch(
                            checked = includeTemplates && bundle.userTemplates.isNotEmpty(),
                            onCheckedChange = { if (bundle.userTemplates.isNotEmpty()) includeTemplates = it }
                        )
                    }
                )
                IosHairlineDivider()
                IosSettingsRow(
                    title = "PCB 项目与焊接进度",
                    subtitle = if (bundle.pcbBoards.isNotEmpty()) "${bundle.pcbBoards.size} 块 PCB 工程" else "备份中不含 PCB",
                    trailing = {
                        IosSwitch(
                            checked = includePcbs && bundle.pcbBoards.isNotEmpty(),
                            onCheckedChange = { if (bundle.pcbBoards.isNotEmpty()) includePcbs = it }
                        )
                    }
                )
                IosHairlineDivider()
                IosSettingsRow(
                    title = "回收站",
                    subtitle = if (bundle.recycleBin.totalCount > 0) {
                        val bin = bundle.recycleBin
                        "共 ${bin.totalCount} 项：${bin.deletedBoxes.size} 盒 · ${bin.deletedMaterials.size} 料 · ${bin.deletedPcbs.size} PCB（可继续恢复）"
                    } else {
                        "备份中不含回收站记录"
                    },
                    trailing = {
                        IosSwitch(
                            checked = includeRecycleBin && bundle.recycleBin.totalCount > 0,
                            onCheckedChange = { if (bundle.recycleBin.totalCount > 0) includeRecycleBin = it }
                        )
                    }
                )
                IosHairlineDivider()
                IosSettingsRow(
                    title = "嘉立创账号登录状态",
                    subtitle = if (bundle.hasJlcSession) {
                        "包含账号：${bundle.jlcUserName ?: "已登录凭证"}（导入后免重新登录）"
                    } else {
                        "备份中不含嘉立创登录态"
                    },
                    trailing = {
                        IosSwitch(
                            checked = includeJlcSession && bundle.hasJlcSession,
                            onCheckedChange = { if (bundle.hasJlcSession) includeJlcSession = it }
                        )
                    }
                )
            }

            IosPrimaryButton(
                text = "合并导入已选项（保留现有 · 推荐）",
                enabled = selection.hasAnySelected,
                onClick = { onConfirm(ImportStrategy.MERGE, selection) }
            )
            IosSecondaryButton(
                text = "覆盖恢复已选项（替换本机对应项）",
                tint = c.red,
                onClick = { if (selection.hasAnySelected) onConfirm(ImportStrategy.REPLACE, selection) },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}


