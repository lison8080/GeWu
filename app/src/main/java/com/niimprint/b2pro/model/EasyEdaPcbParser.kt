package com.niimprint.b2pro.model

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipInputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/**
 * Unified offline parser for EasyEDA Pro (嘉立创EDA专业版) PCB files:
 *  - Modern v4+ `.epro2` (ZIP containing `project2.json` + `.epru` header||payload| lines)
 *  - Legacy v1/v2/v3 `.epro` (ZIP containing `project.json` + `PCB` `.epcb` + `FOOTPRINT` `.efoo` NDJSON arrays)
 *  - Unpacked raw `.epru` or `.epcb` files
 */
object EasyEdaPcbParser {

    private data class DeviceInfo(
        val uuid: String,
        val title: String,
        val pm: String,
        val lcscCode: String,
        val footprintName: String,
        val description: String,
        val valueText: String
    )

    private data class RawComp(
        val id: String,
        val layerId: Int,
        val xMil: Float,
        val yMil: Float,
        val angleDeg: Float,
        val attrs: Map<String, Any?> = emptyMap()
    )

    fun parseBytes(bytes: ByteArray, fallbackName: String = "未命名 PCB"): PcbBoard {
        if (bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()) {
            return parseZip(ByteArrayInputStream(bytes), fallbackName)
        }
        val text = bytes.toString(StandardCharsets.UTF_8)
        return if (text.contains("\"DOCHEAD\"") && text.contains("||")) {
            parseEpruText(text, fallbackName)
        } else {
            parseLegacyEpcbStandalone(text, fallbackName)
        }
    }

    fun parseStream(input: InputStream, fallbackName: String = "未命名 PCB"): PcbBoard {
        val bytes = input.readBytes()
        return parseBytes(bytes, fallbackName)
    }

    /**
     * Parses an EasyEDA Pro v4 `.epru` log stream (including multi-PCB projects and
     * incremental history updates/deletes) and returns EVERY PCB board in the project.
     */
    fun parseAllPcbsFromEpru(
        epruText: String,
        projectTitle: String,
        targetPcbUuid: String? = null
    ): List<PcbBoard> {
        val streamParser = EpruStreamingParser(targetPcbUuid = targetPcbUuid)
        streamParser.feedReader(java.io.StringReader(epruText))
        return streamParser.buildBoards(projectTitle)
    }

