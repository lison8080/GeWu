package com.niimprint.b2pro.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.niimprint.b2pro.cloud.LanPeerInfo
import com.niimprint.b2pro.cloud.LanReceiveState
import com.niimprint.b2pro.cloud.LanShareState
import com.niimprint.b2pro.model.BackupSelection
import com.niimprint.b2pro.model.LabelDocument
import com.niimprint.b2pro.model.QrCodeElement
import com.niimprint.b2pro.model.QrEccLevel
import com.niimprint.b2pro.render.LabelRenderer
import com.niimprint.b2pro.ui.theme.IosTheme

/**
 * Sender sheet: shares this device's storage boxes, materials, and user templates over LAN Wi-Fi
 * with automatic UDP broadcast discovery + scannable QR code + IP:port display.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanShareBackupSheet(
    state: LanShareState,
    onSelectionChange: (BackupSelection) -> Unit,
    onStopAndDismiss: () -> Unit
) {
    val c = IosTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val qrBitmap = remember(state.shareUrl) {
        if (state.shareUrl.isBlank()) null
        else {
            val doc = LabelDocument(
                name = "LAN_SYNC_QR",
                widthMm = 30f,
                heightMm = 30f,
                elements = listOf(
                    QrCodeElement(
                        id = "lan_sync_qr",
                        xMm = 1f,
                        yMm = 1f,
                        wMm = 28f,
                        hMm = 28f,
                        content = state.shareUrl,
                        eccLevel = QrEccLevel.M
                    )
                )
            )
            LabelRenderer.renderPreview(doc, targetWidthPx = 440).asImageBitmap()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onStopAndDismiss,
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
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(c.green.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.WifiTethering, contentDescription = null, tint = c.green, modifier = Modifier.size(20.dp))
                }
                Text("局域网发送本机数据", color = c.primaryText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }

            Text(
                text = "本机共有 ${state.boxCount} 盒(${state.materialCount}料) · ${state.templateCount} 模板 · ${state.pcbCount} PCB" +
                    (if (state.recycleCount > 0) " · 回收站 ${state.recycleCount} 项" else "") +
                    (if (state.hasJlcSession) " · 已登录嘉立创" else ""),
                color = c.secondaryText,
                fontSize = 12.5.sp
            )

            // User-selectable data items to share over LAN
            val sel = state.selection
            IosGroupedSection(
                title = "选择要共享的数据项",
                footer = "开关实时生效，无需重启共享；「嘉立创登录态」仅建议在本人信任设备间同步。"
            ) {
                IosSettingsRow(
                    title = "物料盒与库存",
                    subtitle = "${state.boxCount} 个物料盒 · ${state.materialCount} 种物料（含标签模板）",
                    trailing = {
                        IosSwitch(
                            checked = sel.includeBoxes,
                            onCheckedChange = { onSelectionChange(sel.copy(includeBoxes = it)) }
                        )
                    }
                )
                IosHairlineDivider()
                IosSettingsRow(
                    title = "自定义标签模板",
                    subtitle = "${state.templateCount} 个自定义模板",
                    trailing = {
                        IosSwitch(
                            checked = sel.includeTemplates,
                            onCheckedChange = { onSelectionChange(sel.copy(includeTemplates = it)) }
                        )
                    }
                )
                IosHairlineDivider()
                IosSettingsRow(
                    title = "已有 PCB 项目与焊接进度",
                    subtitle = "${state.pcbCount} 块 PCB 工程与打勾记录",
                    trailing = {
                        IosSwitch(
                            checked = sel.includePcbs,
                            onCheckedChange = { onSelectionChange(sel.copy(includePcbs = it)) }
                        )
                    }
                )
                IosHairlineDivider()
                IosSettingsRow(
                    title = "回收站",
                    subtitle = "${state.recycleCount} 条已删除记录（物料 / 物料盒 / PCB，可在接收端恢复）",
                    trailing = {
                        IosSwitch(
                            checked = sel.includeRecycleBin,
                            onCheckedChange = { onSelectionChange(sel.copy(includeRecycleBin = it)) }
                        )
                    }
                )
                IosHairlineDivider()
                IosSettingsRow(
                    title = "嘉立创账号登录状态",
                    subtitle = if (state.hasJlcSession) {
                        "已登录：${state.jlcUserName.ifBlank { "嘉立创账号" }}（对方免密直连云端）"
                    } else {
                        "本机尚未登录嘉立创"
                    },
                    trailing = {
                        IosSwitch(
                            checked = sel.includeJlcSession && state.hasJlcSession,
                            onCheckedChange = { if (state.hasJlcSession) onSelectionChange(sel.copy(includeJlcSession = it)) }
                        )
                    }
                )
            }

            if (!state.errorMessage.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(c.red.copy(alpha = 0.12f))
                        .padding(12.dp)
                ) {
                    Text(state.errorMessage, color = c.red, fontSize = 13.sp)
                }
            } else if (state.isSharing) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(c.cardBackground)
                        .padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (qrBitmap != null) {
                        Image(
                            bitmap = qrBitmap,
                            contentDescription = "局域网数据同步二维码",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .size(196.dp)
                                .shadow(4.dp, RoundedCornerShape(12.dp))
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White)
                                .padding(6.dp)
                        )
                    }

                    Text(
                        text = "${state.ip}:${state.port}",
                        color = c.blue,
                        fontSize = 17.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(c.blue.copy(alpha = 0.10f))
                            .padding(horizontal = 12.dp, vertical = 5.dp)
                    )

                    Text(
                        text = "在另一台手机打开「设置 → 从局域网设备导入数据」，可直接自动发现本机、扫描上方二维码或输入 IP 拉取。",
                        color = c.secondaryText,
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp
                    )

                    if (state.downloadCount > 0) {
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(c.green.copy(alpha = 0.14f))
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = c.green, modifier = Modifier.size(16.dp))
                            Text("已被局域网设备成功拉取 ${state.downloadCount} 次", color = c.green, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(color = c.green, modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            Text("正在同 Wi-Fi 广播，等待接收设备连接…", color = c.tertiaryText, fontSize = 12.sp)
                        }
                    }
                }
            }

            IosSecondaryButton(
                text = "停止共享并关闭",
                tint = c.red,
                onClick = onStopAndDismiss,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/**
 * Receiver sheet: imports data from another 轻印 Pro device on the same LAN via:
 * 1) Automatic UDP peer discovery list
 * 2) Camera QR scan of sender's screen
 * 3) Manual IP / IP:port entry
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanReceiveBackupSheet(
    state: LanReceiveState,
    onSelectPeer: (LanPeerInfo) -> Unit,
    onFetchFromAddress: (String) -> Unit,
    onRequestScanSenderQr: () -> Unit,
    onDismiss: () -> Unit
) {
    val c = IosTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var manualAddress by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = { if (!state.isDownloading) onDismiss() },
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(c.blue.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Wifi, contentDescription = null, tint = c.blue, modifier = Modifier.size(20.dp))
                }
                Column {
                    Text("从局域网设备导入数据", color = c.primaryText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text("请确保两台手机连接在同一个 Wi-Fi 下", color = c.tertiaryText, fontSize = 11.5.sp)
                }
            }

            if (state.isDownloading) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(c.blue.copy(alpha = 0.12f))
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(color = c.blue, modifier = Modifier.size(20.dp), strokeWidth = 2.5.dp)
                    Text("正在从局域网设备拉取并校验数据…", color = c.blue, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            if (!state.errorMessage.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(c.red.copy(alpha = 0.12f))
                        .padding(12.dp)
                ) {
                    Text(state.errorMessage, color = c.red, fontSize = 12.5.sp)
                }
            }

            // 1. Auto-discovered LAN Peers
            IosGroupedSection(
                title = "局域网内发现的设备 (${state.peers.size})",
                footer = "在另一台手机打开「设置 → 局域网发送本机数据」后，会自动出现在上方列表。"
            ) {
                if (state.peers.isEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        CircularProgressIndicator(color = c.blue, modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.size(10.dp))
                        Text("正在搜索局域网内共享中的轻印 Pro…", color = c.tertiaryText, fontSize = 13.sp)
                    }
                } else {
                    state.peers.forEachIndexed { idx, peer ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !state.isDownloading) { onSelectPeer(peer) }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(11.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(c.green.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.Devices, contentDescription = null, tint = c.green, modifier = Modifier.size(20.dp))
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = peer.deviceName,
                                    color = c.primaryText,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val peerSummary = buildString {
                                    append("${peer.ip}:${peer.port}")
                                    append(" · ${peer.boxCount}盒/${peer.materialCount}料")
                                    if (peer.pcbCount > 0) append(" · ${peer.pcbCount} PCB")
                                    if (peer.recycleCount > 0) append(" · 回收站${peer.recycleCount}项")
                                    if (peer.hasJlcSession) append(" · 含立创登录")
                                }
                                Text(
                                    text = peerSummary,
                                    color = c.secondaryText,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(c.blue.copy(alpha = 0.13f))
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Rounded.Download, contentDescription = null, tint = c.blue, modifier = Modifier.size(14.dp))
                                Text("导入", color = c.blue, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        if (idx < state.peers.lastIndex) IosHairlineDivider(startIndent = 63.dp)
                    }
                }
            }

            // 2. Scan QR or Manual IP
            IosGroupedSection(
                title = "扫码直连 / 手动输入局域网 IP",
                footer = "如果路由器限制了局域网广播发现，可直接扫发送方屏幕上的二维码或输入其 IP 地址（默认端口 18899）。"
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    IosPrimaryButton(
                        text = "扫描对方屏幕二维码导入",
                        icon = Icons.Rounded.QrCodeScanner,
                        color = c.green,
                        enabled = !state.isDownloading,
                        onClick = onRequestScanSenderQr
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IosTextField(
                            value = manualAddress,
                            onValueChange = { manualAddress = it },
                            placeholder = "输入 IP，如 192.168.1.105",
                            modifier = Modifier.weight(1f)
                        )
                        IosSecondaryButton(
                            text = "拉取",
                            onClick = {
                                if (!state.isDownloading && manualAddress.isNotBlank()) {
                                    onFetchFromAddress(manualAddress)
                                }
                            }
                        )
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
        }
    }
}
