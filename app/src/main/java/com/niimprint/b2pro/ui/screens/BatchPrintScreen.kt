package com.niimprint.b2pro.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import com.niimprint.b2pro.model.BatchVariableResolver
import com.niimprint.b2pro.render.LabelRenderer
import com.niimprint.b2pro.ui.BatchMode
import com.niimprint.b2pro.ui.PrinterAppViewModel
import com.niimprint.b2pro.ui.components.IosActionChip
import com.niimprint.b2pro.ui.components.IosGroupedSection
import com.niimprint.b2pro.ui.components.IosHairlineDivider
import com.niimprint.b2pro.ui.components.IosPrimaryButton
import com.niimprint.b2pro.ui.components.IosSegmentedControl
import com.niimprint.b2pro.ui.components.IosSettingsRow
import com.niimprint.b2pro.ui.components.IosStepper
import com.niimprint.b2pro.ui.components.IosTextField
import com.niimprint.b2pro.ui.theme.IosTheme

@Composable
fun BatchPrintScreen(vm: PrinterAppViewModel) {
    val c = IosTheme.colors
    val doc by vm.document.collectAsState()
    val batch by vm.batchSpec.collectAsState()
    val variableRows = remember(batch) { batch.buildVariableRows() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.groupedBackground)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        IosSegmentedControl(
            items = listOf("递增序列 ({N})", "多行列表 ({1},{2})"),
            selectedIndex = if (batch.mode == BatchMode.SEQUENCE) 0 else 1,
            onSelect = { idx ->
                vm.updateBatchSpec { it.copy(mode = if (idx == 0) BatchMode.SEQUENCE else BatchMode.LINES) }
            }
        )

        // Quick helper bar to bind current template
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IosActionChip(
                label = "插入 {N} 占位符",
                icon = Icons.Rounded.AutoFixHigh,
                tint = c.blue,
                onClick = { vm.ensureSequencePlaceholder() }
            )
            IosActionChip(
                label = "套用资产序列模板",
                icon = Icons.Rounded.Layers,
                onClick = {
                    val assetTpl = vm.builtInTemplates.firstOrNull { it.id == "preset_asset" }
                    if (assetTpl != null) vm.loadTemplate(assetTpl, asCopy = true)
                }
            )
        }

        if (batch.mode == BatchMode.SEQUENCE) {
            IosGroupedSection(
                title = "序列号规则",
                footer = "画布中的文字、二维码、条形码或表格内包含 {N} 时，将自动按序替换为生成编号。"
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("前缀", color = c.secondaryText, fontSize = 12.sp)
                            Spacer(Modifier.height(4.dp))
                            IosTextField(
                                value = batch.prefix,
                                onValueChange = { v -> vm.updateBatchSpec { it.copy(prefix = v) } },
                                placeholder = "如 SN-"
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text("后缀", color = c.secondaryText, fontSize = 12.sp)
                            Spacer(Modifier.height(4.dp))
                            IosTextField(
                                value = batch.suffix,
                                onValueChange = { v -> vm.updateBatchSpec { it.copy(suffix = v) } },
                                placeholder = "可选"
                            )
                        }
                    }
                }
                IosHairlineDivider()
                IosSettingsRow(
                    title = "起始编号",
                    trailing = {
                        IosStepper(batch.startNumber, 0, 99999, onValueChange = { n ->
                            vm.updateBatchSpec { it.copy(startNumber = n) }
                        })
                    }
                )
                IosHairlineDivider()
                IosSettingsRow(
                    title = "打印张数",
                    trailing = {
                        IosStepper(batch.count, 1, 99, suffix = " 张", onValueChange = { n ->
                            vm.updateBatchSpec { it.copy(count = n) }
                        })
                    }
                )
                IosHairlineDivider()
                IosSettingsRow(
                    title = "递增步长",
                    trailing = {
                        IosStepper(batch.step, 1, 50, onValueChange = { n ->
                            vm.updateBatchSpec { it.copy(step = n) }
                        })
                    }
                )
                IosHairlineDivider()
                IosSettingsRow(
                    title = "补零位数",
                    trailing = {
                        IosStepper(batch.padDigits, 1, 8, suffix = " 位", onValueChange = { n ->
                            vm.updateBatchSpec { it.copy(padDigits = n) }
                        })
                    }
                )
            }
        } else {
            IosGroupedSection(
                title = "多行批量数据 (支持 CSV 逗号分列)",
                footer = "每行将打印 1 张标签。第 1 列对应 {1} 或 {N}，第 2 列对应 {2}，依此类推。"
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    IosTextField(
                        value = batch.rawLines,
                        onValueChange = { v -> vm.updateBatchSpec { it.copy(rawLines = v) } },
                        placeholder = "每行一条记录，可用逗号分列，如：\n苹果,¥12.8/kg\n蓝莓,¥29.9/盒",
                        singleLine = false,
                        minLines = 5,
                        maxLines = 10
                    )
                }
            }
        }

        // Live preview carousel of first 12 resolved labels
        IosGroupedSection(
            title = "逐张预览（共 ${variableRows.size} 张）"
        ) {
            if (variableRows.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("暂无可打印数据", color = c.tertiaryText, fontSize = 14.sp)
                }
            } else {
                LazyRow(
                    contentPadding = PaddingValues(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    itemsIndexed(variableRows.take(12)) { idx, rowVars ->
                        val resolvedDoc = remember(doc, rowVars) {
                            BatchVariableResolver.resolve(doc, rowVars)
                        }
                        val bmp = remember(resolvedDoc) {
                            LabelRenderer.renderPreview(resolvedDoc, targetWidthPx = 420).asImageBitmap()
                        }
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.width(176.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(104.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(c.canvasMat)
                                    .padding(8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Image(
                                    bitmap = bmp,
                                    contentDescription = "第 ${idx + 1} 张预览",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .shadow(3.dp, RoundedCornerShape(6.dp))
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(Color.White)
                                        .aspectRatio((doc.widthMm / doc.heightMm).coerceIn(0.6f, 2.5f))
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "#${idx + 1} · ${rowVars["{N}"].orEmpty()}",
                                color = c.secondaryText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        IosPrimaryButton(
            text = "开始批量打印 (${variableRows.size} 张)",
            icon = Icons.Rounded.Print,
            enabled = variableRows.isNotEmpty(),
            onClick = { vm.printBatchDocuments() }
        )

        Spacer(Modifier.height(12.dp))
    }
}