    /**
     * Memory-safe streaming parser for EasyEDA Pro v4 `.epru` chunks.
     * Reads only the short header before `||` first; skips huge non-PCB documents
     * (`BLOB`, `FONT`, `SCH`, `SYMBOL`, `INSTANCE`), non-target PCBs when `targetPcbUuid` is set,
     * and huge `POURED` copper lines directly on the Reader without ever allocating a String!
     */
    class EpruStreamingParser(
        private val targetPcbUuid: String? = null
    ) {
        private val devices = LinkedHashMap<String, DeviceInfo>()
        private val fpTitles = LinkedHashMap<String, String>()
        private val fpPadsByDoc = LinkedHashMap<String, LinkedHashMap<String, PcbPad>>()
        private val fpPolysByDoc = LinkedHashMap<String, LinkedHashMap<String, List<PcbPolyline>>>()

        private class PcbAccum(val uuid: String) {
            var title: String = ""
            val rawComps = LinkedHashMap<String, RawComp>()
            val compAttrs = LinkedHashMap<String, MutableMap<String, Map<String, Any?>>>()
            val boardOutlines = LinkedHashMap<String, PcbPolyline>()
            val boardPolylines = LinkedHashMap<String, PcbPolyline>()
            val traces = LinkedHashMap<String, PcbTrace>()
            val vias = LinkedHashMap<String, PcbVia>()
            val silkTexts = LinkedHashMap<String, PcbSilkText>()
        }

        private val pcbs = LinkedHashMap<String, PcbAccum>()
        private var currentDocType: String? = null
        private var currentDocUuid = ""
        private var anonCounter = 0

        private val headerBuf = StringBuilder(256)
        private val payloadBuf = StringBuilder(4096)

        fun feedReader(reader: java.io.Reader) {
            val br = if (reader is java.io.BufferedReader) reader else java.io.BufferedReader(reader, 16 * 1024)
            while (true) {
                headerBuf.setLength(0)
                var ch = br.read()
                if (ch == -1) break
                // Skip leading whitespace / blank lines
                while (ch == '\r'.code || ch == '\n'.code || ch == ' '.code || ch == '\t'.code) {
                    ch = br.read()
                    if (ch == -1) return
                }

                // Read header until `||` or end-of-line (cap header scan at 1024 chars)
                var foundSep = false
                var prevPipe = false
                while (ch != -1 && ch != '\n'.code && ch != '\r'.code) {
                    val c = ch.toChar()
                    if (c == '|' && prevPipe) {
                        headerBuf.setLength(headerBuf.length - 1) // remove first '|'
                        foundSep = true
                        break
                    }
                    prevPipe = (c == '|')
                    if (headerBuf.length < 1024) {
                        headerBuf.append(c)
                    }
                    ch = br.read()
                }
                if (!foundSep) continue

                val headerStr = headerBuf.toString().trim()
                val header = SimpleJson.asObject(runCatching { SimpleJson.parse(headerStr) }.getOrNull())
                val recType = SimpleJson.asString(header?.get("type"))
                if (header == null || recType == null) {
                    skipToEndOfLine(br)
                    continue
                }

                val isDocHead = (recType == "DOCHEAD" || recType == "EDIT_HEAD")
                val wantPayload = isDocHead || shouldParseRecord(currentDocType, recType)
                if (!wantPayload) {
                    // Discard payload directly without allocating memory (critical for huge BLOB/POURED/FONT lines!)
                    skipToEndOfLine(br)
                    continue
                }

                // Read payload up to end-of-line (guard against anomalous >2MB single lines)
                payloadBuf.setLength(0)
                var tooLarge = false
                while (true) {
                    val pc = br.read()
                    if (pc == -1 || pc == '\n'.code) break
                    if (pc == '\r'.code) continue
                    if (payloadBuf.length < 2 * 1024 * 1024) {
                        payloadBuf.append(pc.toChar())
                    } else {
                        tooLarge = true
                    }
                }
                if (tooLarge) continue

                val payloadStr = payloadBuf.toString().trim().trimEnd('|')
                val payload = if (payloadStr.isEmpty() || payloadStr == "null") null
                else runCatching { SimpleJson.parse(payloadStr) }.getOrNull()
                val recId = SimpleJson.asString(header["id"]) ?: "anon_${anonCounter++}"

                processRecord(recType, recId, payload)
            }
        }

        private fun skipToEndOfLine(br: java.io.BufferedReader) {
            while (true) {
                val c = br.read()
                if (c == -1 || c == '\n'.code) break
            }
        }

        private fun shouldParseRecord(docType: String?, recType: String): Boolean {
            return when (docType) {
                "DEVICE" -> recType == "META"
                "FOOTPRINT" -> recType in setOf("META", "PAD", "POLY", "FILL", "DELETE")
                "PCB" -> {
                    if (!targetPcbUuid.isNullOrBlank() && currentDocUuid != targetPcbUuid) {
                        false
                    } else {
                        recType in setOf("META", "COMPONENT", "ATTR", "LINE", "VIA", "POLY", "STRING", "DELETE")
                    }
                }
                else -> false
            }
        }

        private fun processRecord(recType: String, recId: String, payload: Any?) {
            if (recType == "DOCHEAD" || recType == "EDIT_HEAD") {
                val obj = SimpleJson.asObject(payload) ?: return
                currentDocType = SimpleJson.asString(obj["docType"]) ?: SimpleJson.asString(obj["doc"])
                currentDocUuid = SimpleJson.asString(obj["uuid"]).orEmpty()
                if (currentDocType == "PCB" && currentDocUuid.isNotEmpty()) {
                    pcbs.getOrPut(currentDocUuid) { PcbAccum(currentDocUuid) }
                }
                return
            }

            if (currentDocUuid.isEmpty()) return

            when (currentDocType) {
                "DEVICE" -> {
                    if (recType == "META") {
                        val obj = SimpleJson.asObject(payload) ?: return
                        devices[currentDocUuid] = extractDeviceInfo(currentDocUuid, obj)
                    }
                }
                "FOOTPRINT" -> {
                    val obj = SimpleJson.asObject(payload)
                    val isDel = recType == "DELETE" || obj == null || SimpleJson.asBoolean(obj["isDelete"]) == true
                    if (isDel) {
                        fpPadsByDoc[currentDocUuid]?.remove(recId)
                        fpPolysByDoc[currentDocUuid]?.remove(recId)
                        return
                    }
                    when (recType) {
                        "META" -> {
                            SimpleJson.asString(obj["title"])?.takeIf { it.isNotBlank() }?.let {
                                fpTitles[currentDocUuid] = it
                            }
                        }
                        "PAD" -> {
                            parseEpruPad(obj)?.let { pad ->
                                fpPadsByDoc.getOrPut(currentDocUuid) { LinkedHashMap() }[recId] = pad
                            }
                        }
                        "POLY" -> {
                            val layerId = SimpleJson.asInt(obj["layerId"]) ?: 3
                            if (layerId in setOf(1, 2, 3, 4, 11, 12, 13, 48, 49)) {
                                val width = SimpleJson.asFloat(obj["width"]) ?: 6f
                                val pts = flattenPathTokens(SimpleJson.asList(obj["path"]).orEmpty())
                                if (pts.size >= 2) {
                                    fpPolysByDoc.getOrPut(currentDocUuid) { LinkedHashMap() }[recId] =
                                        listOf(PcbPolyline(layerId, width, pts, filled = false))
                                }
                            }
                        }
                        "FILL" -> {
                            val layerId = SimpleJson.asInt(obj["layerId"]) ?: 3
                            if (layerId in setOf(1, 2, 3, 4, 48, 49)) {
                                val width = SimpleJson.asFloat(obj["width"]) ?: 2f
                                val built = SimpleJson.asList(obj["path"]).orEmpty().mapNotNull { sub ->
                                    val pts = flattenPathTokens(SimpleJson.asList(sub).orEmpty())
                                    if (pts.size >= 2) PcbPolyline(layerId, width, pts, filled = true) else null
                                }
                                if (built.isNotEmpty()) {
                                    fpPolysByDoc.getOrPut(currentDocUuid) { LinkedHashMap() }[recId] = built
                                }
                            }
                        }
                    }
                }
                "PCB" -> {
                    val acc = pcbs.getOrPut(currentDocUuid) { PcbAccum(currentDocUuid) }
                    val obj = SimpleJson.asObject(payload)
                    val isDel = recType == "DELETE" || obj == null || SimpleJson.asBoolean(obj["isDelete"]) == true
                    if (isDel) {
                        acc.rawComps.remove(recId)
                        acc.boardOutlines.remove(recId)
                        acc.boardPolylines.remove(recId)
                        acc.traces.remove(recId)
                        acc.vias.remove(recId)
                        acc.silkTexts.remove(recId)
                        return
                    }
                    when (recType) {
                        "META" -> {
                            SimpleJson.asString(obj["title"])?.takeIf { it.isNotBlank() }?.let { acc.title = it }
                        }
                        "COMPONENT" -> {
                            acc.rawComps[recId] = RawComp(
                                id = recId,
                                layerId = SimpleJson.asInt(obj["layerId"]) ?: 1,
                                xMil = SimpleJson.asFloat(obj["x"]) ?: 0f,
                                yMil = SimpleJson.asFloat(obj["y"]) ?: 0f,
                                angleDeg = SimpleJson.asFloat(obj["angle"]) ?: 0f,
                                attrs = SimpleJson.asObject(obj["attrs"]).orEmpty()
                            )
                        }
                        "ATTR" -> {
                            val parentId = SimpleJson.asString(obj["parentId"]) ?: return
                            val key = SimpleJson.asString(obj["key"]) ?: return
                            acc.compAttrs.getOrPut(parentId) { LinkedHashMap() }[key] = obj
                        }
                        "LINE" -> {
                            acc.traces[recId] = PcbTrace(
                                layerId = SimpleJson.asInt(obj["layerId"]) ?: 1,
                                netName = SimpleJson.asString(obj["netName"]).orEmpty(),
                                x1Mil = SimpleJson.asFloat(obj["startX"]) ?: 0f,
                                y1Mil = SimpleJson.asFloat(obj["startY"]) ?: 0f,
                                x2Mil = SimpleJson.asFloat(obj["endX"]) ?: 0f,
                                y2Mil = SimpleJson.asFloat(obj["endY"]) ?: 0f,
                                widthMil = SimpleJson.asFloat(obj["width"]) ?: 8f
                            )
                        }
                        "VIA" -> {
                            acc.vias[recId] = PcbVia(
                                netName = SimpleJson.asString(obj["netName"]).orEmpty(),
                                xMil = SimpleJson.asFloat(obj["centerX"]) ?: 0f,
                                yMil = SimpleJson.asFloat(obj["centerY"]) ?: 0f,
                                holeDiaMil = SimpleJson.asFloat(obj["holeDiameter"]) ?: 12f,
                                viaDiaMil = SimpleJson.asFloat(obj["viaDiameter"]) ?: 24f
                            )
                        }
                        "POLY" -> {
                            val layerId = SimpleJson.asInt(obj["layerId"]) ?: 11
                            val width = SimpleJson.asFloat(obj["width"]) ?: 10f
                            val pts = flattenPathTokens(SimpleJson.asList(obj["path"]).orEmpty())
                            if (pts.size >= 2) {
                                val poly = PcbPolyline(layerId, width, pts, filled = false)
                                if (layerId == 11) {
                                    acc.boardOutlines[recId] = poly
                                    acc.boardPolylines.remove(recId)
                                } else {
                                    acc.boardPolylines[recId] = poly
                                    acc.boardOutlines.remove(recId)
                                }
                            }
                        }
                        "STRING" -> {
                            val text = SimpleJson.asString(obj["text"]).orEmpty()
                            if (text.isNotBlank()) {
                                acc.silkTexts[recId] = PcbSilkText(
                                    layerId = SimpleJson.asInt(obj["layerId"]) ?: 3,
                                    xMil = SimpleJson.asFloat(obj["x"]) ?: 0f,
                                    yMil = SimpleJson.asFloat(obj["y"]) ?: 0f,
                                    text = text,
                                    fontSizeMil = SimpleJson.asFloat(obj["fontSize"]) ?: 32f,
                                    angleDeg = SimpleJson.asFloat(obj["angle"]) ?: 0f
                                )
                            }
                        }
                    }
                }
            }
        }

        fun buildBoards(projectTitle: String): List<PcbBoard> {
            val footprints = LinkedHashMap<String, PcbFootprint>()
            val allFpIds = fpTitles.keys + fpPadsByDoc.keys + fpPolysByDoc.keys
            for (uid in allFpIds) {
                footprints[uid] = PcbFootprint(
                    uuid = uid,
                    title = fpTitles[uid].orEmpty(),
                    pads = fpPadsByDoc[uid]?.values?.toList().orEmpty(),
                    polylines = fpPolysByDoc[uid]?.values?.flatten().orEmpty()
                )
            }

            val result = ArrayList<PcbBoard>()
            for ((idx, acc) in pcbs.values.withIndex()) {
                val outlines = acc.boardOutlines.values.toList()
                val boardPolys = acc.boardPolylines.values.toList()
                val traces = acc.traces.values.toList()
                val vias = acc.vias.values.toList()
                val silkTexts = acc.silkTexts.values.toList()
                val components = assembleComponents(acc.rawComps, acc.compAttrs, devices, footprints)
                if (components.isEmpty() && outlines.isEmpty() && traces.isEmpty()) continue
                val usedFpUuids = components.map { it.footprintUuid }.filter { it.isNotBlank() }.toSet()
                val scopedFootprints = footprints.filterKeys { it in usedFpUuids }
                val bounds = computeBoardBounds(outlines, traces, vias, components, scopedFootprints)
                val boardTitle = acc.title.ifBlank {
                    if (pcbs.size == 1) projectTitle else "${projectTitle}_PCB${idx + 1}"
                }
                result.add(
                    PcbBoard(
                        id = acc.uuid,
                        title = boardTitle,
                        sourceFormat = "cloud",
                        bounds = bounds,
                        boardOutlines = outlines,
                        boardPolylines = boardPolys,
                        traces = traces,
                        vias = vias,
                        silkTexts = silkTexts,
                        footprints = scopedFootprints,
                        components = components
                    )
                )
            }
            return result
        }
    }

