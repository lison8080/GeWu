package com.niimprint.b2pro.model

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class ParsedQrResult(
    val raw: String,
    val pm: String? = null,
    val pc: String? = null,
    val qty: String? = null,
    val boxCode: String? = null,
    val slotLabel: String? = null
) {
    val isBoxOnlyQr: Boolean
        get() = !boxCode.isNullOrBlank() && pm.isNullOrBlank() && slotLabel.isNullOrBlank()

    val isMaterialQr: Boolean
        get() = !pm.isNullOrBlank() && !boxCode.isNullOrBlank() && !slotLabel.isNullOrBlank()
}

/**
 * Parser & encoder for LCSC original QR codes and our compact LCSC-style material / box QR codes.
 *
 * Examples supported:
 * - LCSC bag QR: `{pbn:PICK2305,pc:C25804,pm:0603WAF1002T5E,qty:100}`
 * - Our material QR (13x13mm): `{pm:0603WAF1002T5E,box:BOX01,slot:A1}`
 * - Our box QR (30x30mm): `{box:BOX01}`
 * - Standard JSON variants with quotes
 */
object LcscQrCodec {

    private val KEY_VALUE_REGEX = Regex("""["']?([A-Za-z0-9_]+)["']?\s*:\s*(?:"([^"]*)"|'([^']*)'|([^,，}\r\n]+))""")

    fun parse(rawInput: String): ParsedQrResult {
        val raw = rawInput.trim()
        if (raw.isEmpty()) return ParsedQrResult(raw = "")

        val map = LinkedHashMap<String, String>()
        if (raw.contains(":")) {
            for (match in KEY_VALUE_REGEX.findAll(raw)) {
                val key = match.groupValues[1].trim().lowercase()
                val value = (match.groupValues[2].ifEmpty {
                    match.groupValues[3].ifEmpty { match.groupValues[4] }
                }).trim()
                if (key.isNotEmpty() && value.isNotEmpty()) {
                    map[key] = value
                }
            }
        }

        val pm = map["pm"]
        val pc = map["pc"]
        val qty = map["qty"]
        val box = map["box"] ?: map["boxcode"] ?: map["box_id"]
        val slot = map["slot"] ?: map["cell"] ?: map["pos"]

        return ParsedQrResult(
            raw = raw,
            pm = pm,
            pc = pc,
            qty = qty,
            boxCode = box,
            slotLabel = slot
        )
    }

    /** Compact LCSC-style payload for 13x13mm material QR */
    fun encodeMaterialQr(pm: String, boxCode: String, slotLabel: String): String {
        val safePm = sanitizeField(pm)
        val safeBox = sanitizeField(boxCode)
        val safeSlot = sanitizeField(slotLabel)
        return "{pm:$safePm,box:$safeBox,slot:$safeSlot}"
    }

    /** Compact LCSC-style payload for 30x30mm box QR */
    fun encodeBoxQr(boxCode: String): String {
        return "{box:${sanitizeField(boxCode)}}"
    }

    /**
     * Unified smart resolver for the Print page QR scanner:
     * 1) Box QR (`{box:...}` or plain text matching an existing boxCode) -> SwitchBox / UnknownBox
     * 2) Software material QR (`{pm:...,box:...,slot:...}`) or original LCSC bag QR (`{pm:...,pc:...}`):
     *    - If the material already exists in any storage box, auto-locate that box & cell!
     *    - Else if the QR itself carries a valid boxCode + slotLabel, locate that box & cell!
     *    - Else treat as a brand-new material to place in the current box.
     */
    fun resolveForPrintPage(
        rawInput: String,
        boxes: List<StorageBox>,
        preferredBoxId: String? = null
    ): PrintScanResolution {
        val raw = rawInput.trim()
        val parsed = parse(raw)

        // 1. Explicit Box-only QR ({box:BOX01})
        if (parsed.pm.isNullOrBlank() && !parsed.boxCode.isNullOrBlank()) {
            val matchedBox = boxes.firstOrNull { it.boxCode.equals(parsed.boxCode, ignoreCase = true) }
            return if (matchedBox != null) PrintScanResolution.SwitchBox(matchedBox)
            else PrintScanResolution.UnknownBox(parsed.boxCode)
        }

        // 2. Plain text QR/barcode directly matching an existing boxCode (e.g. "000000001")
        if (parsed.pm.isNullOrBlank() && parsed.boxCode.isNullOrBlank()) {
            val plainBox = boxes.firstOrNull { it.boxCode.equals(raw, ignoreCase = true) }
            if (plainBox != null) return PrintScanResolution.SwitchBox(plainBox)
        }

        val extractedPm = parsed.pm?.takeIf { it.isNotBlank() } ?: raw
        val extractedPc = parsed.pc.orEmpty()

        // 3. If QR includes boxCode + slotLabel, check if that exact location holds the material first
        val qrBox = parsed.boxCode?.let { code ->
            boxes.firstOrNull { it.boxCode.equals(code, ignoreCase = true) }
        }
        val qrCell = if (qrBox != null && !parsed.slotLabel.isNullOrBlank()) {
            qrBox.findCellByLabel(parsed.slotLabel)
        } else null

        if (qrBox != null && qrCell != null && qrCell.items.any { matchesMaterial(it, extractedPm, extractedPc) }) {
            return PrintScanResolution.MaterialLocated(
                pm = extractedPm,
                pc = extractedPc,
                box = qrBox,
                cell = qrCell,
                matchedExistingInventory = true
            )
        }

        // 4. Search active inventory across all boxes (prefer currently selected box first)
        val orderedBoxes = if (preferredBoxId != null) {
            boxes.sortedByDescending { it.id == preferredBoxId }
        } else boxes

        for (box in orderedBoxes) {
            val cell = box.sortedCells().firstOrNull { c ->
                c.items.any { matchesMaterial(it, extractedPm, extractedPc) }
            }
            if (cell != null) {
                return PrintScanResolution.MaterialLocated(
                    pm = extractedPm,
                    pc = extractedPc,
                    box = box,
                    cell = cell,
                    matchedExistingInventory = true
                )
            }
        }

        // 5. Not in active inventory yet, but software material QR specifies a valid box + slot
        if (qrBox != null && qrCell != null) {
            return PrintScanResolution.MaterialLocated(
                pm = extractedPm,
                pc = extractedPc,
                box = qrBox,
                cell = qrCell,
                matchedExistingInventory = false
            )
        }

        return PrintScanResolution.NewMaterial(pm = extractedPm, pc = extractedPc)
    }

