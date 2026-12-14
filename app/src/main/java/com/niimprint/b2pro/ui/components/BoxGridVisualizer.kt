package com.niimprint.b2pro.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.niimprint.b2pro.model.StorageBox
import com.niimprint.b2pro.model.StorageCell
import com.niimprint.b2pro.ui.theme.IosTheme

/**
 * Interactive iOS-style proportional grid visualizer for StorageBox.
 * Supports unlimited rows & columns with automatic smooth 2D scrolling on large grids,
 * while accurately rendering both 1x1 small cells and merged (rowSpan x colSpan) big cells.
 */
@Composable
fun BoxGridVisualizer(
    box: StorageBox,
    selectedCellId: String?,
    highlightedCellId: String? = null,
    stagedSlotBadges: Map<String, String> = emptyMap(),
    cellHeight: Dp = 56.dp,
    maxViewportHeight: Dp = 360.dp,
    onCellClick: (StorageCell) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = IosTheme.colors
    val gap = 6.dp
    val minColWidth = 60.dp
    val totalHeight = cellHeight * box.gridRows + gap * (box.gridRows - 1).coerceAtLeast(0)

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val fitColWidth = (maxWidth - gap * (box.gridCols - 1).coerceAtLeast(0)) / box.gridCols.coerceAtLeast(1)
        val colWidth = if (fitColWidth < minColWidth) minColWidth else fitColWidth
        val totalWidth = colWidth * box.gridCols + gap * (box.gridCols - 1).coerceAtLeast(0)
        val needsHScroll = totalWidth > maxWidth
        val needsVScroll = totalHeight > maxViewportHeight

        val hScrollState = rememberScrollState()
        val vScrollState = rememberScrollState()

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (needsVScroll) Modifier.heightIn(max = maxViewportHeight).verticalScroll(vScrollState) else Modifier)
                .then(if (needsHScroll) Modifier.horizontalScroll(hScrollState) else Modifier)
        ) {
            Box(
                modifier = Modifier
                    .width(totalWidth)
                    .height(totalHeight)
            ) {
                box.cells.forEach { cell ->
                    val x = (colWidth + gap) * cell.col
                    val y = (cellHeight + gap) * cell.row
                    val w = colWidth * cell.colSpan + gap * (cell.colSpan - 1)
                    val h = cellHeight * cell.rowSpan + gap * (cell.rowSpan - 1)

                    val isSelected = cell.id == selectedCellId
                    val isHighlighted = cell.id == highlightedCellId
                    val hasItems = cell.items.isNotEmpty()
                    val isGrayArchived = cell.isGrayArchived

                    val bgColor = when {
                        isHighlighted -> c.orange.copy(alpha = 0.22f)
                        isSelected -> c.blue.copy(alpha = 0.16f)
                        hasItems -> c.green.copy(alpha = 0.11f)
                        isGrayArchived -> Color(0xFF8E8E93).copy(alpha = 0.22f)
                        else -> c.tertiaryFill
                    }
                    val borderColor = when {
                        isHighlighted -> c.orange
                        isSelected -> c.blue
                        hasItems -> c.green.copy(alpha = 0.55f)
                        isGrayArchived -> Color(0xFF8E8E93).copy(alpha = 0.65f)
                        else -> c.separator.copy(alpha = 0.7f)
                    }
                    val borderWidth = if (isSelected || isHighlighted) 1.8.dp else 0.8.dp

                    Box(
                        modifier = Modifier
                            .offset(x = x, y = y)
                            .size(w, h)
                            .clip(RoundedCornerShape(10.dp))
                            .background(bgColor)
                            .border(borderWidth, borderColor, RoundedCornerShape(10.dp))
                            .clickable { onCellClick(cell) }
                            .padding(horizontal = 5.dp, vertical = 4.dp)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = cell.label,
                                color = when {
                                    isHighlighted -> c.orange
                                    isSelected -> c.blue
                                    isGrayArchived -> c.secondaryText
                                    else -> c.primaryText
                                },
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (cell.isBigCell && !hasItems && !isGrayArchived) {
                                Text(
                                    text = "大格 ${cell.colSpan}×${cell.rowSpan}",
                                    color = c.tertiaryText,
                                    fontSize = 9.5.sp,
                                    maxLines = 1
                                )
                            }
                            if (hasItems) {
                                Spacer(Modifier.height(1.dp))
                                val firstPm = cell.items.first().pm
                                val extra = if (cell.items.size > 1) " +${cell.items.size - 1}" else ""
                                Text(
                                    text = "$firstPm$extra",
                                    color = c.secondaryText,
                                    fontSize = 9.5.sp,
                                    lineHeight = 11.sp,
                                    maxLines = if (cell.rowSpan > 1) 3 else 2,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center
                                )
                            } else if (isGrayArchived) {
                                Spacer(Modifier.height(1.dp))
                                val prevPm = cell.archivedItems.first().pm
                                Text(
                                    text = prevPm,
                                    color = c.tertiaryText,
                                    fontSize = 9.sp,
                                    lineHeight = 10.5.sp,
                                    maxLines = if (cell.rowSpan > 1) 3 else 2,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center
                                )
                            } else if (!cell.isBigCell) {
                                Text(
                                    text = "空",
                                    color = c.tertiaryText,
                                    fontSize = 9.5.sp
                                )
                            }
                        }
                        val badge = stagedSlotBadges[cell.id]
                        if (badge != null) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(c.blue)
                                    .padding(horizontal = 3.5.dp, vertical = 0.5.dp)
                            ) {
                                Text(
                                    text = badge,
                                    color = Color.White,
                                    fontSize = 8.5.sp,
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