    /**
     * Parses a cloud-fetched PCB document (`dataStr` from `pro.lceda.cn`) together with
     * its cloud-fetched footprint `dataStr` map and device metadata objects.
     * Supports both modern `.epru` (`header||payload|`) and legacy `.epcb`/`.efoo` NDJSON formats.
     */
    fun parseCloudPcb(
        title: String,
        pcbDataStr: String,
        footprintDataMap: Map<String, Pair<String, String>>, // uuid -> (title, dataStr)
        deviceMetaList: List<Map<String, Any?>>
    ): PcbBoard {
        val devices = LinkedHashMap<String, DeviceInfo>()
        for (devObj in deviceMetaList) {
            val uuid = SimpleJson.asString(devObj["uuid"]).orEmpty()
            if (uuid.isEmpty()) continue
            val normalizedMeta = linkedMapOf<String, Any?>(
                "title" to firstNonBlank(
                    SimpleJson.asString(devObj["title"]),
                    SimpleJson.asString(devObj["display_title"]),
                    SimpleJson.asString(devObj["name"])
                ),
                "attributes" to (
                    SimpleJson.asObject(devObj["attributes"])
                        ?: SimpleJson.asString(devObj["attributes"])?.let {
                            SimpleJson.asObject(runCatching { SimpleJson.parse(it) }.getOrNull())
                        }.orEmpty()
                    )
            )
            devices[uuid] = extractDeviceInfo(uuid, normalizedMeta)
        }

        val footprints = LinkedHashMap<String, PcbFootprint>()
        for ((fpUuid, pair) in footprintDataMap) {
            val (fpTitle, fpData) = pair
            if (fpData.isBlank()) {
                footprints[fpUuid] = PcbFootprint(uuid = fpUuid, title = fpTitle)
                continue
            }
            footprints[fpUuid] = if (fpData.contains("||")) {
                parseEpruFootprintText(fpUuid, fpTitle, fpData)
            } else {
                parseLegacyEfooText(fpUuid, fpTitle, fpData)
            }
        }

        val trimmed = pcbDataStr.trimStart()
        val board = if (trimmed.contains("||") && (trimmed.contains("\"DOCHEAD\"") || trimmed.contains("\"COMPONENT\"") || trimmed.contains("\"LINE\""))) {
            parseEpruPcbWithExternalLibs(pcbDataStr, title, devices, footprints)
        } else {
            parseLegacyEpcbText(pcbDataStr, title, devices, footprints)
        }
        return board.copy(sourceFormat = "cloud")
    }