    private fun matchesMaterial(item: StoredMaterial, pm: String, pc: String): Boolean {
        if (pm.isNotBlank() && item.pm.equals(pm, ignoreCase = true)) return true
        if (pc.isNotBlank() && item.pc.equals(pc, ignoreCase = true)) return true
        return false
    }

    private fun sanitizeField(value: String): String =
        value.trim().replace("{", "").replace("}", "").replace(",", " ")
}

sealed interface PrintScanResolution {
    data class SwitchBox(val box: StorageBox) : PrintScanResolution
    data class UnknownBox(val boxCode: String) : PrintScanResolution
    data class MaterialLocated(
        val pm: String,
        val pc: String,
        val box: StorageBox,
        val cell: StorageCell,
        val matchedExistingInventory: Boolean
    ) : PrintScanResolution
    data class NewMaterial(val pm: String, val pc: String) : PrintScanResolution
}

data class StoredMaterial(
    val id: String = UUID.randomUUID().toString(),
    val pm: String,
    val pc: String = "",
    val note: String = "",
    val updatedAt: Long = System.currentTimeMillis()
)

data class StorageCell(
    val id: String = UUID.randomUUID().toString(),
    val label: String,
    val row: Int,
    val col: Int,
    val rowSpan: Int = 1,
    val colSpan: Int = 1,
    val items: List<StoredMaterial> = emptyList(),
    val archivedItems: List<StoredMaterial> = emptyList()
) {
    val isBigCell: Boolean get() = rowSpan > 1 || colSpan > 1
    val isGrayArchived: Boolean get() = items.isEmpty() && archivedItems.isNotEmpty()
    val sizeTag: String
        get() = if (isBigCell) "大格 ${colSpan}×${rowSpan}" else "小格"
}

data class BoxLabelTemplate(
    val widthMm: Float = 40f,
    val heightMm: Float = 30f,
    val qrSizeMm: Float = 30f,
    val codeRotationDeg: Int = 0 // 0 = 横排正显, 270 = 竖排(码在上), 90 = 竖排(码在下)
) {
    fun summaryLabel(): String =
        "${widthMm.toInt()}×${heightMm.toInt()}mm · 码${qrSizeMm.toInt()}mm"

    companion object {
        val DEFAULT = BoxLabelTemplate()
        val PRESETS = listOf(
            BoxLabelTemplate(40f, 30f, 30f, 0),
            BoxLabelTemplate(50f, 30f, 30f, 0),
            BoxLabelTemplate(40f, 20f, 20f, 0),
            BoxLabelTemplate(30f, 20f, 20f, 0),
            BoxLabelTemplate(50f, 50f, 38f, 0)
        )
    }
}

data class MaterialLabelTemplate(
    val widthMm: Float = 40f,
    val heightMm: Float = 30f,
    val splitCols: Int = 2,
    val splitRows: Int = 2,
    val qrSizeMm: Float = 14.6f,
    val showSlotInQrCenter: Boolean = true,
    val showCutLines: Boolean = true,
    val rotatePmText: Boolean = true
) {
    val safeCols: Int get() = splitCols.coerceIn(1, 4)
    val safeRows: Int get() = splitRows.coerceIn(1, 4)
    val slotCount: Int get() = safeCols * safeRows
    val subCellWidthMm: Float get() = widthMm / safeCols
    val subCellHeightMm: Float get() = heightMm / safeRows

    fun summaryLabel(): String {
        val splitDesc = if (slotCount == 1) "单张" else "${safeCols}×${safeRows}(${slotCount}联)"
        return "${widthMm.toInt()}×${heightMm.toInt()}mm · $splitDesc"
    }

    fun recommendedQrMm(): Float {
        val cw = subCellWidthMm
        val ch = subCellHeightMm
        return if (cw >= ch) {
            minOf(ch - 0.4f, cw * 0.74f).coerceIn(6f, 44f)
        } else {
            minOf(cw - 0.4f, ch * 0.68f).coerceIn(6f, 44f)
        }
    }

    companion object {
        val DEFAULT = MaterialLabelTemplate()
        val PRESETS = listOf(
            MaterialLabelTemplate(40f, 30f, 2, 2, 14.6f, true, true, true),
            MaterialLabelTemplate(50f, 30f, 2, 2, 14.6f, true, true, true),
            MaterialLabelTemplate(50f, 30f, 2, 1, 20f, true, true, false),
            MaterialLabelTemplate(40f, 30f, 2, 1, 18f, true, true, false),
            MaterialLabelTemplate(40f, 20f, 2, 1, 14f, true, true, true),
            MaterialLabelTemplate(30f, 20f, 1, 1, 18f, true, false, true),
            MaterialLabelTemplate(40f, 30f, 1, 1, 26f, true, false, false)
        )
    }
}

