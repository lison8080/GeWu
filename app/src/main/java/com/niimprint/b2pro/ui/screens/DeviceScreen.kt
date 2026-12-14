package com.niimprint.b2pro.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.niimprint.b2pro.BuildConfig
import com.niimprint.b2pro.model.AppThemeMode
import com.niimprint.b2pro.protocol.AutoShutdownTime
import com.niimprint.b2pro.protocol.ConnectionStatus
import com.niimprint.b2pro.protocol.DitherMode
import com.niimprint.b2pro.protocol.LabelType
import com.niimprint.b2pro.ui.PrinterAppViewModel
import com.niimprint.b2pro.ui.components.IosGroupedSection
import com.niimprint.b2pro.ui.components.IosHairlineDivider
import com.niimprint.b2pro.ui.components.IosPrimaryButton
import com.niimprint.b2pro.ui.components.IosSegmentedControl
import com.niimprint.b2pro.ui.components.IosSettingsRow
import com.niimprint.b2pro.ui.components.IosSwitch
import com.niimprint.b2pro.ui.theme.IosTheme

@Composable
fun DeviceScreen(
    vm: PrinterAppViewModel,
    onRequestSaveBackupFile: () -> Unit,
    onRequestImportBackupFile: () -> Unit
) {
    val c = IosTheme.colors
    val state by vm.deviceState.collectAsState()
    val config by vm.printConfig.collectAsState()
    val soundOn by vm.soundEnabled.collectAsState()
    val autoShutdown by vm.autoShutdown.collectAsState()
    val updateState by vm.updateState.collectAsState()
    val themeMode by vm.themeMode.collectAsState()
    val lastPrinter by vm.lastPrinter.collectAsState()
    val autoConnectKnown by vm.autoConnectKnown.collectAsState()

    val connected = state.status == ConnectionStatus.CONNECTED

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.groupedBackground)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. Apple-style Hero Device Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(c.cardBackground)
                .padding(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (connected) c.blue.copy(alpha = 0.14f) else c.secondaryFill),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.Print,
                        contentDescription = null,
                        tint = if (connected) c.blue else c.tertiaryText,
                        modifier = Modifier.size(30.dp)
                    )
                }
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (connected) state.modelSpec.name else "未连接精臣打印机",
                        color = c.primaryText,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = if (connected) {
                            "${state.deviceName} · ${state.modelSpec.dpi} DPI · 协议 V${state.protocolVersion}"
                        } else {
                            "支持精臣 B2 Pro / B1 Pro / B21 Pro / B1 等 BLE 机型"
                        },
                        color = c.secondaryText,
                        fontSize = 12.5.sp
                    )
                }
            }

            if (connected) {
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    DeviceStatusBadge(
                        title = "电量",
                        value = state.batteryPercent?.let { "$it%" } ?: "—",
                        ok = (state.batteryPercent ?: 100) >= 20,
                        modifier = Modifier.weight(1f)
                    )
                    DeviceStatusBadge(
                        title = "纸仓盖",
                        value = when (state.lidClosed) {
                            true -> "已合上"
                            false -> "未关严"
                            null -> "正常"
                        },
                        ok = state.lidClosed != false,
                        modifier = Modifier.weight(1f)
                    )
                    DeviceStatusBadge(
                        title = "标签纸",
                        value = when (state.paperInserted) {
                            true -> "已装纸"
                            false -> "缺纸"
                            null -> "就绪"
                        },
                        ok = state.paperInserted != false,
                        modifier = Modifier.weight(1f)
                    )
                }

                // RFID Consumable Info if detected
                val rfid = state.rfidInfo
                if (rfid != null && rfid.tagPresent) {
                    Spacer(Modifier.height(12.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(c.tertiaryFill)
                            .padding(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("RFID 纸卷耗材", color = c.secondaryText, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            Text(
                                text = if (rfid.capacity > 0) "剩余 ${rfid.remainingPaper} / ${rfid.capacity} 张" else "已用 ${rfid.usedPaper} 张",
                                color = c.blue,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        if (rfid.capacity > 0) {
                            Spacer(Modifier.height(6.dp))
                            LinearProgressIndicator(
                                progress = { (rfid.remainingPaper.toFloat() / rfid.capacity.toFloat()).coerceIn(0f, 1f) },
                                color = c.blue,
                                trackColor = c.secondaryFill,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(CircleShape)
                            )
                        }
                        if (rfid.serialNumber.isNotBlank()) {
                            Spacer(Modifier.height(5.dp))
                            Text("芯片序列号：${rfid.serialNumber} · ${rfid.labelType.labelZh}", color = c.tertiaryText, fontSize = 11.sp)
                        }
                    }
                }
            } else {
                Spacer(Modifier.height(14.dp))
                val saved = lastPrinter
                if (saved != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        IosPrimaryButton(
                            text = "一键重连 ${saved.name}",
                            icon = Icons.Rounded.Bluetooth,
                            color = c.green,
                            onClick = { vm.reconnectLastPrinter() },
                            modifier = Modifier.weight(1f)
                        )
                        com.niimprint.b2pro.ui.components.IosSecondaryButton(
                            text = "换一台",
                            onClick = { vm.setShowBluetoothSheet(true) }
                        )
                    }
                } else {
                    IosPrimaryButton(
                        text = "扫描并连接打印机",
                        icon = Icons.Rounded.Bluetooth,
                        onClick = { vm.setShowBluetoothSheet(true) }
                    )
                }
            }
        }

        // 2. Connection Management
        IosGroupedSection(title = "蓝牙连接") {
            IosSettingsRow(
                title = "发现已连设备自动连接",
                subtitle = "打开 App 或扫描时发现以前连过的打印机自动接入",
                icon = Icons.Rounded.Bluetooth,
                iconTint = c.green,
                trailing = {
                    IosSwitch(
                        checked = autoConnectKnown,
                        onCheckedChange = { vm.toggleAutoConnectKnown(it) }
                    )
                }
            )
            IosHairlineDivider(startIndent = 58.dp)
            IosSettingsRow(
                title = if (connected) "切换其他打印机" else "扫描周边设备",
                icon = Icons.Rounded.Bluetooth,
                iconTint = c.blue,
                showChevron = true,
                onClick = { vm.setShowBluetoothSheet(true) }
            )
            if (connected) {
                IosHairlineDivider(startIndent = 58.dp)
                IosSettingsRow(
                    title = "刷新设备电量与 RFID 纸卷",
                    icon = Icons.Rounded.Refresh,
                    iconTint = c.green,
                    onClick = { vm.refreshPrinterStatus() }
                )
                IosHairlineDivider(startIndent = 58.dp)
                IosSettingsRow(
                    title = "断开当前连接",
                    icon = Icons.Rounded.LinkOff,
                    iconTint = c.red,
                    destructive = true,
                    onClick = { vm.disconnectPrinter() }
                )
            }
        }

        // 3. Default Print Preferences
        IosGroupedSection(
            title = "默认打印参数",
            footer = "精臣 B2 Pro 原生支持 300 DPI 高清黑白与 16 级硬件灰度打印；日常文字与条码建议使用浓度 3。"
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Contrast, contentDescription = null, tint = c.orange, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("打印浓度 (${config.density} 档)", color = c.primaryText, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                }
                IosSegmentedControl(
                    items = listOf("1 浅", "2", "3 标准", "4", "5 深"),
                    selectedIndex = (config.density - 1).coerceIn(0, 4),
                    onSelect = { idx -> vm.updatePrintConfig { it.copy(density = idx + 1) } }
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Description, contentDescription = null, tint = c.blue, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("标签纸类型", color = c.primaryText, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                }
                val supportedTypes = listOf(LabelType.WITH_GAPS, LabelType.BLACK_MARK, LabelType.CONTINUOUS, LabelType.TRANSPARENT)
                IosSegmentedControl(
                    items = supportedTypes.map { it.labelZh },
                    selectedIndex = supportedTypes.indexOf(config.labelType).coerceAtLeast(0),
                    onSelect = { idx -> vm.updatePrintConfig { it.copy(labelType = supportedTypes[idx]) } }
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Tune, contentDescription = null, tint = c.purple, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("默认图像渲染模式", color = c.primaryText, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                }
                IosSegmentedControl(
                    items = DitherMode.entries.map { it.labelZh },
                    selectedIndex = DitherMode.entries.indexOf(config.ditherMode),
                    onSelect = { idx -> vm.updatePrintConfig { it.copy(ditherMode = DitherMode.entries[idx]) } }
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Speed, contentDescription = null, tint = c.teal, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("打印速度", color = c.primaryText, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                }
                IosSegmentedControl(
                    items = listOf("高精度慢速", "快速出纸"),
                    selectedIndex = config.speed.coerceIn(0, 1),
                    onSelect = { idx -> vm.updatePrintConfig { it.copy(speed = idx) } }
                )
            }
            IosHairlineDivider()
            IosSettingsRow(
                title = "打印水平镜像翻转",
                subtitle = "若真机打印出纸左右镜像，可开启此项校正",
                trailing = {
                    IosSwitch(
                        checked = config.mirrorHorizontal,
                        onCheckedChange = { m -> vm.updatePrintConfig { it.copy(mirrorHorizontal = m) } }
                    )
                }
            )
        }

        // 4. Hardware Maintenance
        if (connected) {
            IosGroupedSection(title = "打印机硬件维护") {
                IosSettingsRow(
                    title = "打印硬件自检页",
                    icon = Icons.Rounded.Print,
                    iconTint = c.indigo,
                    showChevron = true,
                    onClick = { vm.printTestPage() }
                )
                IosHairlineDivider(startIndent = 58.dp)
                IosSettingsRow(
                    title = "标签纸定位校准",
                    subtitle = "换纸后如出纸偏移可点击校准",
                    icon = Icons.Rounded.Build,
                    iconTint = c.orange,
                    showChevron = true,
                    onClick = { vm.calibrateLabel() }
                )
                IosHairlineDivider(startIndent = 58.dp)
                IosSettingsRow(
                    title = "提示蜂鸣音",
                    icon = Icons.AutoMirrored.Rounded.VolumeUp,
                    iconTint = c.green,
                    trailing = {
                        IosSwitch(checked = soundOn, onCheckedChange = { vm.togglePrinterSound(it) })
                    }
                )
                IosHairlineDivider(startIndent = 58.dp)
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Timer, contentDescription = null, tint = c.blue, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("自动关机时长", color = c.primaryText, fontSize = 14.5.sp)
                    }
                    IosSegmentedControl(
                        items = AutoShutdownTime.entries.map { it.labelZh },
                        selectedIndex = AutoShutdownTime.entries.indexOf(autoShutdown),
                        onSelect = { idx -> vm.setAutoShutdownTime(AutoShutdownTime.entries[idx]) }
                    )
                }
            }
        }

        // 5. Appearance (iOS Light / Dark / System Theme)
        IosGroupedSection(title = "外观显示") {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.DarkMode, contentDescription = null, tint = c.indigo, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("界面主题模式", color = c.primaryText, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                }
                IosSegmentedControl(
                    items = AppThemeMode.entries.map { it.labelZh },
                    selectedIndex = AppThemeMode.entries.indexOf(themeMode),
                    onSelect = { idx -> vm.setThemeMode(AppThemeMode.entries[idx]) }
                )
            }
        }

        // 6. Data Backup & Share (LAN Device Sync + File)
        IosGroupedSection(
            title = "数据备份与迁移",
            footer = "局域网互传无需任何中转服务器：发送方开启共享后，接收方可自动发现、扫码或输 IP 直接导入并选择智能合并或覆盖。"
        ) {
            IosSettingsRow(
                title = "从局域网设备导入数据",
                subtitle = "自动发现同 Wi-Fi 共享中的设备，或扫码/输入 IP 导入",
                icon = Icons.Rounded.Devices,
                iconTint = c.blue,
                showChevron = true,
                onClick = { vm.startLanReceiveDiscovery() }
            )
            IosHairlineDivider(startIndent = 58.dp)
            IosSettingsRow(
                title = "局域网发送本机数据",
                subtitle = "开启本机共享并生成二维码，供其他手机一键拉取",
                icon = Icons.Rounded.WifiTethering,
                iconTint = c.green,
                showChevron = true,
                onClick = { vm.startLanShareSession() }
            )
            IosHairlineDivider(startIndent = 58.dp)
            IosSettingsRow(
                title = "导出并分享到微信 / QQ",
                subtitle = "一键生成备份文件并调起系统分享",
                icon = Icons.Rounded.Share,
                iconTint = c.teal,
                showChevron = true,
                onClick = { vm.exportAndShareBackup() }
            )
            IosHairlineDivider(startIndent = 58.dp)
            IosSettingsRow(
                title = "另存为本地备份文件",
                icon = Icons.Rounded.FileDownload,
                iconTint = c.indigo,
                showChevron = true,
                onClick = onRequestSaveBackupFile
            )
            IosHairlineDivider(startIndent = 58.dp)
            IosSettingsRow(
                title = "从文件导入数据",
                icon = Icons.Rounded.FileUpload,
                iconTint = c.orange,
                showChevron = true,
                onClick = onRequestImportBackupFile
            )
        }

        // 6. Software Update (iOS Settings -> Software Update style)
        IosGroupedSection(title = "软件更新") {
            IosSettingsRow(
                title = "检查软件更新",
                subtitle = if (updateState.hasNewVersion) {
                    "发现新版本 ${updateState.release?.versionName.orEmpty()}，点击下载安装"
                } else {
                    "当前版本 v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})"
                },
                icon = Icons.Rounded.SystemUpdate,
                iconTint = c.blue,
                showChevron = true,
                trailing = {
                    if (updateState.hasNewVersion) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(c.red)
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text("新版本", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                },
                onClick = { vm.setShowUpdateSheet(true) }
            )
        }

        // 6. Device Info & Protocol About
        IosGroupedSection(title = "硬件与驱动信息") {
            IosSettingsRow(
                title = "打印头有效宽度",
                value = "${state.printheadWidthPx} px (48mm @ ${state.modelSpec.dpi} DPI)",
                icon = Icons.Rounded.Info,
                iconTint = c.secondaryText
            )
            if (connected && state.serialNumber.isNotBlank()) {
                IosHairlineDivider(startIndent = 58.dp)
                IosSettingsRow(title = "设备序列号", value = state.serialNumber)
            }
            if (connected && state.softwareVersion.isNotBlank()) {
                IosHairlineDivider(startIndent = 58.dp)
                IosSettingsRow(title = "固件 / 硬件版本", value = "FW ${state.softwareVersion} · HW ${state.hardwareVersion}")
            }
            IosHairlineDivider(startIndent = 58.dp)
            IosSettingsRow(
                title = "开源通信驱动",
                subtitle = "Niimbot BLE Protocol V4 / V3 原生实现 · 零云端依赖",
                value = "v${BuildConfig.VERSION_NAME}"
            )
        }

        Spacer(Modifier.height(14.dp))
    }
}

@Composable
private fun DeviceStatusBadge(
    title: String,
    value: String,
    ok: Boolean,
    modifier: Modifier = Modifier
) {
    val c = IosTheme.colors
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(c.tertiaryFill)
            .padding(vertical = 10.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(title, color = c.tertiaryText, fontSize = 11.5.sp)
        Spacer(Modifier.height(3.dp))
        Text(
            text = value,
            color = if (ok) c.primaryText else c.red,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold
        )
    }
}
