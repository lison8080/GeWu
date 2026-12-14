package com.niimprint.b2pro.model

import android.content.Context
import java.io.File
import java.util.UUID
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

const val MIL_TO_MM = 0.0254f

data class PcbPoint(
    val x: Float,
    val y: Float
)

enum class PcbPadShape {
    RECT, OVAL, ROUND, POLY
}

data class PcbPad(
    val num: String,
    val layerId: Int, // 1=Top, 2=Bottom, 12=Multi-Layer
    val xMil: Float,
    val yMil: Float,
    val widthMil: Float,
    val heightMil: Float,
    val angleDeg: Float = 0f,
    val shape: PcbPadShape = PcbPadShape.RECT,
    val cornerRadiusMil: Float = 0f,
    val holeDiaMil: Float = 0f
)

data class PcbPolyline(
    val layerId: Int,
    val widthMil: Float,
    val points: List<PcbPoint>,
    val filled: Boolean = false
)

data class PcbFootprint(
    val uuid: String,
    val title: String,
    val pads: List<PcbPad> = emptyList(),
    val polylines: List<PcbPolyline> = emptyList()
)

data class PcbTrace(
    val layerId: Int,
    val netName: String,
    val x1Mil: Float,
    val y1Mil: Float,
    val x2Mil: Float,
    val y2Mil: Float,
    val widthMil: Float
)

data class PcbVia(
    val netName: String,
    val xMil: Float,
    val yMil: Float,
    val holeDiaMil: Float,
    val viaDiaMil: Float
)

data class PcbSilkText(
    val layerId: Int,
    val xMil: Float,
    val yMil: Float,
    val text: String,
    val fontSizeMil: Float,
    val angleDeg: Float = 0f
)

data class PcbComponent(
    val id: String,
    val designator: String,
    val layerId: Int, // 1=Top, 2=Bottom
    val xMil: Float,
    val yMil: Float,
    val angleDeg: Float,
    val footprintUuid: String,
    val footprintName: String,
    val deviceUuid: String,
    val pm: String,
    val lcscCode: String,
    val description: String,
    val valueText: String = "",
    val designatorXMil: Float? = null,
    val designatorYMil: Float? = null
) {
    val isTopLayer: Boolean get() = layerId != 2

    /** Grouping key for BOM table & same-part highlighting on PCB canvas */
    val bomGroupKey: String
        get() {
            val cleanPm = pm.trim().uppercase()
            val cleanC = lcscCode.trim().uppercase()
            val cleanVal = valueText.trim().uppercase()
            val cleanFp = footprintName.trim().uppercase()
            return when {
                cleanPm.isNotEmpty() -> "PM:$cleanPm|$cleanFp"
                cleanC.isNotEmpty() -> "C:$cleanC|$cleanFp"
                cleanVal.isNotEmpty() -> "VAL:$cleanVal|$cleanFp"
                else -> "DES:${designator.trim().uppercase()}"
            }
        }

    val displayName: String
        get() = pm.ifBlank { valueText.ifBlank { lcscCode.ifBlank { designator } } }
}

data class PcbBoundsMil(
    val minX: Float,
    val minY: Float,
    val maxX: Float,
    val maxY: Float
) {
    val widthMil: Float get() = (maxX - minX).coerceAtLeast(10f)
    val heightMil: Float get() = (maxY - minY).coerceAtLeast(10f)
    val widthMm: Float get() = widthMil * MIL_TO_MM
    val heightMm: Float get() = heightMil * MIL_TO_MM
}

