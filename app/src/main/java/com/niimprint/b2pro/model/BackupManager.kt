package com.niimprint.b2pro.model

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.niimprint.b2pro.protocol.DitherMode
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class BackupSelection(
    val includeBoxes: Boolean = true,
    val includeTemplates: Boolean = true,
    val includePcbs: Boolean = true,
    val includeRecycleBin: Boolean = true,
    val includeJlcSession: Boolean = true
) {
    val hasAnySelected: Boolean
        get() = includeBoxes || includeTemplates || includePcbs || includeRecycleBin || includeJlcSession
}

data class AppBackupBundle(
    val schemaVersion: Int = 3,
    val exportedAt: Long = System.currentTimeMillis(),
    val boxes: List<StorageBox> = emptyList(),
    val userTemplates: List<LabelDocument> = emptyList(),
    val pcbBoards: List<PcbBoard> = emptyList(),
    val recycleBin: RecycleBinState = RecycleBinState(),
    val jlcCookie: String? = null,
    val jlcUserName: String? = null
) {
    val totalMaterialsCount: Int get() = boxes.sumOf { it.totalMaterialsCount }
    val recycleBinCount: Int get() = recycleBin.totalCount
    val hasJlcSession: Boolean get() = !jlcCookie.isNullOrBlank()
}

enum class ImportStrategy {
    MERGE,
    REPLACE
}

object BackupManager {

    private const val SCHEMA_VERSION = 3

