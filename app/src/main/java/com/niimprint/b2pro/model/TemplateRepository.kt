package com.niimprint.b2pro.model

import android.content.Context
import com.niimprint.b2pro.protocol.DitherMode
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class TemplateRepository(context: Context) {

    private val storageFile = File(context.filesDir, "user_templates_v1.json")

    fun loadUserTemplates(): List<LabelDocument> {
        if (!storageFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(storageFile.readText())
            (0 until arr.length()).map { docFromJson(arr.getJSONObject(it)) }
        }.getOrElse { emptyList() }
    }

    fun saveUserTemplate(doc: LabelDocument): List<LabelDocument> {
        val current = loadUserTemplates().toMutableList()
        val updated = doc.copy(updatedAt = System.currentTimeMillis())
        val idx = current.indexOfFirst { it.id == updated.id }
        if (idx >= 0) {
            current[idx] = updated
        } else {
            current.add(0, updated)
        }
        persist(current)
        return current
    }

    fun deleteUserTemplate(id: String): List<LabelDocument> {
        val next = loadUserTemplates().filterNot { it.id == id }
        persist(next)
        return next
    }

    fun replaceAllUserTemplates(list: List<LabelDocument>): List<LabelDocument> {
        persist(list)
        return list
    }

    private fun persist(list: List<LabelDocument>) {
        val arr = JSONArray()
        list.forEach { arr.put(docToJson(it)) }
        storageFile.writeText(arr.toString())
    }

    companion object {
        fun todayString(): String = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())

        fun builtInPresets(): List<LabelDocument> {
            val blank = LabelDocument(
                id = "preset_blank",
                name = "空白模板",
                widthMm = 40f,
                heightMm = 30f,
                dpi = 300,
                category = "自由创作 · 40×30",
                elements = emptyList()
            )
            return listOf(blank)
        }
    }

    private fun docToJson(doc: LabelDocument): JSONObject {
        val els = JSONArray()
        doc.elements.forEach { el -> els.put(elementToJson(el)) }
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
        val elements = (0 until arr.length()).mapNotNull { elementFromJson(arr.getJSONObject(it)) }
        return LabelDocument(
            id = obj.optString("id"),
            name = obj.optString("name", "未命名标签"),
            widthMm = obj.optDouble("widthMm", 50.0).toFloat(),
            heightMm = obj.optDouble("heightMm", 30.0).toFloat(),
            dpi = obj.optInt("dpi", 300),
            category = obj.optString("category", "自定义"),
            updatedAt = obj.optLong("updatedAt", System.currentTimeMillis()),
            elements = elements
        )
    }

    private fun elementToJson(el: LabelElement): JSONObject = JSONObject().apply {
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

    private fun elementFromJson(o: JSONObject): LabelElement? {
        val id = o.optString("id")
        val x = o.optDouble("xMm").toFloat()
        val y = o.optDouble("yMm").toFloat()
        val w = o.optDouble("wMm").toFloat()
        val h = o.optDouble("hMm").toFloat()
        val rot = o.optInt("rotationDeg", 0)
        return when (o.optString("type")) {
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
                val arr = o.optJSONArray("cells") ?: JSONArray()
                val cells = (0 until arr.length()).map { arr.optString(it) }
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
}