data class StorageBox(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val boxCode: String,
    val gridRows: Int,
    val gridCols: Int,
    val cells: List<StorageCell>,
    val codeRotationDeg: Int = 0, // kept in sync with boxTemplate.codeRotationDeg for backwards compatibility
    val useNumericLabels: Boolean = true,
    val boxTemplate: BoxLabelTemplate = BoxLabelTemplate.DEFAULT,
    val materialTemplate: MaterialLabelTemplate = MaterialLabelTemplate.DEFAULT,
    val updatedAt: Long = System.currentTimeMillis()
) {
    val totalMaterialsCount: Int get() = cells.sumOf { it.items.size }
    val occupiedCellsCount: Int get() = cells.count { it.items.isNotEmpty() }

    fun findCellById(cellId: String): StorageCell? = cells.firstOrNull { it.id == cellId }

    fun findCellByLabel(label: String): StorageCell? =
        cells.firstOrNull { it.label.equals(label.trim(), ignoreCase = true) }

    /** Sorted top-to-bottom, then left-to-right (column-major). */
    fun sortedCells(): List<StorageCell> = cells.sortedWith(compareBy({ it.col }, { it.row }))

    fun canMergeRight(cellId: String): Boolean = findRightMergeNeighbor(cellId) != null

    fun canMergeDown(cellId: String): Boolean = findDownMergeNeighbor(cellId) != null

    private fun findRightMergeNeighbor(cellId: String): StorageCell? {
        val target = findCellById(cellId) ?: return null
        val nextCol = target.col + target.colSpan
        if (nextCol >= gridCols) return null
        return cells.firstOrNull {
            it.row == target.row && it.col == nextCol && it.rowSpan == target.rowSpan
        }
    }

    private fun findDownMergeNeighbor(cellId: String): StorageCell? {
        val target = findCellById(cellId) ?: return null
        val nextRow = target.row + target.rowSpan
        if (nextRow >= gridRows) return null
        return cells.firstOrNull {
            it.col == target.col && it.row == nextRow && it.colSpan == target.colSpan
        }
    }

    fun mergeRight(cellId: String): StorageBox {
        val target = findCellById(cellId) ?: return this
        val neighbor = findRightMergeNeighbor(cellId) ?: return this
        val merged = target.copy(
            colSpan = target.colSpan + neighbor.colSpan,
            items = (target.items + neighbor.items).distinctBy { it.pm }
        )
        val updated = copy(
            cells = cells.filterNot { it.id == neighbor.id }.map { if (it.id == target.id) merged else it },
            updatedAt = System.currentTimeMillis()
        )
        return if (useNumericLabels) updated.renumberCells(true) else updated
    }

    fun mergeDown(cellId: String): StorageBox {
        val target = findCellById(cellId) ?: return this
        val neighbor = findDownMergeNeighbor(cellId) ?: return this
        val merged = target.copy(
            rowSpan = target.rowSpan + neighbor.rowSpan,
            items = (target.items + neighbor.items).distinctBy { it.pm }
        )
        val updated = copy(
            cells = cells.filterNot { it.id == neighbor.id }.map { if (it.id == target.id) merged else it },
            updatedAt = System.currentTimeMillis()
        )
        return if (useNumericLabels) updated.renumberCells(true) else updated
    }

    fun splitCell(cellId: String): StorageBox {
        val target = findCellById(cellId) ?: return this
        if (!target.isBigCell) return this
        val subCells = ArrayList<StorageCell>()
        for (dc in 0 until target.colSpan) {
            for (dr in 0 until target.rowSpan) {
                val r = target.row + dr
                val c = target.col + dc
                val isOrigin = dr == 0 && dc == 0
                subCells.add(
                    StorageCell(
                        id = if (isOrigin) target.id else UUID.randomUUID().toString(),
                        label = defaultCellLabel(r, c),
                        row = r,
                        col = c,
                        rowSpan = 1,
                        colSpan = 1,
                        items = if (isOrigin) target.items else emptyList()
                    )
                )
            }
        }
        val updated = copy(
            cells = cells.filterNot { it.id == target.id } + subCells,
            updatedAt = System.currentTimeMillis()
        )
        return if (useNumericLabels) updated.renumberCells(true) else updated
    }

    fun renameCell(cellId: String, newLabel: String): StorageBox {
        val clean = newLabel.trim()
        if (clean.isEmpty()) return this
        return copy(
            cells = cells.map { if (it.id == cellId) it.copy(label = clean) else it },
            updatedAt = System.currentTimeMillis()
        )
    }

    fun addOrUpdateMaterial(cellId: String, pm: String, pc: String = "", note: String = ""): StorageBox {
        val cleanPm = pm.trim()
        if (cleanPm.isEmpty()) return this
        return copy(
            cells = cells.map { cell ->
                if (cell.id != cellId) cell
                else {
                    val existingIdx = cell.items.indexOfFirst { it.pm.equals(cleanPm, ignoreCase = true) }
                    val updatedItems = cell.items.toMutableList()
                    if (existingIdx >= 0) {
                        val old = updatedItems[existingIdx]
                        updatedItems[existingIdx] = old.copy(
                            pm = cleanPm,
                            pc = pc.ifBlank { old.pc },
                            note = note.ifBlank { old.note },
                            updatedAt = System.currentTimeMillis()
                        )
                    } else {
                        updatedItems.add(StoredMaterial(pm = cleanPm, pc = pc, note = note))
                    }
                    cell.copy(items = updatedItems, archivedItems = emptyList())
                }
            },
            updatedAt = System.currentTimeMillis()
        )
    }

    fun removeMaterial(cellId: String, materialId: String): StorageBox {
        return copy(
            cells = cells.map { cell ->
                if (cell.id != cellId) cell
                else {
                    val removed = cell.items.firstOrNull { it.id == materialId }
                    val remaining = cell.items.filterNot { it.id == materialId }
                    val nextArchived = if (removed != null) {
                        (listOf(removed.copy(updatedAt = System.currentTimeMillis())) +
                            cell.archivedItems.filterNot { it.pm.equals(removed.pm, ignoreCase = true) })
                            .take(6)
                    } else cell.archivedItems
                    cell.copy(items = remaining, archivedItems = nextArchived)
                }
            },
            updatedAt = System.currentTimeMillis()
        )
    }

    fun restoreArchivedMaterial(cellId: String, materialId: String): StorageBox {
        return copy(
            cells = cells.map { cell ->
                if (cell.id != cellId) cell
                else {
                    val target = cell.archivedItems.firstOrNull { it.id == materialId } ?: return@map cell
                    val existingIdx = cell.items.indexOfFirst { it.pm.equals(target.pm, ignoreCase = true) }
                    val nextItems = cell.items.toMutableList()
                    if (existingIdx >= 0) {
                        nextItems[existingIdx] = target.copy(updatedAt = System.currentTimeMillis())
                    } else {
                        nextItems.add(target.copy(updatedAt = System.currentTimeMillis()))
                    }
                    val nextArchived = cell.archivedItems.filterNot { it.id == materialId }
                    cell.copy(items = nextItems, archivedItems = nextArchived)
                }
            },
            updatedAt = System.currentTimeMillis()
        )
    }

    fun clearArchivedMaterials(cellId: String): StorageBox {
        return copy(
            cells = cells.map { cell ->
                if (cell.id != cellId) cell else cell.copy(archivedItems = emptyList())
            },
            updatedAt = System.currentTimeMillis()
        )
    }

    /**
     * Generates this box's label document dynamically from `boxTemplate` (any paper size & QR size!).
     * - Landscape (`w > h`, e.g. 40x30 or 50x30): QR on left, box code in right strip `(w - qr) x h`
     * - Portrait / Square (`h >= w`, e.g. 50x50 or 30x40): QR on top, box code cleanly underneath
     */
    fun toBoxQrDocument(rotationOverride: Int = boxTemplate.codeRotationDeg): LabelDocument {
        val w = boxTemplate.widthMm.coerceIn(15f, 100f)
        val h = boxTemplate.heightMm.coerceIn(12f, 50f)
        val rot = when (rotationOverride) {
            90, 270 -> rotationOverride
            else -> 0
        }

        val isLandscapeWithRightStrip = w > h + 2f
        val qrSize = if (isLandscapeWithRightStrip) {
            boxTemplate.qrSizeMm.coerceIn(8f, minOf(h, w - 5f))
        } else {
            boxTemplate.qrSizeMm.coerceIn(8f, minOf(w, h - 5f))
        }

        val qrElement: QrCodeElement
        val textElement: TextElement

        if (isLandscapeWithRightStrip) {
            val qrY = ((h - qrSize) / 2f).coerceAtLeast(0f)
            qrElement = QrCodeElement(
                id = "box_qr_only",
                xMm = 0f,
                yMm = qrY,
                wMm = qrSize,
                hMm = qrSize,
                content = LcscQrCodec.encodeBoxQr(boxCode),
                eccLevel = QrEccLevel.M
            )
            val stripW = (w - qrSize).coerceAtLeast(4f)
            val centerX = qrSize + stripW / 2f
            val centerY = h / 2f
            textElement = if (rot == 0) {
                val fontPt = when {
                    boxCode.length <= 3 -> (stripW * 1.1f).coerceIn(7f, 16f)
                    boxCode.length <= 5 -> (stripW * 0.9f).coerceIn(6.5f, 13f)
                    boxCode.length <= 10 -> (stripW * 0.78f).coerceIn(6f, 11f)
                    else -> 6.5f
                }
                TextElement(
                    id = "box_code_label",
                    xMm = qrSize + 0.3f,
                    yMm = 1f,
                    wMm = (stripW - 0.6f).coerceAtLeast(3.5f),
                    hMm = (h - 2f).coerceAtLeast(6f),
                    rotationDeg = 0,
                    text = boxCode,
                    fontSizePt = fontPt,
                    bold = true,
                    align = TextAlignMode.CENTER
                )
            } else {
                val boxW = (h - 2f).coerceAtLeast(8f)
                val boxH = (stripW - 0.8f).coerceAtLeast(4f)
                val fontPt = when {
                    boxCode.length <= 5 -> 15f
                    boxCode.length <= 8 -> 12.5f
                    boxCode.length <= 12 -> 10f
                    else -> 8f
                }
                TextElement(
                    id = "box_code_label",
                    xMm = centerX - boxW / 2f,
                    yMm = centerY - boxH / 2f,
                    wMm = boxW,
                    hMm = boxH,
                    rotationDeg = rot,
                    text = boxCode,
                    fontSizePt = fontPt,
                    bold = true,
                    align = TextAlignMode.CENTER
                )
            }
        } else {
            // Square or portrait box label: QR centered at top, bold box code underneath
            val qrX = ((w - qrSize) / 2f).coerceAtLeast(0f)
            qrElement = QrCodeElement(
                id = "box_qr_only",
                xMm = qrX,
                yMm = 0.5f,
                wMm = qrSize,
                hMm = qrSize,
                content = LcscQrCodec.encodeBoxQr(boxCode),
                eccLevel = QrEccLevel.M
            )
            val bottomH = (h - qrSize - 1f).coerceAtLeast(4f)
            val fontPt = (bottomH * 1.45f).coerceIn(7f, 16f)
            textElement = TextElement(
                id = "box_code_label",
                xMm = 1f,
                yMm = qrSize + 0.7f,
                wMm = (w - 2f).coerceAtLeast(8f),
                hMm = bottomH,
                rotationDeg = 0,
                text = boxCode,
                fontSizePt = fontPt,
                bold = true,
                align = TextAlignMode.CENTER
            )
        }

        return LabelDocument(
            id = "box_qr_$id",
            name = "物料盒 · $name",
            widthMm = w,
            heightMm = h,
            dpi = 300,
            category = "物料盒子 · ${w.toInt()}×${h.toInt()}",
            elements = listOf(qrElement, textElement)
        )
    }

    fun renumberCells(numericLabels: Boolean = useNumericLabels): StorageBox {
        val ordered = sortedCells()
        val relabeled = ordered.mapIndexed { idx, cell ->
            val nextLabel = if (numericLabels) (idx + 1).toString() else defaultCellLabel(cell.row, cell.col)
            cell.copy(label = nextLabel)
        }
        return copy(
            cells = relabeled,
            useNumericLabels = numericLabels,
            updatedAt = System.currentTimeMillis()
        )
    }

    fun addRow(numericLabels: Boolean = useNumericLabels): StorageBox {
        val r = gridRows
        val added = (0 until gridCols).map { c ->
            StorageCell(
                label = defaultCellLabel(r, c),
                row = r,
                col = c
            )
        }
        val expanded = copy(
            gridRows = gridRows + 1,
            cells = cells + added,
            updatedAt = System.currentTimeMillis()
        )
        return if (numericLabels) expanded.renumberCells(true) else expanded
    }

    fun addColumn(numericLabels: Boolean = useNumericLabels): StorageBox {
        val c = gridCols
        val added = (0 until gridRows).map { r ->
            StorageCell(
                label = defaultCellLabel(r, c),
                row = r,
                col = c
            )
        }
        val expanded = copy(
            gridCols = gridCols + 1,
            cells = cells + added,
            updatedAt = System.currentTimeMillis()
        )
        return if (numericLabels) expanded.renumberCells(true) else expanded
    }

    fun removeRow(numericLabels: Boolean = useNumericLabels): Pair<StorageBox, Int> {
        if (gridRows <= 1) return this to 0
        return redefine(
            newRows = gridRows - 1,
            newCols = gridCols,
            newUseNumericLabels = numericLabels,
            keepMergedBigCells = true
        )
    }

    fun removeColumn(numericLabels: Boolean = useNumericLabels): Pair<StorageBox, Int> {
        if (gridCols <= 1) return this to 0
        return redefine(
            newRows = gridRows,
            newCols = gridCols - 1,
            newUseNumericLabels = numericLabels,
            keepMergedBigCells = true
        )
    }

    /**
     * Redefines an existing box's name, boxCode, grid dimensions (rows x cols), and label style
     * while guaranteeing 100% lossless preservation of all stored materials!
     * - Cells inside the new bounds keep their exact (row, col) position and materials.
     * - If the grid shrinks, any materials from out-of-bounds cells are safely relocated to the nearest in-bounds cell.
     * Returns Pair(updatedBox, relocatedMaterialsCount).
     */
    fun redefine(
        newName: String = name,
        newBoxCode: String = boxCode,
        newRows: Int,
        newCols: Int,
        newUseNumericLabels: Boolean = useNumericLabels,
        keepMergedBigCells: Boolean = true,
        newBoxTemplate: BoxLabelTemplate = boxTemplate,
        newMaterialTemplate: MaterialLabelTemplate = materialTemplate
    ): Pair<StorageBox, Int> {
        val safeR = newRows.coerceAtLeast(1)
        val safeC = newCols.coerceAtLeast(1)
        val occupied = Array(safeR) { BooleanArray(safeC) }
        val keptCells = ArrayList<StorageCell>()
        val orphanedItems = ArrayList<Triple<Int, Int, List<StoredMaterial>>>()

        // 1. Place existing cells that start inside the new grid
        val orderedOld = sortedCells()
        for (cell in orderedOld) {
            if (cell.row < safeR && cell.col < safeC) {
                val targetRowSpan = if (keepMergedBigCells) cell.rowSpan.coerceAtMost(safeR - cell.row) else 1
                val targetColSpan = if (keepMergedBigCells) cell.colSpan.coerceAtMost(safeC - cell.col) else 1

                // Verify span does not collide with already placed cells
                var canPlaceSpan = true
                for (r in cell.row until cell.row + targetRowSpan) {
                    for (c in cell.col until cell.col + targetColSpan) {
                        if (occupied[r][c]) {
                            canPlaceSpan = false
                            break
                        }
                    }
                    if (!canPlaceSpan) break
                }

                val finalRowSpan = if (canPlaceSpan) targetRowSpan else 1
                val finalColSpan = if (canPlaceSpan) targetColSpan else 1

                if (!occupied[cell.row][cell.col]) {
                    for (r in cell.row until cell.row + finalRowSpan) {
                        for (c in cell.col until cell.col + finalColSpan) {
                            occupied[r][c] = true
                        }
                    }
                    keptCells.add(
                        cell.copy(
                            rowSpan = finalRowSpan,
                            colSpan = finalColSpan
                        )
                    )
                } else if (cell.items.isNotEmpty()) {
                    orphanedItems.add(Triple(cell.row, cell.col, cell.items))
                }
            } else if (cell.items.isNotEmpty()) {
                orphanedItems.add(Triple(cell.row, cell.col, cell.items))
            }
        }

        // 2. Fill any remaining uncovered (r, c) with fresh 1x1 small cells (column-major)
        for (c in 0 until safeC) {
            for (r in 0 until safeR) {
                if (!occupied[r][c]) {
                    keptCells.add(
                        StorageCell(
                            label = defaultCellLabel(r, c),
                            row = r,
                            col = c,
                            rowSpan = 1,
                            colSpan = 1
                        )
                    )
                }
            }
        }

        // 3. Build intermediate box and renumber top-to-bottom, left-to-right
        var nextBox = copy(
            name = newName.trim().ifEmpty { name },
            boxCode = newBoxCode.trim().ifEmpty { boxCode },
            gridRows = safeR,
            gridCols = safeC,
            cells = keptCells,
            useNumericLabels = newUseNumericLabels,
            codeRotationDeg = newBoxTemplate.codeRotationDeg,
            boxTemplate = newBoxTemplate,
            materialTemplate = newMaterialTemplate,
            updatedAt = System.currentTimeMillis()
        ).renumberCells(newUseNumericLabels)

        // 4. Relocate any orphaned materials from shrunk-away cells to nearest valid cell (zero data loss!)
        var relocatedCount = 0
        for ((oldR, oldC, items) in orphanedItems) {
            val targetR = oldR.coerceAtMost(safeR - 1)
            val targetC = oldC.coerceAtMost(safeC - 1)
            val targetCell = nextBox.cells.firstOrNull { cell ->
                targetR in cell.row until (cell.row + cell.rowSpan) &&
                    targetC in cell.col until (cell.col + cell.colSpan)
            } ?: nextBox.sortedCells().last()

            for (item in items) {
                nextBox = nextBox.addOrUpdateMaterial(targetCell.id, item.pm, item.pc, item.note)
                relocatedCount++
            }
        }

        return nextBox to relocatedCount
    }

    /**
     * Detects legacy row-major numeric boxes (e.g. Row 0: 1,2,3; Row 1: 4,5,6) and migrates them
     * cleanly to column-major top-to-bottom, left-to-right (Row 0: 1,3,5; Row 1: 2,4,6).
     */
    fun migrateLegacyRowMajorNumericIfNeeded(): StorageBox {
        if (gridRows < 2 || gridCols < 2) return this
        val allPureInts = cells.isNotEmpty() && cells.all { it.label.toIntOrNull() != null }
        if (!allPureInts) return this
        val rowMajorOrder = cells.sortedWith(compareBy({ it.row }, { it.col }))
        val isLegacyRowMajor = rowMajorOrder.indices.all { idx ->
            rowMajorOrder[idx].label.toIntOrNull() == idx + 1
        }
        return if (isLegacyRowMajor) renumberCells(numericLabels = true) else this
    }

    companion object {
        fun indexToLetters(index: Int): String {
            var n = index + 1
            val sb = StringBuilder()
            while (n > 0) {
                val rem = (n - 1) % 26
                sb.append(('A'.code + rem).toChar())
                n = (n - 1) / 26
            }
            return sb.reverse().toString()
        }

        /**
         * Column-major labeling (从上到下，从左到右):
         * Col 0 = A (A1, A2, A3...), Col 1 = B (B1, B2, B3...), ..., Col 26 = AA (AA1...)
         */
        fun defaultCellLabel(row: Int, col: Int): String {
            return "${indexToLetters(col)}${row + 1}"
        }

        fun createGrid(
            name: String,
            boxCode: String,
            rows: Int,
            cols: Int,
            numericLabels: Boolean = false,
            boxTemplate: BoxLabelTemplate = BoxLabelTemplate.DEFAULT,
            materialTemplate: MaterialLabelTemplate = MaterialLabelTemplate.DEFAULT
        ): StorageBox {
            val safeR = rows.coerceAtLeast(1)
            val safeC = cols.coerceAtLeast(1)
            val cells = ArrayList<StorageCell>(safeR * safeC)
            var num = 1
            // Column-major order: top-to-bottom within each column, then left-to-right across columns
            for (c in 0 until safeC) {
                for (r in 0 until safeR) {
                    val label = if (numericLabels) num.toString() else defaultCellLabel(r, c)
                    cells.add(StorageCell(label = label, row = r, col = c))
                    num++
                }
            }
            return StorageBox(
                name = name.trim().ifEmpty { "收纳盒" },
                boxCode = boxCode.trim().ifEmpty { "BOX01" },
                gridRows = safeR,
                gridCols = safeC,
                cells = cells,
                codeRotationDeg = boxTemplate.codeRotationDeg,
                useNumericLabels = numericLabels,
                boxTemplate = boxTemplate,
                materialTemplate = materialTemplate
            )
        }

        fun createDefaultStarterBox(): StorageBox {
            val base = createGrid(
                name = "常用贴片元件盒 1",
                boxCode = "BOX01",
                rows = 3,
                cols = 4,
                numericLabels = true
            )
            // Merge bottom-left two cells to demonstrate big & small cell support out of the box
            val c1 = base.cells.firstOrNull { it.row == 2 && it.col == 0 }
            val withBig = if (c1 != null) base.mergeRight(c1.id) else base
            val a1 = withBig.cells.firstOrNull { it.row == 0 && it.col == 0 }
            return if (a1 != null) {
                withBig.addOrUpdateMaterial(a1.id, pm = "0603WAF1002T5E", pc = "C25804", note = "10K 1% 电阻")
            } else withBig
        }
    }
}