    fun suggestedFileName(): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.getDefault()).format(Date())
        return "轻印Pro物料备份_$stamp.json"
    }

    fun serializeBundle(bundle: AppBackupBundle): String {
        val root = JSONObject().apply {
            put("app", "QingYinPro")
            put("schemaVersion", bundle.schemaVersion)
            put("exportedAt", bundle.exportedAt)
            put("boxes", JSONArray().apply { bundle.boxes.forEach { put(boxToJson(it)) } })
            put("userTemplates", JSONArray().apply { bundle.userTemplates.forEach { put(docToJson(it)) } })
            if (bundle.pcbBoards.isNotEmpty()) {
                put("pcbBoards", JSONArray().apply {
                    bundle.pcbBoards.forEach { board ->
                        put(JSONObject(PcbProjectRepository.serializeBoard(board)))
                    }
                })
            }
            if (bundle.recycleBin.totalCount > 0) {
                put("recycleBin", recycleBinToJson(bundle.recycleBin))
            }
            if (!bundle.jlcCookie.isNullOrBlank()) {
                put("jlcSession", JSONObject().apply {
                    put("cookie", bundle.jlcCookie)
                    put("userName", bundle.jlcUserName.orEmpty())
                })
            }
        }
        return root.toString(2)
    }

    fun parseBundle(rawJson: String): AppBackupBundle {
        val trimmed = rawJson.trim().removePrefix("\uFEFF")
        if (trimmed.isEmpty()) throw IllegalArgumentException("备份文件内容为空")
        val root = JSONObject(trimmed)
        if (!root.has("boxes") && !root.has("userTemplates") && !root.has("pcbBoards") &&
            !root.has("recycleBin") && !root.has("jlcSession")
        ) {
            throw IllegalArgumentException("不是有效的轻印 Pro 备份文件")
        }
        val boxesArr = root.optJSONArray("boxes") ?: JSONArray()
        val boxes = (0 until boxesArr.length()).map { boxFromJson(boxesArr.getJSONObject(it)) }

        val tplArr = root.optJSONArray("userTemplates") ?: JSONArray()
        val templates = (0 until tplArr.length()).map { docFromJson(tplArr.getJSONObject(it)) }

        val pcbArr = root.optJSONArray("pcbBoards") ?: JSONArray()
        val pcbs = (0 until pcbArr.length()).mapNotNull { i ->
            runCatching { PcbProjectRepository.deserializeBoard(pcbArr.getJSONObject(i).toString()) }.getOrNull()
        }

        val recycleBin = root.optJSONObject("recycleBin")
            ?.let { runCatching { recycleBinFromJson(it) }.getOrNull() }
            ?: RecycleBinState()

        val jlcObj = root.optJSONObject("jlcSession")
        val jlcCookie = jlcObj?.optString("cookie")?.takeIf { it.isNotBlank() }
        val jlcUserName = jlcObj?.optString("userName")?.takeIf { it.isNotBlank() }

        return AppBackupBundle(
            schemaVersion = root.optInt("schemaVersion", SCHEMA_VERSION),
            exportedAt = root.optLong("exportedAt", System.currentTimeMillis()),
            boxes = boxes,
            userTemplates = templates,
            pcbBoards = pcbs,
            recycleBin = recycleBin,
            jlcCookie = jlcCookie,
            jlcUserName = jlcUserName
        )
    }

    /**
     * Merges incoming PCB boards into existing boards by `id` (or exact title fallback),
     * unioning `solderedIds` so soldering progress on both devices is preserved!
     */
    fun mergePcbBoards(existing: List<PcbBoard>, incoming: List<PcbBoard>): List<PcbBoard> {
        val result = existing.toMutableList()
        for (inBoard in incoming) {
            val matchIdx = result.indexOfFirst {
                it.id == inBoard.id || it.title.equals(inBoard.title, ignoreCase = true)
            }
            if (matchIdx < 0) {
                result.add(0, inBoard)
            } else {
                val cur = result[matchIdx]
                result[matchIdx] = inBoard.copy(
                    id = cur.id,
                    solderedIds = cur.solderedIds + inBoard.solderedIds
                )
            }
        }
        return result.sortedByDescending { it.importedAt }
    }

    /**
     * Merges incoming boxes into existing boxes by `boxCode` (case-insensitive).
     * Existing boxes with the same code keep their layout while absorbing new materials from matching cell labels;
     * new boxes are appended intact.
     */
    fun mergeBoxes(existing: List<StorageBox>, incoming: List<StorageBox>): List<StorageBox> {
        val result = existing.toMutableList()
        for (inBox in incoming) {
            val matchIdx = result.indexOfFirst { it.boxCode.equals(inBox.boxCode, ignoreCase = true) }
            if (matchIdx < 0) {
                result.add(inBox)
            } else {
                var merged = result[matchIdx]
                for (inCell in inBox.cells) {
                    val targetCell = merged.findCellByLabel(inCell.label)
                    if (targetCell != null) {
                        for (item in inCell.items) {
                            merged = merged.addOrUpdateMaterial(targetCell.id, item.pm, item.pc, item.note)
                        }
                        if (inCell.archivedItems.isNotEmpty()) {
                            merged = merged.copy(
                                cells = merged.cells.map { cell ->
                                    if (cell.id != targetCell.id || cell.items.isNotEmpty()) cell
                                    else {
                                        val existingPms = cell.archivedItems.map { it.pm.uppercase() }.toSet()
                                        val extraArch = inCell.archivedItems.filter { it.pm.uppercase() !in existingPms }
                                        if (extraArch.isEmpty()) cell else cell.copy(archivedItems = cell.archivedItems + extraArch)
                                    }
                                }
                            )
                        }
                    }
                }
                result[matchIdx] = merged
            }
        }
        return result
    }

    fun mergeTemplates(existing: List<LabelDocument>, incoming: List<LabelDocument>): List<LabelDocument> {
        val map = LinkedHashMap<String, LabelDocument>()
        existing.forEach { map[it.id] = it }
        incoming.forEach { map[it.id] = it }
        return map.values.toList()
    }

    /**
     * Merges recycle bin entries by their record `id`, keeping every distinct deleted item.
     */
    fun mergeRecycleBin(existing: RecycleBinState, incoming: RecycleBinState): RecycleBinState {
        fun <T> unionById(first: List<T>, second: List<T>, idOf: (T) -> String): List<T> {
            val map = LinkedHashMap<String, T>()
            first.forEach { map[idOf(it)] = it }
            second.forEach { map.putIfAbsent(idOf(it), it) }
            return map.values.toList()
        }
        return RecycleBinState(
            deletedBoxes = unionById(existing.deletedBoxes, incoming.deletedBoxes) { it.id }
                .sortedByDescending { it.deletedAt },
            deletedMaterials = unionById(existing.deletedMaterials, incoming.deletedMaterials) { it.id }
                .sortedByDescending { it.deletedAt },
            deletedPcbs = unionById(existing.deletedPcbs, incoming.deletedPcbs) { it.id }
                .sortedByDescending { it.deletedAt }
        )
    }

    /**
     * Writes backup JSON to cache/exports/ and launches Android system share sheet (WeChat, QQ, Files, etc.).
     */
    fun exportAndShareFile(context: Context, bundle: AppBackupBundle): File {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        // Clean old export files to keep cache tidy
        dir.listFiles()?.forEach { old ->
            if (System.currentTimeMillis() - old.lastModified() > 24 * 3600_000L) {
                old.delete()
            }
        }
        val file = File(dir, suggestedFileName())
        file.writeText(serializeBundle(bundle), Charsets.UTF_8)

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "轻印 Pro 物料数据备份")
            putExtra(Intent.EXTRA_TEXT, "轻印 Pro 物料盒备份（${bundle.boxes.size} 个盒子，${bundle.totalMaterialsCount} 种物料）")
            clipData = ClipData.newUri(context.contentResolver, file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, "分享备份文件到微信 / QQ / 其他应用")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
        return file
    }

    fun writeBackupToUri(context: Context, uri: Uri, bundle: AppBackupBundle) {
        val text = serializeBundle(bundle)
        context.contentResolver.openOutputStream(uri)?.use { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
            out.flush()
        } ?: throw IllegalStateException("无法写入目标文件")
    }

    fun readBackupFromUri(context: Context, uri: Uri): AppBackupBundle {
        val text = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
            it.readText()
        } ?: throw IllegalStateException("无法读取所选文件")
        return parseBundle(text)
    }

    // ==================== JSON Helpers ====================

    fun recycleBinToJson(state: RecycleBinState): JSONObject {
        val boxesArr = JSONArray()
        state.deletedBoxes.forEach { entry ->
            boxesArr.put(
                JSONObject().apply {
                    put("id", entry.id)
                    put("deletedAt", entry.deletedAt)
                    put("box", boxToJson(entry.box))
                }
            )
        }

        val matsArr = JSONArray()
        state.deletedMaterials.forEach { entry ->
            matsArr.put(
                JSONObject().apply {
                    put("id", entry.id)
                    put("deletedAt", entry.deletedAt)
                    put("sourceBoxId", entry.sourceBoxId)
                    put("sourceBoxName", entry.sourceBoxName)
                    put("sourceBoxCode", entry.sourceBoxCode)
                    put("sourceCellId", entry.sourceCellId)
                    put("sourceCellLabel", entry.sourceCellLabel)
                    put("material", JSONObject().apply {
                        put("id", entry.material.id)
                        put("pm", entry.material.pm)
                        put("pc", entry.material.pc)
                        put("note", entry.material.note)
                        put("updatedAt", entry.material.updatedAt)
                    })
                }
            )
        }

        val pcbsArr = JSONArray()
        state.deletedPcbs.forEach { entry ->
            pcbsArr.put(
                JSONObject().apply {
                    put("id", entry.id)
                    put("deletedAt", entry.deletedAt)
                    put("board", JSONObject(PcbProjectRepository.serializeBoard(entry.board)))
                }
            )
        }

        return JSONObject().apply {
            put("deletedBoxes", boxesArr)
            put("deletedMaterials", matsArr)
            put("deletedPcbs", pcbsArr)
        }
    }

    fun recycleBinFromJson(obj: JSONObject): RecycleBinState {
        val boxesArr = obj.optJSONArray("deletedBoxes") ?: JSONArray()
        val deletedBoxes = (0 until boxesArr.length()).mapNotNull { i ->
            runCatching {
                val o = boxesArr.getJSONObject(i)
                DeletedBoxEntry(
                    id = o.optString("id", UUID.randomUUID().toString()),
                    box = boxFromJson(o.getJSONObject("box")),
                    deletedAt = o.optLong("deletedAt", System.currentTimeMillis())
                )
            }.getOrNull()
        }

        val matsArr = obj.optJSONArray("deletedMaterials") ?: JSONArray()
        val deletedMaterials = (0 until matsArr.length()).mapNotNull { i ->
            runCatching {
                val o = matsArr.getJSONObject(i)
                val mObj = o.getJSONObject("material")
                DeletedMaterialEntry(
                    id = o.optString("id", UUID.randomUUID().toString()),
                    material = StoredMaterial(
                        id = mObj.optString("id", UUID.randomUUID().toString()),
                        pm = mObj.optString("pm"),
                        pc = mObj.optString("pc"),
                        note = mObj.optString("note"),
                        updatedAt = mObj.optLong("updatedAt", System.currentTimeMillis())
                    ),
                    sourceBoxId = o.optString("sourceBoxId"),
                    sourceBoxName = o.optString("sourceBoxName"),
                    sourceBoxCode = o.optString("sourceBoxCode"),
                    sourceCellId = o.optString("sourceCellId"),
                    sourceCellLabel = o.optString("sourceCellLabel"),
                    deletedAt = o.optLong("deletedAt", System.currentTimeMillis())
                )
            }.getOrNull()
        }

        val pcbsArr = obj.optJSONArray("deletedPcbs") ?: JSONArray()
        val deletedPcbs = (0 until pcbsArr.length()).mapNotNull { i ->
            runCatching {
                val o = pcbsArr.getJSONObject(i)
                DeletedPcbEntry(
                    id = o.optString("id", UUID.randomUUID().toString()),
                    board = PcbProjectRepository.deserializeBoard(o.getJSONObject("board").toString()),
                    deletedAt = o.optLong("deletedAt", System.currentTimeMillis())
                )
            }.getOrNull()
        }

        return RecycleBinState(
            deletedBoxes = deletedBoxes.sortedByDescending { it.deletedAt },
            deletedMaterials = deletedMaterials.sortedByDescending { it.deletedAt },
            deletedPcbs = deletedPcbs.sortedByDescending { it.deletedAt }
        )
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

    private fun docToJson(doc: LabelDocument): JSONObject {
        val els = JSONArray()
        doc.elements.forEach { el ->
            els.put(
                JSONObject().apply {
                    put("id", el.id)
                    put("xMm", el.xMm.toDouble())
                    put("yMm", el.yMm.toDouble())
                    put("wMm", el.wMm.toDouble())
                    put("hMm", el.hMm.toDouble())
                    put("rotationDeg", el.rotationDeg)
                    when (el) {
                        is TextElement -> {
                            put("type", "text")
                            put("text", el.text)
                            put("fontSizePt", el.fontSizePt.toDouble())
                            put("bold", el.bold)
                            put("italic", el.italic)
                            put("underline", el.underline)
                            put("inverted", el.inverted)
                            put("align", el.align.name)
                        }
                        is QrCodeElement -> {
                            put("type", "qr")
                            put("content", el.content)
                            put("eccLevel", el.eccLevel.name)
                            put("centerLabel", el.centerLabel)
                            put("centerLabelRotationDeg", el.centerLabelRotationDeg)
                        }
                        is BarcodeElement -> {
                            put("type", "barcode")
                            put("content", el.content)
                            put("format", el.format.name)
                            put("showText", el.showText)
                        }
                        is ImageElement -> {
                            put("type", "image")
                            put("imageBase64", el.imageBase64)
                            put("ditherMode", el.ditherMode.name)
                            put("threshold", el.threshold)
                        }
                        is ShapeElement -> {
                            put("type", "shape")
                            put("kind", el.kind.name)
                            put("strokeWidthMm", el.strokeWidthMm.toDouble())
                            put("filled", el.filled)
                        }
                        is IconElement -> {
                            put("type", "icon")
                            put("icon", el.icon.key)
                        }
                        is TableElement -> {
                            put("type", "table")
                            put("rows", el.rows)
                            put("cols", el.cols)
                            put("cells", JSONArray(el.cells))
                            put("headerBold", el.headerBold)
                            put("fontSizePt", el.fontSizePt.toDouble())
                            put("borderWidthMm", el.borderWidthMm.toDouble())
                        }
                    }
                }
            )
        }
        return JSONObject().apply {
            put("id", doc.id)
            put("name", doc.name)
            put("widthMm", doc.widthMm.toDouble())
            put("heightMm", doc.heightMm.toDouble())
            put("dpi", doc.dpi)
            put("category", doc.category)
            put("updatedAt", doc.updatedAt)
            put("elements", els)
        }
    }

    private fun docFromJson(obj: JSONObject): LabelDocument {
        val arr = obj.optJSONArray("elements") ?: JSONArray()
        val elements = (0 until arr.length()).mapNotNull { idx ->
            val o = arr.getJSONObject(idx)
            val id = o.optString("id", UUID.randomUUID().toString())
            val x = o.optDouble("xMm").toFloat()
            val y = o.optDouble("yMm").toFloat()
            val w = o.optDouble("wMm").toFloat()
            val h = o.optDouble("hMm").toFloat()
            val rot = o.optInt("rotationDeg", 0)
            when (o.optString("type")) {
                "text" -> TextElement(
                    id = id, xMm = x, yMm = y, wMm = w, hMm = h, rotationDeg = rot,
                    text = o.optString("text"),
                    fontSizePt = o.optDouble("fontSizePt", 11.0).toFloat(),
                    bold = o.optBoolean("bold", false),
                    italic = o.optBoolean("italic", false),
                    underline = o.optBoolean("underline", false),
                    inverted = o.optBoolean("inverted", false),
                    align = runCatching { TextAlignMode.valueOf(o.optString("align")) }.getOrDefault(TextAlignMode.LEFT)
                )
                "qr" -> QrCodeElement(
                    id = id, xMm = x, yMm = y, wMm = w, hMm = h, rotationDeg = rot,
                    content = o.optString("content"),
                    eccLevel = runCatching { QrEccLevel.valueOf(o.optString("eccLevel")) }.getOrDefault(QrEccLevel.M),
                    centerLabel = o.optString("centerLabel", ""),
                    centerLabelRotationDeg = o.optInt("centerLabelRotationDeg", 0)
                )
                "barcode" -> BarcodeElement(
                    id = id, xMm = x, yMm = y, wMm = w, hMm = h, rotationDeg = rot,
                    content = o.optString("content"),
                    format = runCatching { BarcodeFormat.valueOf(o.optString("format")) }.getOrDefault(BarcodeFormat.CODE_128),
                    showText = o.optBoolean("showText", true)
                )
                "image" -> ImageElement(
                    id = id, xMm = x, yMm = y, wMm = w, hMm = h, rotationDeg = rot,
                    imageBase64 = o.optString("imageBase64"),
                    ditherMode = runCatching { DitherMode.valueOf(o.optString("ditherMode")) }.getOrDefault(DitherMode.FLOYD_STEINBERG),
                    threshold = o.optInt("threshold", 148)
                )
                "shape" -> ShapeElement(
                    id = id, xMm = x, yMm = y, wMm = w, hMm = h, rotationDeg = rot,
                    kind = runCatching { ShapeKind.valueOf(o.optString("kind")) }.getOrDefault(ShapeKind.ROUND_RECT),
                    strokeWidthMm = o.optDouble("strokeWidthMm", 0.4).toFloat(),
                    filled = o.optBoolean("filled", false)
                )
                "icon" -> IconElement(
                    id = id, xMm = x, yMm = y, wMm = w, hMm = h, rotationDeg = rot,
                    icon = LabelIconKind.fromKey(o.optString("icon"))
                )
                "table" -> {
                    val cArr = o.optJSONArray("cells") ?: JSONArray()
                    val cells = (0 until cArr.length()).map { cArr.optString(it) }
                    TableElement(
                        id = id, xMm = x, yMm = y, wMm = w, hMm = h, rotationDeg = rot,
                        rows = o.optInt("rows", 2),
                        cols = o.optInt("cols", 2),
                        cells = cells,
                        headerBold = o.optBoolean("headerBold", true),
                        fontSizePt = o.optDouble("fontSizePt", 8.0).toFloat(),
                        borderWidthMm = o.optDouble("borderWidthMm", 0.28).toFloat()
                    )
                }
                else -> null
            }
        }
        return LabelDocument(
            id = obj.optString("id", UUID.randomUUID().toString()),
            name = obj.optString("name", "未命名标签"),
            widthMm = obj.optDouble("widthMm", 40.0).toFloat(),
            heightMm = obj.optDouble("heightMm", 30.0).toFloat(),
            dpi = obj.optInt("dpi", 300),
            category = obj.optString("category", "自定义"),
            updatedAt = obj.optLong("updatedAt", System.currentTimeMillis()),
            elements = elements
        )
    }
}