data class PcbBoard(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val sourceFormat: String, // "epro2" or "epro"
    val bounds: PcbBoundsMil,
    val boardOutlines: List<PcbPolyline> = emptyList(),
    val boardPolylines: List<PcbPolyline> = emptyList(),
    val traces: List<PcbTrace> = emptyList(),
    val vias: List<PcbVia> = emptyList(),
    val silkTexts: List<PcbSilkText> = emptyList(),
    val footprints: Map<String, PcbFootprint> = emptyMap(),
    val components: List<PcbComponent> = emptyList(),
    val solderedIds: Set<String> = emptySet(),
    val importedAt: Long = System.currentTimeMillis()
) {
    val widthMm: Float get() = bounds.widthMm
    val heightMm: Float get() = bounds.heightMm
    val solderedCount: Int get() = components.count { it.id in solderedIds }

    /** Computes component bounding box in world mil coordinates for hit testing & highlight halo */
    fun componentWorldBoundsMil(comp: PcbComponent): PcbBoundsMil {
        val fp = footprints[comp.footprintUuid]
        if (fp == null || (fp.pads.isEmpty() && fp.polylines.isEmpty())) {
            val r = 45f
            return PcbBoundsMil(comp.xMil - r, comp.yMil - r, comp.xMil + r, comp.yMil + r)
        }
        val rad = Math.toRadians(comp.angleDeg.toDouble())
        val cosA = cos(rad).toFloat()
        val sinA = sin(rad).toFloat()
        val flipX = if (comp.layerId == 2) -1f else 1f

        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY

        fun includeLocal(lx: Float, ly: Float, padMargin: Float = 0f) {
            val mx = lx * flipX
            val wx = comp.xMil + mx * cosA - ly * sinA
            val wy = comp.yMil + mx * sinA + ly * cosA
            minX = min(minX, wx - padMargin)
            minY = min(minY, wy - padMargin)
            maxX = max(maxX, wx + padMargin)
            maxY = max(maxY, wy + padMargin)
        }

        fp.pads.forEach { pad ->
            val half = max(pad.widthMil, pad.heightMil) / 2f
            includeLocal(pad.xMil, pad.yMil, half)
        }
        fp.polylines.forEach { poly ->
            poly.points.forEach { pt -> includeLocal(pt.x, pt.y) }
        }

        if (!minX.isFinite()) {
            val r = 45f
            return PcbBoundsMil(comp.xMil - r, comp.yMil - r, comp.xMil + r, comp.yMil + r)
        }
        return PcbBoundsMil(minX, minY, maxX, maxY)
    }

    /** Natural designator sort: U1, U2, R1, R2, R10, C1, C2, C12 */
    fun sortedComponents(): List<PcbComponent> =
        components.sortedWith(compareBy({ designatorPrefix(it.designator) }, { designatorNumber(it.designator) }, { it.designator }))
}

data class BoxMaterialMatch(
    val boxId: String,
    val boxName: String,
    val boxCode: String,
    val cellId: String,
    val cellLabel: String,
    val matchedPm: String,
    val matchedPc: String
)

data class PcbBomGroup(
    val groupKey: String,
    val pm: String,
    val lcscCode: String,
    val footprintName: String,
    val description: String,
    val valueText: String,
    val components: List<PcbComponent>,
    val solderedCount: Int,
    val boxMatches: List<BoxMaterialMatch>
) {
    val totalCount: Int get() = components.size
    val allSoldered: Boolean get() = totalCount > 0 && solderedCount == totalCount
    val hasStock: Boolean get() = boxMatches.isNotEmpty()
    val displayTitle: String
        get() = pm.ifBlank { valueText.ifBlank { lcscCode.ifBlank { components.firstOrNull()?.designator ?: "未知元件" } } }
}

object PcbInventoryMatcher {

    /**
     * Groups PCB components by BOM part and matches each group against user's StorageBoxes
     * by manufacturer part number (`pm`), LCSC code (`Cxxxxx`), or loose normalized substring.
     */
    fun buildBomGroups(board: PcbBoard, boxes: List<StorageBox>): List<PcbBomGroup> {
        val grouped = LinkedHashMap<String, MutableList<PcbComponent>>()
        for (comp in board.sortedComponents()) {
            grouped.getOrPut(comp.bomGroupKey) { ArrayList() }.add(comp)
        }
        return grouped.map { (key, comps) ->
            val rep = comps.first()
            val matches = findBoxMatches(rep, boxes)
            val soldered = comps.count { it.id in board.solderedIds }
            PcbBomGroup(
                groupKey = key,
                pm = rep.pm,
                lcscCode = rep.lcscCode,
                footprintName = rep.footprintName,
                description = rep.description,
                valueText = rep.valueText,
                components = comps,
                solderedCount = soldered,
                boxMatches = matches
            )
        }.sortedWith(
            compareBy<PcbBomGroup> { it.allSoldered }
                .thenBy { designatorPrefix(it.components.first().designator) }
                .thenBy { designatorNumber(it.components.first().designator) }
        )
    }