data class LcscMaterialSlot(
    val pm: String,
    val pc: String = "",
    val boxId: String,
    val boxCode: String,
    val boxName: String,
    val cellId: String,
    val slotLabel: String
) {
    fun qrPayload(): String = LcscQrCodec.encodeMaterialQr(pm, boxCode, slotLabel)
}

/**
 * Dynamic multi-slot "立创物料" print sheet driven automatically by the selected box's `MaterialLabelTemplate`!
 * Supports any paper dimensions (widthMm x heightMm) and any split layout (1x1, 2x1, 2x2, 3x2, etc.).
 */
data class LcscQuadSheet(
    val template: MaterialLabelTemplate = MaterialLabelTemplate.DEFAULT,
    val slots: List<LcscMaterialSlot?> = List(template.slotCount) { null },
    val showCutLines: Boolean = template.showCutLines,
    val rotatePmText: Boolean = template.rotatePmText
) {
    val slotCount: Int get() = template.slotCount
    val filledCount: Int get() = slots.take(slotCount).count { it != null }

    fun normalizedSlots(): List<LcscMaterialSlot?> {
        val count = slotCount
        return List(count) { idx -> slots.getOrNull(idx) }
    }

    fun applyTemplate(newTemplate: MaterialLabelTemplate): LcscQuadSheet {
        val nextCount = newTemplate.slotCount
        val resized = List(nextCount) { idx -> slots.getOrNull(idx) }
        return copy(
            template = newTemplate,
            slots = resized,
            showCutLines = newTemplate.showCutLines,
            rotatePmText = newTemplate.rotatePmText
        )
    }

    fun withSlot(index: Int, slot: LcscMaterialSlot?): LcscQuadSheet {
        val count = slotCount
        if (index !in 0 until count) return this
        val next = normalizedSlots().toMutableList()
        next[index] = slot
        return copy(slots = next)
    }

    fun clearAll(): LcscQuadSheet = copy(slots = List(slotCount) { null })

    fun toLabelDocument(): LabelDocument {
        val w = template.widthMm.coerceIn(15f, 100f)
        val h = template.heightMm.coerceIn(12f, 50f)
        val cols = template.safeCols
        val rows = template.safeRows
        val cellW = w / cols
        val cellH = h / rows
        val elements = ArrayList<LabelElement>()

        // Optional dashed cut lines splitting w x h into cols x rows sub-cells
        if (showCutLines && (cols > 1 || rows > 1)) {
            for (r in 1 until rows) {
                val y = cellH * r
                elements.add(
                    ShapeElement(
                        id = "lcsc_cut_h_$r",
                        xMm = 0f,
                        yMm = y - 0.5f,
                        wMm = w,
                        hMm = 1f,
                        kind = ShapeKind.DASHED_LINE,
                        strokeWidthMm = 0.2f
                    )
                )
            }
            for (c in 1 until cols) {
                val x = cellW * c
                elements.add(
                    ShapeElement(
                        id = "lcsc_cut_v_$c",
                        xMm = x - h / 2f,
                        yMm = h / 2f - 0.5f,
                        wMm = h,
                        hMm = 1f,
                        rotationDeg = 90,
                        kind = ShapeKind.DASHED_LINE,
                        strokeWidthMm = 0.2f
                    )
                )
            }
        }

        val activeSlots = normalizedSlots()
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val idx = r * cols + c
                val slot = activeSlots[idx] ?: continue
                val ox = c * cellW
                val oy = r * cellH

                val isLandscapeCell = cellW >= cellH
                if (isLandscapeCell) {
                    val qrSize = template.qrSizeMm.coerceIn(6f, minOf(cellH - 0.3f, cellW - 3.6f))
                    val qrY = ((cellH - qrSize) / 2f).coerceAtLeast(0f)
                    val textRot = if (rotatePmText) 90 else 0

                    elements.add(
                        QrCodeElement(
                            id = "lcsc_qr_$idx",
                            xMm = ox,
                            yMm = oy + qrY,
                            wMm = qrSize,
                            hMm = qrSize,
                            content = slot.qrPayload(),
                            eccLevel = if (template.showSlotInQrCenter) QrEccLevel.H else QrEccLevel.M,
                            centerLabel = if (template.showSlotInQrCenter) slot.slotLabel else "",
                            centerLabelRotationDeg = textRot
                        )
                    )

                    val gutter = 0.6f
                    val stripLeft = ox + qrSize + gutter
                    val stripW = (cellW - qrSize - gutter - 0.3f).coerceAtLeast(3.2f)
                    val stripH = (cellH - 1.2f).coerceAtLeast(5f)
                    val fontSize = autoFitFontPt(slot.pm, rotated = rotatePmText, stripW = stripW, stripH = stripH)

                    if (rotatePmText) {
                        val centerX = stripLeft + stripW / 2f
                        val centerY = oy + cellH / 2f
                        elements.add(
                            TextElement(
                                id = "lcsc_pm_$idx",
                                xMm = centerX - stripH / 2f,
                                yMm = centerY - stripW / 2f,
                                wMm = stripH,
                                hMm = stripW,
                                rotationDeg = 90,
                                text = slot.pm,
                                fontSizePt = fontSize,
                                bold = true,
                                align = TextAlignMode.CENTER
                            )
                        )
                    } else {
                        elements.add(
                            TextElement(
                                id = "lcsc_pm_$idx",
                                xMm = stripLeft,
                                yMm = oy + 0.6f,
                                wMm = stripW,
                                hMm = stripH,
                                rotationDeg = 0,
                                text = slot.pm,
                                fontSizePt = fontSize,
                                bold = true,
                                align = TextAlignMode.CENTER
                            )
                        )
                    }
                } else {
                    // Portrait sub-cell (e.g. 25x30mm or 20x30mm): QR centered at top, horizontal wrapped PM below
                    val qrSize = template.qrSizeMm.coerceIn(6f, minOf(cellW - 0.4f, cellH - 4.5f))
                    val qrX = ox + ((cellW - qrSize) / 2f).coerceAtLeast(0f)
                    elements.add(
                        QrCodeElement(
                            id = "lcsc_qr_$idx",
                            xMm = qrX,
                            yMm = oy + 0.3f,
                            wMm = qrSize,
                            hMm = qrSize,
                            content = slot.qrPayload(),
                            eccLevel = if (template.showSlotInQrCenter) QrEccLevel.H else QrEccLevel.M,
                            centerLabel = if (template.showSlotInQrCenter) slot.slotLabel else "",
                            centerLabelRotationDeg = 0
                        )
                    )
                    val bottomH = (cellH - qrSize - 1.0f).coerceAtLeast(3.5f)
                    val bottomW = (cellW - 1.2f).coerceAtLeast(6f)
                    val fontSize = autoFitFontPt(slot.pm, rotated = false, stripW = bottomW, stripH = bottomH)
                    elements.add(
                        TextElement(
                            id = "lcsc_pm_$idx",
                            xMm = ox + 0.6f,
                            yMm = oy + qrSize + 0.7f,
                            wMm = bottomW,
                            hMm = bottomH,
                            rotationDeg = 0,
                            text = slot.pm,
                            fontSizePt = fontSize,
                            bold = true,
                            align = TextAlignMode.CENTER
                        )
                    )
                }
            }
        }

        return LabelDocument(
            id = "lcsc_quad_active",
            name = "立创物料 · ${template.summaryLabel()}",
            widthMm = w,
            heightMm = h,
            dpi = 300,
            category = "立创物料",
            elements = elements
        )
    }

    private fun autoFitFontPt(pm: String, rotated: Boolean, stripW: Float, stripH: Float): Float {
        val len = pm.length
        val scale = (minOf(stripW, stripH) / 4.4f).coerceIn(0.85f, 1.5f)
        val base = if (rotated) {
            when {
                len <= 10 -> 5.8f
                len <= 18 -> 5.0f
                len <= 28 -> 4.4f
                else -> 3.9f
            }
        } else {
            when {
                len <= 10 -> 5.5f
                len <= 18 -> 4.7f
                else -> 4.0f
            }
        }
        return (base * scale).coerceIn(3.6f, 10.5f)
    }
}