    private fun parseEpruFootprintText(uuid: String, fallbackTitle: String, text: String): PcbFootprint {
        val pads = ArrayList<PcbPad>()
        val polys = ArrayList<PcbPolyline>()
        var title = fallbackTitle
        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim().trimEnd('|')
            val sep = line.indexOf("||")
            if (sep <= 0) continue
            val header = SimpleJson.asObject(runCatching { SimpleJson.parse(line.substring(0, sep)) }.getOrNull()) ?: continue
            val payload = SimpleJson.asObject(runCatching { SimpleJson.parse(line.substring(sep + 2)) }.getOrNull()) ?: continue
            when (SimpleJson.asString(header["type"])) {
                "META" -> SimpleJson.asString(payload["title"])?.takeIf { it.isNotBlank() }?.let { title = it }
                "PAD" -> parseEpruPad(payload)?.let { pads.add(it) }
                "POLY" -> {
                    val layerId = SimpleJson.asInt(payload["layerId"]) ?: 3
                    if (layerId in setOf(1, 2, 3, 4, 11, 12, 13, 48, 49)) {
                        val width = SimpleJson.asFloat(payload["width"]) ?: 6f
                        val pts = flattenPathTokens(SimpleJson.asList(payload["path"]).orEmpty())
                        if (pts.size >= 2) polys.add(PcbPolyline(layerId, width, pts, filled = false))
                    }
                }
                "FILL" -> {
                    val layerId = SimpleJson.asInt(payload["layerId"]) ?: 3
                    if (layerId in setOf(1, 2, 3, 4, 48, 49)) {
                        val width = SimpleJson.asFloat(payload["width"]) ?: 2f
                        SimpleJson.asList(payload["path"]).orEmpty().forEach { sub ->
                            val pts = flattenPathTokens(SimpleJson.asList(sub).orEmpty())
                            if (pts.size >= 2) polys.add(PcbPolyline(layerId, width, pts, filled = true))
                        }
                    }
                }
            }
        }
        return PcbFootprint(uuid = uuid, title = title, pads = pads, polylines = polys)
    }

    private fun parseEpruPcbWithExternalLibs(
        epruText: String,
        projectTitle: String,
        externalDevices: Map<String, DeviceInfo>,
        externalFootprints: Map<String, PcbFootprint>
    ): PcbBoard {
        val rawComps = LinkedHashMap<String, RawComp>()
        val compAttrs = LinkedHashMap<String, MutableMap<String, Map<String, Any?>>>()
        val boardOutlines = ArrayList<PcbPolyline>()
        val boardPolylines = ArrayList<PcbPolyline>()
        val traces = ArrayList<PcbTrace>()
        val vias = ArrayList<PcbVia>()
        val silkTexts = ArrayList<PcbSilkText>()
        var pcbTitle = projectTitle

        for (rawLine in epruText.lineSequence()) {
            val line = rawLine.trim().trimEnd('|')
            val sep = line.indexOf("||")
            if (sep <= 0) continue
            val header = SimpleJson.asObject(runCatching { SimpleJson.parse(line.substring(0, sep)) }.getOrNull()) ?: continue
            val obj = SimpleJson.asObject(runCatching { SimpleJson.parse(line.substring(sep + 2)) }.getOrNull()) ?: continue
            when (SimpleJson.asString(header["type"])) {
                "META" -> SimpleJson.asString(obj["title"])?.takeIf { it.isNotBlank() }?.let { pcbTitle = it }
                "COMPONENT" -> {
                    val id = SimpleJson.asString(header["id"]) ?: continue
                    rawComps[id] = RawComp(
                        id = id,
                        layerId = SimpleJson.asInt(obj["layerId"]) ?: 1,
                        xMil = SimpleJson.asFloat(obj["x"]) ?: 0f,
                        yMil = SimpleJson.asFloat(obj["y"]) ?: 0f,
                        angleDeg = SimpleJson.asFloat(obj["angle"]) ?: 0f,
                        attrs = SimpleJson.asObject(obj["attrs"]).orEmpty()
                    )
                }
                "ATTR" -> {
                    val parentId = SimpleJson.asString(obj["parentId"]) ?: continue
                    val key = SimpleJson.asString(obj["key"]) ?: continue
                    compAttrs.getOrPut(parentId) { LinkedHashMap() }[key] = obj
                }
                "LINE" -> traces.add(
                    PcbTrace(
                        layerId = SimpleJson.asInt(obj["layerId"]) ?: 1,
                        netName = SimpleJson.asString(obj["netName"]).orEmpty(),
                        x1Mil = SimpleJson.asFloat(obj["startX"]) ?: 0f,
                        y1Mil = SimpleJson.asFloat(obj["startY"]) ?: 0f,
                        x2Mil = SimpleJson.asFloat(obj["endX"]) ?: 0f,
                        y2Mil = SimpleJson.asFloat(obj["endY"]) ?: 0f,
                        widthMil = SimpleJson.asFloat(obj["width"]) ?: 8f
                    )
                )
                "VIA" -> vias.add(
                    PcbVia(
                        netName = SimpleJson.asString(obj["netName"]).orEmpty(),
                        xMil = SimpleJson.asFloat(obj["centerX"]) ?: 0f,
                        yMil = SimpleJson.asFloat(obj["centerY"]) ?: 0f,
                        holeDiaMil = SimpleJson.asFloat(obj["holeDiameter"]) ?: 12f,
                        viaDiaMil = SimpleJson.asFloat(obj["viaDiameter"]) ?: 24f
                    )
                )
                "POLY" -> {
                    val layerId = SimpleJson.asInt(obj["layerId"]) ?: 11
                    val width = SimpleJson.asFloat(obj["width"]) ?: 10f
                    val pts = flattenPathTokens(SimpleJson.asList(obj["path"]).orEmpty())
                    if (pts.size >= 2) {
                        val poly = PcbPolyline(layerId, width, pts, filled = false)
                        if (layerId == 11) boardOutlines.add(poly) else boardPolylines.add(poly)
                    }
                }
                "STRING" -> {
                    val text = SimpleJson.asString(obj["text"]).orEmpty()
                    if (text.isNotBlank()) {
                        silkTexts.add(
                            PcbSilkText(
                                layerId = SimpleJson.asInt(obj["layerId"]) ?: 3,
                                xMil = SimpleJson.asFloat(obj["x"]) ?: 0f,
                                yMil = SimpleJson.asFloat(obj["y"]) ?: 0f,
                                text = text,
                                fontSizeMil = SimpleJson.asFloat(obj["fontSize"]) ?: 32f,
                                angleDeg = SimpleJson.asFloat(obj["angle"]) ?: 0f
                            )
                        )
                    }
                }
            }
        }

        val components = assembleComponents(rawComps, compAttrs, externalDevices, externalFootprints)
        val bounds = computeBoardBounds(boardOutlines, traces, vias, components, externalFootprints)
        return PcbBoard(
            title = pcbTitle.ifBlank { projectTitle },
            sourceFormat = "cloud",
            bounds = bounds,
            boardOutlines = boardOutlines,
            boardPolylines = boardPolylines,
            traces = traces,
            vias = vias,
            silkTexts = silkTexts,
            footprints = externalFootprints,
            components = components
        )
    }

    private fun parseZip(input: InputStream, fallbackName: String): PcbBoard {
        val entries = LinkedHashMap<String, ByteArray>()
        ZipInputStream(input).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    entries[entry.name] = zis.readBytes()
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        // 1. Modern EasyEDA Pro v4+ (.epro2): contains *.epru
        val epruEntry = entries.entries.firstOrNull { it.key.endsWith(".epru", ignoreCase = true) }
        if (epruEntry != null) {
            val projectTitle = entries["project2.json"]?.let { bytes ->
                SimpleJson.asObject(runCatching { SimpleJson.parse(bytes.toString(StandardCharsets.UTF_8)) }.getOrNull())
                    ?.let { SimpleJson.asString(it["title"]) }
            }?.takeIf { it.isNotBlank() }
                ?: epruEntry.key.substringAfterLast('/').substringBeforeLast('.')
                    .ifBlank { fallbackName }
            return parseEpruText(epruEntry.value.toString(StandardCharsets.UTF_8), projectTitle)
        }

        // 2. Legacy EasyEDA Pro v1/v2/v3 (.epro): contains PCB/*.epcb + FOOTPRINT/*.efoo + project.json
        val epcbEntries = entries.entries.filter { it.key.endsWith(".epcb", ignoreCase = true) }
        if (epcbEntries.isNotEmpty()) {
            return parseLegacyEproZip(entries, epcbEntries.first().key, fallbackName)
        }

        throw IllegalArgumentException("未在压缩包中找到嘉立创 PCB 数据（需要 .epro2 / .epro 文件）")
    }

    // =========================================================================
    // Modern .epro2 (*.epru) Parser
    // =========================================================================

    private fun parseEpruText(epruText: String, projectTitle: String): PcbBoard {
        var currentDocType: String? = null
        var currentDocUuid = ""

        val devices = LinkedHashMap<String, DeviceInfo>()
        val fpTitles = LinkedHashMap<String, String>()
        val fpPads = LinkedHashMap<String, MutableList<PcbPad>>()
        val fpPolys = LinkedHashMap<String, MutableList<PcbPolyline>>()

        val rawComps = LinkedHashMap<String, RawComp>()
        val compAttrs = LinkedHashMap<String, MutableMap<String, Map<String, Any?>>>()
        val boardOutlines = ArrayList<PcbPolyline>()
        val boardPolylines = ArrayList<PcbPolyline>()
        val traces = ArrayList<PcbTrace>()
        val vias = ArrayList<PcbVia>()
        val silkTexts = ArrayList<PcbSilkText>()
        var pcbTitle = projectTitle

        for (rawLine in epruText.lineSequence()) {
            val line = rawLine.trim().trimEnd('|')
            val sep = line.indexOf("||")
            if (sep <= 0) continue
            val header = SimpleJson.asObject(runCatching { SimpleJson.parse(line.substring(0, sep)) }.getOrNull())
                ?: continue
            val payload = runCatching { SimpleJson.parse(line.substring(sep + 2)) }.getOrNull() ?: continue
            val recType = SimpleJson.asString(header["type"]) ?: continue

            if (recType == "DOCHEAD") {
                val obj = SimpleJson.asObject(payload) ?: continue
                currentDocType = SimpleJson.asString(obj["docType"])
                currentDocUuid = SimpleJson.asString(obj["uuid"]).orEmpty()
                continue
            }

            when (currentDocType) {
                "DEVICE" -> {
                    if (recType == "META") {
                        val obj = SimpleJson.asObject(payload) ?: continue
                        devices[currentDocUuid] = extractDeviceInfo(currentDocUuid, obj)
                    }
                }
                "FOOTPRINT" -> {
                    val obj = SimpleJson.asObject(payload) ?: continue
                    when (recType) {
                        "META" -> {
                            fpTitles[currentDocUuid] = SimpleJson.asString(obj["title"]).orEmpty()
                        }
                        "PAD" -> {
                            parseEpruPad(obj)?.let { pad ->
                                fpPads.getOrPut(currentDocUuid) { ArrayList() }.add(pad)
                            }
                        }
                        "POLY" -> {
                            val layerId = SimpleJson.asInt(obj["layerId"]) ?: 3
                            if (layerId in setOf(1, 2, 3, 4, 11, 12, 13, 48, 49)) {
                                val width = SimpleJson.asFloat(obj["width"]) ?: 6f
                                val pts = flattenPathTokens(SimpleJson.asList(obj["path"]).orEmpty())
                                if (pts.size >= 2) {
                                    fpPolys.getOrPut(currentDocUuid) { ArrayList() }
                                        .add(PcbPolyline(layerId, width, pts, filled = false))
                                }
                            }
                        }
                        "FILL" -> {
                            val layerId = SimpleJson.asInt(obj["layerId"]) ?: 3
                            if (layerId in setOf(1, 2, 3, 4, 48, 49)) {
                                val width = SimpleJson.asFloat(obj["width"]) ?: 2f
                                SimpleJson.asList(obj["path"]).orEmpty().forEach { sub ->
                                    val pts = flattenPathTokens(SimpleJson.asList(sub).orEmpty())
                                    if (pts.size >= 2) {
                                        fpPolys.getOrPut(currentDocUuid) { ArrayList() }
                                            .add(PcbPolyline(layerId, width, pts, filled = true))
                                    }
                                }
                            }
                        }
                    }
                }
                "PCB" -> {
                    val obj = SimpleJson.asObject(payload) ?: continue
                    when (recType) {
                        "META" -> {
                            SimpleJson.asString(obj["title"])?.takeIf { it.isNotBlank() }?.let { pcbTitle = it }
                        }
                        "COMPONENT" -> {
                            val id = SimpleJson.asString(header["id"]) ?: continue
                            rawComps[id] = RawComp(
                                id = id,
                                layerId = SimpleJson.asInt(obj["layerId"]) ?: 1,
                                xMil = SimpleJson.asFloat(obj["x"]) ?: 0f,
                                yMil = SimpleJson.asFloat(obj["y"]) ?: 0f,
                                angleDeg = SimpleJson.asFloat(obj["angle"]) ?: 0f,
                                attrs = SimpleJson.asObject(obj["attrs"]).orEmpty()
                            )
                        }
                        "ATTR" -> {
                            val parentId = SimpleJson.asString(obj["parentId"]) ?: continue
                            val key = SimpleJson.asString(obj["key"]) ?: continue
                            compAttrs.getOrPut(parentId) { LinkedHashMap() }[key] = obj
                        }
                        "LINE" -> {
                            val layerId = SimpleJson.asInt(obj["layerId"]) ?: 1
                            traces.add(
                                PcbTrace(
                                    layerId = layerId,
                                    netName = SimpleJson.asString(obj["netName"]).orEmpty(),
                                    x1Mil = SimpleJson.asFloat(obj["startX"]) ?: 0f,
                                    y1Mil = SimpleJson.asFloat(obj["startY"]) ?: 0f,
                                    x2Mil = SimpleJson.asFloat(obj["endX"]) ?: 0f,
                                    y2Mil = SimpleJson.asFloat(obj["endY"]) ?: 0f,
                                    widthMil = SimpleJson.asFloat(obj["width"]) ?: 8f
                                )
                            )
                        }
                        "VIA" -> {
                            vias.add(
                                PcbVia(
                                    netName = SimpleJson.asString(obj["netName"]).orEmpty(),
                                    xMil = SimpleJson.asFloat(obj["centerX"]) ?: 0f,
                                    yMil = SimpleJson.asFloat(obj["centerY"]) ?: 0f,
                                    holeDiaMil = SimpleJson.asFloat(obj["holeDiameter"]) ?: 12f,
                                    viaDiaMil = SimpleJson.asFloat(obj["viaDiameter"]) ?: 24f
                                )
                            )
                        }
                        "POLY" -> {
                            val layerId = SimpleJson.asInt(obj["layerId"]) ?: 11
                            val width = SimpleJson.asFloat(obj["width"]) ?: 10f
                            val pts = flattenPathTokens(SimpleJson.asList(obj["path"]).orEmpty())
                            if (pts.size >= 2) {
                                val poly = PcbPolyline(layerId, width, pts, filled = false)
                                if (layerId == 11) boardOutlines.add(poly) else boardPolylines.add(poly)
                            }
                        }
                        "STRING" -> {
                            val text = SimpleJson.asString(obj["text"]).orEmpty()
                            if (text.isNotBlank()) {
                                silkTexts.add(
                                    PcbSilkText(
                                        layerId = SimpleJson.asInt(obj["layerId"]) ?: 3,
                                        xMil = SimpleJson.asFloat(obj["x"]) ?: 0f,
                                        yMil = SimpleJson.asFloat(obj["y"]) ?: 0f,
                                        text = text,
                                        fontSizeMil = SimpleJson.asFloat(obj["fontSize"]) ?: 32f,
                                        angleDeg = SimpleJson.asFloat(obj["angle"]) ?: 0f
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }

        val footprints = LinkedHashMap<String, PcbFootprint>()
        val allFpIds = (fpTitles.keys + fpPads.keys + fpPolys.keys)
        for (uid in allFpIds) {
            footprints[uid] = PcbFootprint(
                uuid = uid,
                title = fpTitles[uid].orEmpty(),
                pads = fpPads[uid].orEmpty(),
                polylines = fpPolys[uid].orEmpty()
            )
        }

        val components = assembleComponents(rawComps, compAttrs, devices, footprints)
        val bounds = computeBoardBounds(boardOutlines, traces, vias, components, footprints)
        val finalTitle = when {
            pcbTitle.isBlank() || pcbTitle.equals(projectTitle, ignoreCase = true) -> projectTitle
            projectTitle.isBlank() || pcbTitle.startsWith(projectTitle, ignoreCase = true) -> pcbTitle
            else -> "$projectTitle · $pcbTitle"
        }
        return PcbBoard(
            title = finalTitle,
            sourceFormat = "epro2",
            bounds = bounds,
            boardOutlines = boardOutlines,
            boardPolylines = boardPolylines,
            traces = traces,
            vias = vias,
            silkTexts = silkTexts,
            footprints = footprints,
            components = components
        )
    }

    private fun extractDeviceInfo(uuid: String, meta: Map<String, Any?>): DeviceInfo {
        val title = SimpleJson.asString(meta["title"]).orEmpty()
        val attrs = SimpleJson.asObject(meta["attributes"]).orEmpty()
        val mp = firstNonBlank(
            SimpleJson.asString(attrs["Manufacturer Part"]),
            SimpleJson.asString(attrs["Manufacturer Part Number"]),
            title
        )
        val lcsc = firstNonBlank(
            SimpleJson.asString(attrs["Supplier Part"]),
            SimpleJson.asString(attrs["LCSC Part"]),
            SimpleJson.asString(attrs["LCSC"])
        )
        val fp = firstNonBlank(
            SimpleJson.asString(attrs["Supplier Footprint"]),
            SimpleJson.asString(attrs["Footprint"]),
            SimpleJson.asString(attrs["Package"])
        )
        val desc = firstNonBlank(
            SimpleJson.asString(attrs["LCSC Part Name"]),
            SimpleJson.asString(attrs["Description"]),
            SimpleJson.asString(attrs["Value"])
        )
        val valueText = firstNonBlank(
            SimpleJson.asString(attrs["Value"]),
            SimpleJson.asString(attrs["Name"]),
            title
        )
        return DeviceInfo(
            uuid = uuid,
            title = title,
            pm = mp,
            lcscCode = lcsc,
            footprintName = fp,
            description = desc,
            valueText = valueText
        )
    }

    private fun parseEpruPad(obj: Map<String, Any?>): PcbPad? {
        val defPad = SimpleJson.asObject(obj["defaultPad"]) ?: return null
        val typeStr = SimpleJson.asString(defPad["padType"]).orEmpty().uppercase()
        val shape = when (typeStr) {
            "ROUND", "ELLIPSE" -> PcbPadShape.ROUND
            "OVAL" -> PcbPadShape.OVAL
            "POLYGON", "POLY" -> PcbPadShape.POLY
            else -> PcbPadShape.RECT
        }
        val w = SimpleJson.asFloat(defPad["width"]) ?: SimpleJson.asFloat(defPad["diameter"]) ?: 20f
        val h = SimpleJson.asFloat(defPad["height"]) ?: SimpleJson.asFloat(defPad["diameter"]) ?: w
        val radius = SimpleJson.asFloat(defPad["radius"]) ?: 0f
        val holeObj = SimpleJson.asObject(obj["hole"])
        val holeDia = holeObj?.let {
            SimpleJson.asFloat(it["diameter"]) ?: SimpleJson.asFloat(it["width"])
        } ?: 0f

        return PcbPad(
            num = SimpleJson.asString(obj["num"]).orEmpty(),
            layerId = SimpleJson.asInt(obj["layerId"]) ?: 1,
            xMil = SimpleJson.asFloat(obj["centerX"]) ?: 0f,
            yMil = SimpleJson.asFloat(obj["centerY"]) ?: 0f,
            widthMil = w,
            heightMil = h,
            angleDeg = SimpleJson.asFloat(obj["padAngle"]) ?: 0f,
            shape = shape,
            cornerRadiusMil = radius,
            holeDiaMil = holeDia
        )
    }

    // =========================================================================
    // Legacy EasyEDA Pro v1/v2/v3 (.epro / .epcb / .efoo) Parser
    // =========================================================================

    private fun parseLegacyEproZip(
        entries: Map<String, ByteArray>,
        epcbPath: String,
        fallbackName: String
    ): PcbBoard {
        val projectObj = entries["project.json"]?.let { bytes ->
            SimpleJson.asObject(runCatching { SimpleJson.parse(bytes.toString(StandardCharsets.UTF_8)) }.getOrNull())
        }.orEmpty()

        val projectTitle = SimpleJson.asString(projectObj["title"])?.takeIf { it.isNotBlank() }
            ?: fallbackName

        // Parse devices from project.json
        val devices = LinkedHashMap<String, DeviceInfo>()
        SimpleJson.asObject(projectObj["devices"]).orEmpty().forEach { (uuid, raw) ->
            val obj = SimpleJson.asObject(raw) ?: return@forEach
            devices[uuid] = extractDeviceInfo(uuid, obj)
        }

        // Parse footprints from FOOTPRINT/*.efoo
        val fpTitles = LinkedHashMap<String, String>()
        SimpleJson.asObject(projectObj["footprints"]).orEmpty().forEach { (uuid, raw) ->
            val obj = SimpleJson.asObject(raw) ?: return@forEach
            fpTitles[uuid] = SimpleJson.asString(obj["title"]).orEmpty()
        }

        val footprints = LinkedHashMap<String, PcbFootprint>()
        entries.entries.filter { it.key.endsWith(".efoo", ignoreCase = true) }.forEach { (path, bytes) ->
            val uuid = path.substringAfterLast('/').substringBeforeLast('.')
            val parsed = parseLegacyEfooText(uuid, fpTitles[uuid].orEmpty(), bytes.toString(StandardCharsets.UTF_8))
            footprints[uuid] = parsed
        }

        val epcbText = entries[epcbPath]?.toString(StandardCharsets.UTF_8).orEmpty()
        return parseLegacyEpcbText(epcbText, projectTitle, devices, footprints)
    }

    private fun parseLegacyEpcbStandalone(epcbText: String, fallbackName: String): PcbBoard =
        parseLegacyEpcbText(epcbText, fallbackName, emptyMap(), emptyMap())

    private fun parseLegacyEfooText(uuid: String, fallbackTitle: String, text: String): PcbFootprint {
        val pads = ArrayList<PcbPad>()
        val polylines = ArrayList<PcbPolyline>()
        var title = fallbackTitle

        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (!line.startsWith("[")) continue
            val arr = SimpleJson.asList(runCatching { SimpleJson.parse(line) }.getOrNull()) ?: continue
            val kind = SimpleJson.asString(arr.firstOrNull()) ?: continue
            when (kind) {
                "HEAD" -> {
                    val obj = SimpleJson.asObject(arr.getOrNull(1))
                    SimpleJson.asString(obj?.get("title"))?.takeIf { it.isNotBlank() }?.let { title = it }
                }
                "PAD" -> {
                    // ["PAD", id, locked, net, layerId, num, x, y, rot, holeArr, shapeArr, ...]
                    val layerId = SimpleJson.asInt(arr.getOrNull(4)) ?: 1
                    val num = SimpleJson.asString(arr.getOrNull(5)).orEmpty()
                    val x = SimpleJson.asFloat(arr.getOrNull(6)) ?: 0f
                    val y = SimpleJson.asFloat(arr.getOrNull(7)) ?: 0f
                    val rot = SimpleJson.asFloat(arr.getOrNull(8)) ?: 0f
                    val holeList = SimpleJson.asList(arr.getOrNull(9))
                    val holeDia = holeList?.let { SimpleJson.asFloat(it.getOrNull(1)) } ?: 0f
                    val shapeList = SimpleJson.asList(arr.getOrNull(10))
                    val shapeKind = SimpleJson.asString(shapeList?.getOrNull(0)).orEmpty().uppercase()
                    val shape = when (shapeKind) {
                        "ELLIPSE", "ROUND" -> PcbPadShape.ROUND
                        "OVAL" -> PcbPadShape.OVAL
                        "POLY", "POLYGON" -> PcbPadShape.POLY
                        else -> PcbPadShape.RECT
                    }
                    val w = SimpleJson.asFloat(shapeList?.getOrNull(1)) ?: 20f
                    val h = SimpleJson.asFloat(shapeList?.getOrNull(2)) ?: w
                    val r = SimpleJson.asFloat(shapeList?.getOrNull(3)) ?: 0f
                    pads.add(PcbPad(num, layerId, x, y, w, h, rot, shape, r, holeDia))
                }
                "POLY" -> {
                    // ["POLY", id, locked, net, layerId, width, [path...], ...]
                    val layerId = SimpleJson.asInt(arr.getOrNull(4)) ?: 3
                    if (layerId in setOf(1, 2, 3, 4, 11, 12, 13, 48, 49)) {
                        val width = SimpleJson.asFloat(arr.getOrNull(5)) ?: 6f
                        val pts = flattenPathTokens(SimpleJson.asList(arr.getOrNull(6)).orEmpty())
                        if (pts.size >= 2) polylines.add(PcbPolyline(layerId, width, pts, filled = false))
                    }
                }
                "LINE" -> {
                    // ["LINE", id, locked, net, layerId, x1, y1, x2, y2, width, ...]
                    val layerId = SimpleJson.asInt(arr.getOrNull(4)) ?: 3
                    if (layerId in setOf(1, 2, 3, 4, 11, 12, 13, 48, 49)) {
                        val x1 = SimpleJson.asFloat(arr.getOrNull(5)) ?: 0f
                        val y1 = SimpleJson.asFloat(arr.getOrNull(6)) ?: 0f
                        val x2 = SimpleJson.asFloat(arr.getOrNull(7)) ?: 0f
                        val y2 = SimpleJson.asFloat(arr.getOrNull(8)) ?: 0f
                        val width = SimpleJson.asFloat(arr.getOrNull(9)) ?: 6f
                        polylines.add(PcbPolyline(layerId, width, listOf(PcbPoint(x1, y1), PcbPoint(x2, y2)), filled = false))
                    }
                }
                "FILL" -> {
                    val layerId = SimpleJson.asInt(arr.getOrNull(4)) ?: 3
                    if (layerId in setOf(1, 2, 3, 4, 48, 49)) {
                        val width = SimpleJson.asFloat(arr.getOrNull(5)) ?: 2f
                        val pathsList = SimpleJson.asList(arr.getOrNull(7)) ?: SimpleJson.asList(arr.getOrNull(6))
                        pathsList.orEmpty().forEach { sub ->
                            val pts = flattenPathTokens(SimpleJson.asList(sub).orEmpty())
                            if (pts.size >= 2) polylines.add(PcbPolyline(layerId, width, pts, filled = true))
                        }
                    }
                }
            }
        }
        return PcbFootprint(uuid = uuid, title = title, pads = pads, polylines = polylines)
    }

    private fun parseLegacyEpcbText(
        text: String,
        projectTitle: String,
        devices: Map<String, DeviceInfo>,
        footprints: Map<String, PcbFootprint>
    ): PcbBoard {
        val rawComps = LinkedHashMap<String, RawComp>()
        val compAttrs = LinkedHashMap<String, MutableMap<String, Map<String, Any?>>>()
        val boardOutlines = ArrayList<PcbPolyline>()
        val boardPolylines = ArrayList<PcbPolyline>()
        val traces = ArrayList<PcbTrace>()
        val vias = ArrayList<PcbVia>()
        val silkTexts = ArrayList<PcbSilkText>()

        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (!line.startsWith("[")) continue
            val arr = SimpleJson.asList(runCatching { SimpleJson.parse(line) }.getOrNull()) ?: continue
            val kind = SimpleJson.asString(arr.firstOrNull()) ?: continue

            when (kind) {
                "COMPONENT" -> {
                    // Legacy format: ["COMPONENT", id, locked, layerId, x, y, rot, {attrs}, ...]
                    val id = SimpleJson.asString(arr.getOrNull(1)) ?: continue
                    val attrsIdx = arr.indexOfFirst { it is Map<*, *> }
                    val (layerId, x, y, rot) = if (attrsIdx >= 6) {
                        listOf(
                            SimpleJson.asInt(arr[attrsIdx - 4]) ?: 1,
                            SimpleJson.asFloat(arr[attrsIdx - 3]) ?: 0f,
                            SimpleJson.asFloat(arr[attrsIdx - 2]) ?: 0f,
                            SimpleJson.asFloat(arr[attrsIdx - 1]) ?: 0f
                        )
                    } else {
                        listOf(
                            SimpleJson.asInt(arr.getOrNull(3)) ?: 1,
                            SimpleJson.asFloat(arr.getOrNull(4)) ?: 0f,
                            SimpleJson.asFloat(arr.getOrNull(5)) ?: 0f,
                            SimpleJson.asFloat(arr.getOrNull(6)) ?: 0f
                        )
                    }
                    val attrsObj = if (attrsIdx >= 0) SimpleJson.asObject(arr[attrsIdx]).orEmpty() else emptyMap()
                    rawComps[id] = RawComp(
                        id = id,
                        layerId = (layerId as Number).toInt(),
                        xMil = (x as Number).toFloat(),
                        yMil = (y as Number).toFloat(),
                        angleDeg = (rot as Number).toFloat(),
                        attrs = attrsObj
                    )
                }
                "ATTR" -> {
                    // Legacy format: ["ATTR", id, locked, parentId, layerId, x, y, key, value, ...]
                    val parentId = SimpleJson.asString(arr.getOrNull(3)) ?: continue
                    val x = SimpleJson.asFloat(arr.getOrNull(5))
                    val y = SimpleJson.asFloat(arr.getOrNull(6))
                    val key = SimpleJson.asString(arr.getOrNull(7)) ?: continue
                    val value = SimpleJson.asString(arr.getOrNull(8)).orEmpty()
                    compAttrs.getOrPut(parentId) { LinkedHashMap() }[key] = mapOf(
                        "x" to x,
                        "y" to y,
                        "value" to value
                    )
                }
                "LINE" -> {
                    // ["LINE", id, locked, net, layerId, x1, y1, x2, y2, width, ...]
                    val net = SimpleJson.asString(arr.getOrNull(3)).orEmpty()
                    val layerId = SimpleJson.asInt(arr.getOrNull(4)) ?: 1
                    val x1 = SimpleJson.asFloat(arr.getOrNull(5)) ?: 0f
                    val y1 = SimpleJson.asFloat(arr.getOrNull(6)) ?: 0f
                    val x2 = SimpleJson.asFloat(arr.getOrNull(7)) ?: 0f
                    val y2 = SimpleJson.asFloat(arr.getOrNull(8)) ?: 0f
                    val w = SimpleJson.asFloat(arr.getOrNull(9)) ?: 8f
                    if (layerId == 11) {
                        boardOutlines.add(PcbPolyline(11, w, listOf(PcbPoint(x1, y1), PcbPoint(x2, y2))))
                    } else {
                        traces.add(PcbTrace(layerId, net, x1, y1, x2, y2, w))
                    }
                }
                "VIA" -> {
                    // ["VIA", id, locked, net, layerId, x, y, holeDia, viaDia, ...]
                    val net = SimpleJson.asString(arr.getOrNull(3)).orEmpty()
                    val x = SimpleJson.asFloat(arr.getOrNull(5)) ?: 0f
                    val y = SimpleJson.asFloat(arr.getOrNull(6)) ?: 0f
                    val holeDia = SimpleJson.asFloat(arr.getOrNull(7)) ?: 12f
                    val viaDia = SimpleJson.asFloat(arr.getOrNull(8)) ?: 24f
                    vias.add(PcbVia(net, x, y, holeDia, viaDia))
                }
                "POLY" -> {
                    // ["POLY", id, locked, net, layerId, width, [path...], ...]
                    val layerId = SimpleJson.asInt(arr.getOrNull(4)) ?: 11
                    val w = SimpleJson.asFloat(arr.getOrNull(5)) ?: 10f
                    val pts = flattenPathTokens(SimpleJson.asList(arr.getOrNull(6)).orEmpty())
                    if (pts.size >= 2) {
                        val poly = PcbPolyline(layerId, w, pts)
                        if (layerId == 11) boardOutlines.add(poly) else boardPolylines.add(poly)
                    }
                }
                "STRING" -> {
                    // ["STRING", id, locked, layerId, x, y, text, font, fontSize, ...]
                    val layerId = SimpleJson.asInt(arr.getOrNull(3)) ?: 3
                    val x = SimpleJson.asFloat(arr.getOrNull(4)) ?: 0f
                    val y = SimpleJson.asFloat(arr.getOrNull(5)) ?: 0f
                    val txt = SimpleJson.asString(arr.getOrNull(6)).orEmpty()
                    val fontSize = SimpleJson.asFloat(arr.getOrNull(8)) ?: 32f
                    if (txt.isNotBlank()) {
                        silkTexts.add(PcbSilkText(layerId, x, y, txt, fontSize))
                    }
                }
            }
        }

        val components = assembleComponents(rawComps, compAttrs, devices, footprints)
        val bounds = computeBoardBounds(boardOutlines, traces, vias, components, footprints)
        return PcbBoard(
            title = projectTitle,
            sourceFormat = "epro",
            bounds = bounds,
            boardOutlines = boardOutlines,
            boardPolylines = boardPolylines,
            traces = traces,
            vias = vias,
            silkTexts = silkTexts,
            footprints = footprints,
            components = components
        )
    }

    // =========================================================================
    // Shared Component Assembly & Path / Arc Flattening Helpers
    // =========================================================================

    private fun assembleComponents(
        rawComps: Map<String, RawComp>,
        compAttrs: Map<String, Map<String, Map<String, Any?>>>,
        devices: Map<String, DeviceInfo>,
        footprints: Map<String, PcbFootprint>
    ): List<PcbComponent> {
        val result = ArrayList<PcbComponent>(rawComps.size)
        for ((cid, rc) in rawComps) {
            val aMap = compAttrs[cid].orEmpty()
            val desObj = aMap["Designator"]
            val designator = firstNonBlank(
                SimpleJson.asString(desObj?.get("value")),
                SimpleJson.asString(rc.attrs["Designator"]),
                SimpleJson.asString(rc.attrs["Unique ID"]),
                "P?"
            )
            val fpUuid = firstNonBlank(
                SimpleJson.asString(aMap["Footprint"]?.get("value")),
                SimpleJson.asString(rc.attrs["Footprint"])
            )
            var devUuid = firstNonBlank(
                SimpleJson.asString(aMap["Device"]?.get("value")),
                SimpleJson.asString(rc.attrs["Device"])
            )
            // Fallback: DeviceName JSON inside component.attrs (common in .epro2)
            var fallbackDevName = ""
            SimpleJson.asString(rc.attrs["DeviceName"])?.let { rawDev ->
                val parsed = SimpleJson.asObject(runCatching { SimpleJson.parse(rawDev) }.getOrNull())
                if (parsed != null) {
                    if (devUuid.isEmpty()) devUuid = SimpleJson.asString(parsed["uuid"]).orEmpty()
                    fallbackDevName = SimpleJson.asString(parsed["name"]).orEmpty()
                }
            }

            val dev = devices[devUuid]
            val fpTitle = firstNonBlank(
                dev?.footprintName,
                footprints[fpUuid]?.title,
                SimpleJson.asString(aMap["Supplier Footprint"]?.get("value")),
                SimpleJson.asString(rc.attrs["Supplier Footprint"])
            )
            val pm = firstNonBlank(
                dev?.pm,
                SimpleJson.asString(aMap["Manufacturer Part"]?.get("value")),
                SimpleJson.asString(rc.attrs["Manufacturer Part"]),
                fallbackDevName,
                SimpleJson.asString(aMap["Name"]?.get("value")),
                SimpleJson.asString(aMap["Value"]?.get("value"))
            )
            val lcsc = firstNonBlank(
                dev?.lcscCode,
                SimpleJson.asString(aMap["Supplier Part"]?.get("value")),
                SimpleJson.asString(rc.attrs["Supplier Part"])
            )
            val desc = firstNonBlank(
                dev?.description,
                SimpleJson.asString(aMap["Description"]?.get("value")),
                SimpleJson.asString(aMap["Value"]?.get("value"))
            )
            val valText = firstNonBlank(
                SimpleJson.asString(aMap["Value"]?.get("value")),
                SimpleJson.asString(aMap["Name"]?.get("value")),
                dev?.valueText
            )

            result.add(
                PcbComponent(
                    id = cid,
                    designator = designator,
                    layerId = rc.layerId,
                    xMil = rc.xMil,
                    yMil = rc.yMil,
                    angleDeg = rc.angleDeg,
                    footprintUuid = fpUuid,
                    footprintName = fpTitle,
                    deviceUuid = devUuid,
                    pm = pm,
                    lcscCode = lcsc,
                    description = desc,
                    valueText = valText,
                    designatorXMil = SimpleJson.asFloat(desObj?.get("x")),
                    designatorYMil = SimpleJson.asFloat(desObj?.get("y"))
                )
            )
        }
        return result
    }

    /**
     * Flattens EasyEDA Pro path tokens into smooth polylines:
     * - `["CIRCLE", cx, cy, r]` -> 16-segment closed circle
     * - `[x0, y0, "L", x1, y1, x2, y2, "ARC", sweepDeg, x3, y3, ...]`
     */
    internal fun flattenPathTokens(tokens: List<Any?>): List<PcbPoint> {
        if (tokens.isEmpty()) return emptyList()
        val firstCmd = SimpleJson.asString(tokens[0])?.uppercase()
        if (firstCmd == "CIRCLE" && tokens.size >= 4) {
            val cx = SimpleJson.asFloat(tokens[1]) ?: 0f
            val cy = SimpleJson.asFloat(tokens[2]) ?: 0f
            val r = SimpleJson.asFloat(tokens[3]) ?: 1f
            val segs = 16
            return List(segs + 1) { i ->
                val a = 2.0 * PI * i / segs
                PcbPoint((cx + r * cos(a)).toFloat(), (cy + r * sin(a)).toFloat())
            }
        }
        if (firstCmd == "R" && tokens.size >= 5) {
            val x = SimpleJson.asFloat(tokens[1]) ?: 0f
            val y = SimpleJson.asFloat(tokens[2]) ?: 0f
            val w = SimpleJson.asFloat(tokens[3]) ?: 0f
            val h = SimpleJson.asFloat(tokens[4]) ?: 0f
            return listOf(
                PcbPoint(x, y), PcbPoint(x + w, y),
                PcbPoint(x + w, y + h), PcbPoint(x, y + h), PcbPoint(x, y)
            )
        }

        val pts = ArrayList<PcbPoint>()
        var i = 0
        var mode = "L"
        // Leading coordinate pair before first command
        if (tokens.size >= 2 && tokens[0] is Number && tokens[1] is Number) {
            pts.add(PcbPoint((tokens[0] as Number).toFloat(), (tokens[1] as Number).toFloat()))
            i = 2
        }

        while (i < tokens.size) {
            val tok = tokens[i]
            if (tok is String) {
                mode = tok.uppercase()
                i++
                continue
            }
            when (mode) {
                "ARC" -> {
                    if (i + 2 < tokens.size && tokens[i] is Number && tokens[i + 1] is Number && tokens[i + 2] is Number) {
                        val sweepDeg = (tokens[i] as Number).toDouble()
                        val endX = (tokens[i + 1] as Number).toFloat()
                        val endY = (tokens[i + 2] as Number).toFloat()
                        val start = pts.lastOrNull()
                        if (start != null) {
                            appendArcPoints(pts, start.x, start.y, endX, endY, sweepDeg)
                        } else {
                            pts.add(PcbPoint(endX, endY))
                        }
                        i += 3
                        mode = "L"
                    } else {
                        i++
                    }
                }
                else -> {
                    if (i + 1 < tokens.size && tokens[i] is Number && tokens[i + 1] is Number) {
                        pts.add(PcbPoint((tokens[i] as Number).toFloat(), (tokens[i + 1] as Number).toFloat()))
                        i += 2
                    } else {
                        i++
                    }
                }
            }
        }
        return pts
    }

    /**
     * EasyEDA Pro `"ARC", sweepDeg, endX, endY`:
     * Connects `(x1, y1)` to `(x2, y2)` with central angle `sweepDeg` (positive = CCW, negative = CW).
     */
    private fun appendArcPoints(
        out: MutableList<PcbPoint>,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        sweepDeg: Double
    ) {
        if (abs(sweepDeg) < 0.5 || abs(sweepDeg) >= 359.5) {
            out.add(PcbPoint(x2, y2))
            return
        }
        val dx = (x2 - x1).toDouble()
        val dy = (y2 - y1).toDouble()
        val chord = hypot(dx, dy)
        if (chord < 1e-4) {
            out.add(PcbPoint(x2, y2))
            return
        }
        val sweepRad = Math.toRadians(sweepDeg)
        val halfAngle = sweepRad / 2.0
        val tanHalf = tan(halfAngle)
        if (abs(tanHalf) < 1e-6) {
            out.add(PcbPoint(x2, y2))
            return
        }
        val midX = (x1 + x2) / 2.0
        val midY = (y1 + y2) / 2.0
        val distToCenter = (chord / 2.0) / tanHalf
        // Left-hand perpendicular unit vector (-dy/chord, dx/chord)
        val cx = midX - (dy / chord) * distToCenter
        val cy = midY + (dx / chord) * distToCenter
        val r = hypot(x1 - cx, y1 - cy)
        val startAngle = atan2(y1 - cy, x1 - cx)
        val steps = max(4, (abs(sweepDeg) / 12.0).toInt().coerceAtMost(24))
        for (s in 1..steps) {
            val a = startAngle + sweepRad * (s.toDouble() / steps)
            out.add(PcbPoint((cx + r * cos(a)).toFloat(), (cy + r * sin(a)).toFloat()))
        }
    }

    private fun computeBoardBounds(
        outlines: List<PcbPolyline>,
        traces: List<PcbTrace>,
        vias: List<PcbVia>,
        components: List<PcbComponent>,
        footprints: Map<String, PcbFootprint>
    ): PcbBoundsMil {
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY

        fun include(x: Float, y: Float) {
            minX = min(minX, x); minY = min(minY, y)
            maxX = max(maxX, x); maxY = max(maxY, y)
        }

        // Prefer board outline bounds when present
        outlines.forEach { poly -> poly.points.forEach { include(it.x, it.y) } }

        if (!minX.isFinite()) {
            traces.forEach { include(it.x1Mil, it.y1Mil); include(it.x2Mil, it.y2Mil) }
            vias.forEach { include(it.xMil, it.yMil) }
            components.forEach { comp ->
                include(comp.xMil, comp.yMil)
                footprints[comp.footprintUuid]?.pads?.forEach { pad ->
                    include(comp.xMil + pad.xMil, comp.yMil + pad.yMil)
                }
            }
        }

        if (!minX.isFinite()) return PcbBoundsMil(0f, 0f, 1000f, 1000f)
        return PcbBoundsMil(minX, minY, maxX, maxY)
    }

    private fun firstNonBlank(vararg values: String?): String =
        values.firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty()
}