    fun findBoxMatches(comp: PcbComponent, boxes: List<StorageBox>): List<BoxMaterialMatch> {
        val targetPm = normalizeToken(comp.pm)
        val targetC = normalizeToken(comp.lcscCode)
        if (targetPm.isEmpty() && targetC.isEmpty()) return emptyList()

        val result = ArrayList<BoxMaterialMatch>()
        for (box in boxes) {
            for (cell in box.sortedCells()) {
                for (item in cell.items) {
                    val itemPm = normalizeToken(item.pm)
                    val itemPc = normalizeToken(item.pc)
                    val itemNote = normalizeToken(item.note)

                    val matched = (targetPm.isNotEmpty() && itemPm.isNotEmpty() &&
                        (itemPm == targetPm || (targetPm.length >= 6 && itemPm.contains(targetPm)) || (itemPm.length >= 6 && targetPm.contains(itemPm)))) ||
                        (targetC.isNotEmpty() && (itemPc == targetC || itemPm == targetC || itemNote.contains(targetC)))

                    if (matched) {
                        result.add(
                            BoxMaterialMatch(
                                boxId = box.id,
                                boxName = box.name,
                                boxCode = box.boxCode,
                                cellId = cell.id,
                                cellLabel = cell.label,
                                matchedPm = item.pm,
                                matchedPc = item.pc
                            )
                        )
                        break // one match badge per cell
                    }
                }
            }
        }
        return result
    }

    private fun normalizeToken(raw: String): String =
        raw.trim().uppercase().replace(" ", "").replace("_", "").replace("-", "")
}

private fun designatorPrefix(des: String): String =
    des.takeWhile { it.isLetter() }.uppercase().ifEmpty { "Z" }

private fun designatorNumber(des: String): Int =
    des.dropWhile { it.isLetter() }.takeWhile { it.isDigit() }.toIntOrNull() ?: Int.MAX_VALUE

/**
 * Local JSON persistence for imported PCB boards and their soldering check-off progress.
 */
class PcbProjectRepository(context: Context) {
    private val storeDir = File(context.filesDir, "pcb_projects").apply { mkdirs() }

    fun loadAll(): List<PcbBoard> {
        val files = storeDir.listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: return emptyList()
        return files.mapNotNull { file ->
            runCatching { deserializeBoard(file.readText()) }.getOrNull()
        }.sortedByDescending { it.importedAt }
    }

    fun save(board: PcbBoard) {
        val file = File(storeDir, "${board.id}.json")
        file.writeText(serializeBoard(board))
    }

    fun delete(boardId: String) {
        File(storeDir, "$boardId.json").delete()
    }