class StorageBoxRepository(context: Context) {

    private val file = File(context.filesDir, "storage_boxes_v1.json")

    fun loadBoxes(): List<StorageBox> {
        if (!file.exists()) {
            val initial = listOf(StorageBox.createDefaultStarterBox())
            saveBoxes(initial)
            return initial
        }
        return runCatching {
            val arr = JSONArray(file.readText())
            val loaded = (0 until arr.length()).map { boxFromJson(arr.getJSONObject(it)) }
            val migrated = loaded.map { it.migrateLegacyRowMajorNumericIfNeeded() }
            if (migrated != loaded) {
                saveBoxes(migrated)
            }
            migrated
        }.getOrElse { listOf(StorageBox.createDefaultStarterBox()) }
    }

    fun saveBoxes(boxes: List<StorageBox>) {
        val arr = JSONArray()
        boxes.forEach { arr.put(boxToJson(it)) }
        file.writeText(arr.toString())
    }

    private fun boxToJson(box: StorageBox): JSONObject {
        val cellsArr = JSONArray()
        box.cells.forEach { cell ->
            val itemsArr = JSONArray()
            cell.items.forEach { item ->
                itemsArr.put(
                    JSONObject().apply {
                        put("id", item.id)
                        put("pm", item.pm)
                        put("pc", item.pc)
                        put("note", item.note)
                        put("updatedAt", item.updatedAt)
                    }
                )
            }
            cellsArr.put(
                JSONObject().apply {
                    put("id", cell.id)
                    put("label", cell.label)
                    put("row", cell.row)
                    put("col", cell.col)
                    put("rowSpan", cell.rowSpan)
                    put("colSpan", cell.colSpan)
                    put("items", itemsArr)
                    if (cell.archivedItems.isNotEmpty()) {
                        val archArr = JSONArray()
                        cell.archivedItems.forEach { item ->
                            archArr.put(
                                JSONObject().apply {
                                    put("id", item.id)
                                    put("pm", item.pm)
                                    put("pc", item.pc)
                                    put("note", item.note)
                                    put("updatedAt", item.updatedAt)
                                }
                            )
                        }
                        put("archivedItems", archArr)
                    }
                }
            )
        }
        return JSONObject().apply {
            put("id", box.id)
            put("name", box.name)
            put("boxCode", box.boxCode)
            put("gridRows", box.gridRows)
            put("gridCols", box.gridCols)
            put("codeRotationDeg", box.boxTemplate.codeRotationDeg)
            put("useNumericLabels", box.useNumericLabels)
            put("boxTemplate", JSONObject().apply {
                put("widthMm", box.boxTemplate.widthMm.toDouble())
                put("heightMm", box.boxTemplate.heightMm.toDouble())
                put("qrSizeMm", box.boxTemplate.qrSizeMm.toDouble())
                put("codeRotationDeg", box.boxTemplate.codeRotationDeg)
            })
            put("materialTemplate", JSONObject().apply {
                put("widthMm", box.materialTemplate.widthMm.toDouble())
                put("heightMm", box.materialTemplate.heightMm.toDouble())
                put("splitCols", box.materialTemplate.splitCols)
                put("splitRows", box.materialTemplate.splitRows)
                put("qrSizeMm", box.materialTemplate.qrSizeMm.toDouble())
                put("showSlotInQrCenter", box.materialTemplate.showSlotInQrCenter)
                put("showCutLines", box.materialTemplate.showCutLines)
                put("rotatePmText", box.materialTemplate.rotatePmText)
            })
            put("updatedAt", box.updatedAt)
            put("cells", cellsArr)
        }
    }