    companion object {
        fun serializeBoard(board: PcbBoard): String {
            val map = linkedMapOf<String, Any?>(
                "id" to board.id,
                "title" to board.title,
                "sourceFormat" to board.sourceFormat,
                "importedAt" to board.importedAt,
                "bounds" to listOf(board.bounds.minX, board.bounds.minY, board.bounds.maxX, board.bounds.maxY),
                "solderedIds" to board.solderedIds.toList(),
                "boardOutlines" to board.boardOutlines.map(::polyToMap),
                "boardPolylines" to board.boardPolylines.map(::polyToMap),
                "traces" to board.traces.map { t ->
                    listOf(t.layerId, t.netName, t.x1Mil, t.y1Mil, t.x2Mil, t.y2Mil, t.widthMil)
                },
                "vias" to board.vias.map { v ->
                    listOf(v.netName, v.xMil, v.yMil, v.holeDiaMil, v.viaDiaMil)
                },
                "silkTexts" to board.silkTexts.map { s ->
                    listOf(s.layerId, s.xMil, s.yMil, s.text, s.fontSizeMil, s.angleDeg)
                },
                "footprints" to board.footprints.values.map { fp ->
                    linkedMapOf(
                        "uuid" to fp.uuid,
                        "title" to fp.title,
                        "pads" to fp.pads.map { p ->
                            listOf(p.num, p.layerId, p.xMil, p.yMil, p.widthMil, p.heightMil, p.angleDeg, p.shape.name, p.cornerRadiusMil, p.holeDiaMil)
                        },
                        "polylines" to fp.polylines.map(::polyToMap)
                    )
                },
                "components" to board.components.map { c ->
                    linkedMapOf(
                        "id" to c.id,
                        "designator" to c.designator,
                        "layerId" to c.layerId,
                        "x" to c.xMil,
                        "y" to c.yMil,
                        "angle" to c.angleDeg,
                        "fpUuid" to c.footprintUuid,
                        "fpName" to c.footprintName,
                        "devUuid" to c.deviceUuid,
                        "pm" to c.pm,
                        "lcsc" to c.lcscCode,
                        "desc" to c.description,
                        "val" to c.valueText,
                        "dx" to c.designatorXMil,
                        "dy" to c.designatorYMil
                    )
                }
            )
            return SimpleJson.stringify(map)
        }

        fun deserializeBoard(json: String): PcbBoard {
            val root = SimpleJson.asObject(SimpleJson.parse(json))
                ?: throw IllegalArgumentException("无效的 PCB 缓存格式")
            val bArr = SimpleJson.asList(root["bounds"]).orEmpty()
            val bounds = PcbBoundsMil(
                minX = SimpleJson.asFloat(bArr.getOrNull(0)) ?: 0f,
                minY = SimpleJson.asFloat(bArr.getOrNull(1)) ?: 0f,
                maxX = SimpleJson.asFloat(bArr.getOrNull(2)) ?: 1000f,
                maxY = SimpleJson.asFloat(bArr.getOrNull(3)) ?: 1000f
            )
            val solderedIds = SimpleJson.asList(root["solderedIds"]).orEmpty()
                .mapNotNull { SimpleJson.asString(it) }.toSet()
            val outlines = SimpleJson.asList(root["boardOutlines"]).orEmpty().mapNotNull(::mapToPoly)
            val boardPolys = SimpleJson.asList(root["boardPolylines"]).orEmpty().mapNotNull(::mapToPoly)
            val traces = SimpleJson.asList(root["traces"]).orEmpty().mapNotNull { raw ->
                val a = SimpleJson.asList(raw) ?: return@mapNotNull null
                PcbTrace(
                    layerId = SimpleJson.asInt(a.getOrNull(0)) ?: 1,
                    netName = SimpleJson.asString(a.getOrNull(1)).orEmpty(),
                    x1Mil = SimpleJson.asFloat(a.getOrNull(2)) ?: 0f,
                    y1Mil = SimpleJson.asFloat(a.getOrNull(3)) ?: 0f,
                    x2Mil = SimpleJson.asFloat(a.getOrNull(4)) ?: 0f,
                    y2Mil = SimpleJson.asFloat(a.getOrNull(5)) ?: 0f,
                    widthMil = SimpleJson.asFloat(a.getOrNull(6)) ?: 8f
                )
            }
            val vias = SimpleJson.asList(root["vias"]).orEmpty().mapNotNull { raw ->
                val a = SimpleJson.asList(raw) ?: return@mapNotNull null
                PcbVia(
                    netName = SimpleJson.asString(a.getOrNull(0)).orEmpty(),
                    xMil = SimpleJson.asFloat(a.getOrNull(1)) ?: 0f,
                    yMil = SimpleJson.asFloat(a.getOrNull(2)) ?: 0f,
                    holeDiaMil = SimpleJson.asFloat(a.getOrNull(3)) ?: 12f,
                    viaDiaMil = SimpleJson.asFloat(a.getOrNull(4)) ?: 24f
                )
            }
            val silkTexts = SimpleJson.asList(root["silkTexts"]).orEmpty().mapNotNull { raw ->
                val a = SimpleJson.asList(raw) ?: return@mapNotNull null
                PcbSilkText(
                    layerId = SimpleJson.asInt(a.getOrNull(0)) ?: 3,
                    xMil = SimpleJson.asFloat(a.getOrNull(1)) ?: 0f,
                    yMil = SimpleJson.asFloat(a.getOrNull(2)) ?: 0f,
                    text = SimpleJson.asString(a.getOrNull(3)).orEmpty(),
                    fontSizeMil = SimpleJson.asFloat(a.getOrNull(4)) ?: 30f,
                    angleDeg = SimpleJson.asFloat(a.getOrNull(5)) ?: 0f
                )
            }
            val fpMap = LinkedHashMap<String, PcbFootprint>()
            SimpleJson.asList(root["footprints"]).orEmpty().forEach { raw ->
                val obj = SimpleJson.asObject(raw) ?: return@forEach
                val uuid = SimpleJson.asString(obj["uuid"]).orEmpty()
                if (uuid.isEmpty()) return@forEach
                val pads = SimpleJson.asList(obj["pads"]).orEmpty().mapNotNull { pRaw ->
                    val a = SimpleJson.asList(pRaw) ?: return@mapNotNull null
                    PcbPad(
                        num = SimpleJson.asString(a.getOrNull(0)).orEmpty(),
                        layerId = SimpleJson.asInt(a.getOrNull(1)) ?: 1,
                        xMil = SimpleJson.asFloat(a.getOrNull(2)) ?: 0f,
                        yMil = SimpleJson.asFloat(a.getOrNull(3)) ?: 0f,
                        widthMil = SimpleJson.asFloat(a.getOrNull(4)) ?: 20f,
                        heightMil = SimpleJson.asFloat(a.getOrNull(5)) ?: 20f,
                        angleDeg = SimpleJson.asFloat(a.getOrNull(6)) ?: 0f,
                        shape = runCatching { PcbPadShape.valueOf(SimpleJson.asString(a.getOrNull(7)) ?: "RECT") }
                            .getOrDefault(PcbPadShape.RECT),
                        cornerRadiusMil = SimpleJson.asFloat(a.getOrNull(8)) ?: 0f,
                        holeDiaMil = SimpleJson.asFloat(a.getOrNull(9)) ?: 0f
                    )
                }
                val polys = SimpleJson.asList(obj["polylines"]).orEmpty().mapNotNull(::mapToPoly)
                fpMap[uuid] = PcbFootprint(
                    uuid = uuid,
                    title = SimpleJson.asString(obj["title"]).orEmpty(),
                    pads = pads,
                    polylines = polys
                )
            }
            val comps = SimpleJson.asList(root["components"]).orEmpty().mapNotNull { raw ->
                val o = SimpleJson.asObject(raw) ?: return@mapNotNull null
                PcbComponent(
                    id = SimpleJson.asString(o["id"]) ?: UUID.randomUUID().toString(),
                    designator = SimpleJson.asString(o["designator"]).orEmpty(),
                    layerId = SimpleJson.asInt(o["layerId"]) ?: 1,
                    xMil = SimpleJson.asFloat(o["x"]) ?: 0f,
                    yMil = SimpleJson.asFloat(o["y"]) ?: 0f,
                    angleDeg = SimpleJson.asFloat(o["angle"]) ?: 0f,
                    footprintUuid = SimpleJson.asString(o["fpUuid"]).orEmpty(),
                    footprintName = SimpleJson.asString(o["fpName"]).orEmpty(),
                    deviceUuid = SimpleJson.asString(o["devUuid"]).orEmpty(),
                    pm = SimpleJson.asString(o["pm"]).orEmpty(),
                    lcscCode = SimpleJson.asString(o["lcsc"]).orEmpty(),
                    description = SimpleJson.asString(o["desc"]).orEmpty(),
                    valueText = SimpleJson.asString(o["val"]).orEmpty(),
                    designatorXMil = SimpleJson.asFloat(o["dx"]),
                    designatorYMil = SimpleJson.asFloat(o["dy"])
                )
            }
            return PcbBoard(
                id = SimpleJson.asString(root["id"]) ?: UUID.randomUUID().toString(),
                title = SimpleJson.asString(root["title"]).orEmpty().ifBlank { "未命名 PCB" },
                sourceFormat = SimpleJson.asString(root["sourceFormat"]) ?: "epro2",
                bounds = bounds,
                boardOutlines = outlines,
                boardPolylines = boardPolys,
                traces = traces,
                vias = vias,
                silkTexts = silkTexts,
                footprints = fpMap,
                components = comps,
                solderedIds = solderedIds,
                importedAt = SimpleJson.asLong(root["importedAt"]) ?: System.currentTimeMillis()
            )
        }

        private fun polyToMap(p: PcbPolyline): Map<String, Any?> = linkedMapOf(
            "l" to p.layerId,
            "w" to p.widthMil,
            "f" to p.filled,
            "p" to p.points.flatMap { listOf(it.x, it.y) }
        )

        private fun mapToPoly(raw: Any?): PcbPolyline? {
            val o = SimpleJson.asObject(raw) ?: return null
            val flat = SimpleJson.asList(o["p"]).orEmpty()
            val pts = ArrayList<PcbPoint>(flat.size / 2)
            var i = 0
            while (i + 1 < flat.size) {
                val x = SimpleJson.asFloat(flat[i]) ?: 0f
                val y = SimpleJson.asFloat(flat[i + 1]) ?: 0f
                pts.add(PcbPoint(x, y))
                i += 2
            }
            if (pts.isEmpty()) return null
            return PcbPolyline(
                layerId = SimpleJson.asInt(o["l"]) ?: 3,
                widthMil = SimpleJson.asFloat(o["w"]) ?: 6f,
                points = pts,
                filled = SimpleJson.asBoolean(o["f"]) ?: false
            )
        }
    }
}