    private fun boxFromJson(obj: JSONObject): StorageBox {
        val cellsArr = obj.optJSONArray("cells") ?: JSONArray()
        val cells = (0 until cellsArr.length()).map { cIdx ->
            val cObj = cellsArr.getJSONObject(cIdx)
            val itemsArr = cObj.optJSONArray("items") ?: JSONArray()
            val items = (0 until itemsArr.length()).map { iIdx ->
                val iObj = itemsArr.getJSONObject(iIdx)
                StoredMaterial(
                    id = iObj.optString("id", UUID.randomUUID().toString()),
                    pm = iObj.optString("pm"),
                    pc = iObj.optString("pc"),
                    note = iObj.optString("note"),
                    updatedAt = iObj.optLong("updatedAt", System.currentTimeMillis())
                )
            }
            val archArr = cObj.optJSONArray("archivedItems") ?: JSONArray()
            val archived = (0 until archArr.length()).map { iIdx ->
                val iObj = archArr.getJSONObject(iIdx)
                StoredMaterial(
                    id = iObj.optString("id", UUID.randomUUID().toString()),
                    pm = iObj.optString("pm"),
                    pc = iObj.optString("pc"),
                    note = iObj.optString("note"),
                    updatedAt = iObj.optLong("updatedAt", System.currentTimeMillis())
                )
            }
            StorageCell(
                id = cObj.optString("id", UUID.randomUUID().toString()),
                label = cObj.optString("label", "A1"),
                row = cObj.optInt("row", 0),
                col = cObj.optInt("col", 0),
                rowSpan = cObj.optInt("rowSpan", 1).coerceAtLeast(1),
                colSpan = cObj.optInt("colSpan", 1).coerceAtLeast(1),
                items = items,
                archivedItems = archived
            )
        }
        val inferredNumeric = cells.isNotEmpty() && cells.all { it.label.toIntOrNull() != null }
        val legacyRot = obj.optInt("codeRotationDeg", 0)
        val btObj = obj.optJSONObject("boxTemplate")
        val boxTpl = if (btObj != null) {
            BoxLabelTemplate(
                widthMm = btObj.optDouble("widthMm", 40.0).toFloat(),
                heightMm = btObj.optDouble("heightMm", 30.0).toFloat(),
                qrSizeMm = btObj.optDouble("qrSizeMm", 30.0).toFloat(),
                codeRotationDeg = btObj.optInt("codeRotationDeg", legacyRot)
            )
        } else {
            BoxLabelTemplate.DEFAULT.copy(codeRotationDeg = legacyRot)
        }
        val mtObj = obj.optJSONObject("materialTemplate")
        val matTpl = if (mtObj != null) {
            MaterialLabelTemplate(
                widthMm = mtObj.optDouble("widthMm", 40.0).toFloat(),
                heightMm = mtObj.optDouble("heightMm", 30.0).toFloat(),
                splitCols = mtObj.optInt("splitCols", 2).coerceIn(1, 4),
                splitRows = mtObj.optInt("splitRows", 2).coerceIn(1, 4),
                qrSizeMm = mtObj.optDouble("qrSizeMm", 14.6).toFloat(),
                showSlotInQrCenter = mtObj.optBoolean("showSlotInQrCenter", true),
                showCutLines = mtObj.optBoolean("showCutLines", true),
                rotatePmText = mtObj.optBoolean("rotatePmText", true)
            )
        } else {
            MaterialLabelTemplate.DEFAULT
        }
        return StorageBox(
            id = obj.optString("id", UUID.randomUUID().toString()),
            name = obj.optString("name", "收纳盒"),
            boxCode = obj.optString("boxCode", "BOX01"),
            gridRows = obj.optInt("gridRows", 3).coerceAtLeast(1),
            gridCols = obj.optInt("gridCols", 4).coerceAtLeast(1),
            cells = cells,
            codeRotationDeg = boxTpl.codeRotationDeg,
            useNumericLabels = obj.optBoolean("useNumericLabels", inferredNumeric),
            boxTemplate = boxTpl,
            materialTemplate = matTpl,
            updatedAt = obj.optLong("updatedAt", System.currentTimeMillis())
        )
    }
}
