package com.niimprint.b2pro.model

import com.niimprint.b2pro.protocol.DitherMode
import java.util.UUID

data class LabelSizePreset(
    val title: String,
    val widthMm: Float,
    val heightMm: Float,
    val subtitle: String
) {
    companion object {
        val ALL = listOf(
            LabelSizePreset("50 × 30 mm", 50f, 30f, "B2 Pro 经典通用"),
            LabelSizePreset("40 × 30 mm", 40f, 30f, "商品标牌 / 收纳"),
            LabelSizePreset("40 × 20 mm", 40f, 20f, "价格 / 日期短签"),
            LabelSizePreset("50 × 50 mm", 50f, 50f, "方形二维码 / 卡片"),
            LabelSizePreset("50 × 80 mm", 50f, 80f, "快递 / 资产详情"),
            LabelSizePreset("40 × 60 mm", 40f, 60f, "竖版食品 / 药品"),
            LabelSizePreset("30 × 20 mm", 30f, 20f, "小件分类贴"),
            LabelSizePreset("48 × 25 mm", 48f, 25f, "满幅打印头宽度")
        )
    }
}

enum class TextAlignMode(val labelZh: String) {
    LEFT("左对齐"),
    CENTER("居中"),
    RIGHT("右对齐")
}

enum class BarcodeFormat(val labelZh: String) {
    CODE_128("Code 128"),
    EAN_13("EAN-13"),
    CODE_39("Code 39")
}

enum class QrEccLevel(val labelZh: String, val formatBits: Int) {
    L("L (7%)", 1),
    M("M (15%)", 0),
    Q("Q (25%)", 3),
    H("H (30%)", 2)
}

enum class ShapeKind(val labelZh: String) {
    RECT("矩形框"),
    ROUND_RECT("圆角框"),
    CIRCLE("圆形"),
    LINE("实线"),
    DASHED_LINE("虚线")
}

enum class LabelIconKind(val key: String, val labelZh: String) {
    HOME("home", "居家"),
    BOX("box", "收纳"),
    PRICE("price", "价格"),
    WIFI("wifi", "Wi-Fi"),
    PHONE("phone", "电话"),
    LOCATION("location", "地址"),
    WARNING("warning", "注意"),
    FRAGILE("fragile", "易碎"),
    CLOCK("clock", "保质期"),
    LEAF("leaf", "有机"),
    HEART("heart", "喜欢"),
    STAR("star", "星标"),
    CHECK("check", "合格"),
    UP_ARROW("up", "向上");

    companion object {
        fun fromKey(key: String): LabelIconKind = entries.firstOrNull { it.key == key } ?: HOME
    }
}

sealed interface LabelElement {
    val id: String
    val xMm: Float
    val yMm: Float
    val wMm: Float
    val hMm: Float
    val rotationDeg: Int

    fun moveTo(x: Float, y: Float): LabelElement
    fun resizeTo(w: Float, h: Float): LabelElement
    fun rotateBy90(): LabelElement
    fun duplicate(): LabelElement
}

data class TextElement(
    override val id: String = UUID.randomUUID().toString(),
    override val xMm: Float = 3f,
    override val yMm: Float = 3f,
    override val wMm: Float = 32f,
    override val hMm: Float = 9f,
    override val rotationDeg: Int = 0,
    val text: String = "双击或下方编辑文本",
    val fontSizePt: Float = 11f,
    val bold: Boolean = true,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val inverted: Boolean = false,
    val align: TextAlignMode = TextAlignMode.LEFT
) : LabelElement {
    override fun moveTo(x: Float, y: Float) = copy(xMm = x, yMm = y)
    override fun resizeTo(w: Float, h: Float) = copy(wMm = w.coerceAtLeast(4f), hMm = h.coerceAtLeast(3f))
    override fun rotateBy90() = copy(rotationDeg = (rotationDeg + 90) % 360)
    override fun duplicate() = copy(id = UUID.randomUUID().toString(), xMm = xMm + 2f, yMm = yMm + 2f)
}

data class QrCodeElement(
    override val id: String = UUID.randomUUID().toString(),
    override val xMm: Float = 31f,
    override val yMm: Float = 6f,
    override val wMm: Float = 16f,
    override val hMm: Float = 16f,
    override val rotationDeg: Int = 0,
    val content: String = "https://niim.blue",
    val eccLevel: QrEccLevel = QrEccLevel.M,
    val centerLabel: String = "",
    val centerLabelRotationDeg: Int = 0
) : LabelElement {
    override fun moveTo(x: Float, y: Float) = copy(xMm = x, yMm = y)
    override fun resizeTo(w: Float, h: Float): LabelElement {
        val dw = kotlin.math.abs(w - wMm)
        val dh = kotlin.math.abs(h - hMm)
        val side = (if (dw >= dh) w else h).coerceAtLeast(5f)
        return copy(wMm = side, hMm = side)
    }
    override fun rotateBy90() = copy(rotationDeg = (rotationDeg + 90) % 360)
    override fun duplicate() = copy(id = UUID.randomUUID().toString(), xMm = xMm + 2f, yMm = yMm + 2f)
}

data class BarcodeElement(
    override val id: String = UUID.randomUUID().toString(),
    override val xMm: Float = 4f,
    override val yMm: Float = 15f,
    override val wMm: Float = 40f,
    override val hMm: Float = 11f,
    override val rotationDeg: Int = 0,
    val content: String = "690123456789",
    val format: BarcodeFormat = BarcodeFormat.CODE_128,
    val showText: Boolean = true
) : LabelElement {
    override fun moveTo(x: Float, y: Float) = copy(xMm = x, yMm = y)
    override fun resizeTo(w: Float, h: Float) = copy(wMm = w.coerceAtLeast(12f), hMm = h.coerceAtLeast(6f))
    override fun rotateBy90() = copy(rotationDeg = (rotationDeg + 90) % 360)
    override fun duplicate() = copy(id = UUID.randomUUID().toString(), xMm = xMm + 2f, yMm = yMm + 2f)
}

data class ImageElement(
    override val id: String = UUID.randomUUID().toString(),
    override val xMm: Float = 4f,
    override val yMm: Float = 4f,
    override val wMm: Float = 22f,
    override val hMm: Float = 22f,
    override val rotationDeg: Int = 0,
    val imageBase64: String,
    val ditherMode: DitherMode = DitherMode.FLOYD_STEINBERG,
    val threshold: Int = 148
) : LabelElement {
    override fun moveTo(x: Float, y: Float) = copy(xMm = x, yMm = y)
    override fun resizeTo(w: Float, h: Float) = copy(wMm = w.coerceAtLeast(5f), hMm = h.coerceAtLeast(5f))
    override fun rotateBy90() = copy(rotationDeg = (rotationDeg + 90) % 360)
    override fun duplicate() = copy(id = UUID.randomUUID().toString(), xMm = xMm + 2f, yMm = yMm + 2f)
}

data class ShapeElement(
    override val id: String = UUID.randomUUID().toString(),
    override val xMm: Float = 2f,
    override val yMm: Float = 2f,
    override val wMm: Float = 46f,
    override val hMm: Float = 26f,
    override val rotationDeg: Int = 0,
    val kind: ShapeKind = ShapeKind.ROUND_RECT,
    val strokeWidthMm: Float = 0.4f,
    val filled: Boolean = false
) : LabelElement {
    override fun moveTo(x: Float, y: Float) = copy(xMm = x, yMm = y)
    override fun resizeTo(w: Float, h: Float) = copy(
        wMm = w.coerceAtLeast(3f),
        hMm = if (kind == ShapeKind.LINE || kind == ShapeKind.DASHED_LINE) h.coerceAtLeast(1.5f) else h.coerceAtLeast(3f)
    )
    override fun rotateBy90() = copy(rotationDeg = (rotationDeg + 90) % 360)
    override fun duplicate() = copy(id = UUID.randomUUID().toString(), xMm = xMm + 2f, yMm = yMm + 2f)
}

data class IconElement(
    override val id: String = UUID.randomUUID().toString(),
    override val xMm: Float = 4f,
    override val yMm: Float = 4f,
    override val wMm: Float = 8f,
    override val hMm: Float = 8f,
    override val rotationDeg: Int = 0,
    val icon: LabelIconKind = LabelIconKind.BOX
) : LabelElement {
    override fun moveTo(x: Float, y: Float) = copy(xMm = x, yMm = y)
    override fun resizeTo(w: Float, h: Float): LabelElement {
        val dw = kotlin.math.abs(w - wMm)
        val dh = kotlin.math.abs(h - hMm)
        val side = (if (dw >= dh) w else h).coerceAtLeast(4f)
        return copy(wMm = side, hMm = side)
    }
    override fun rotateBy90() = copy(rotationDeg = (rotationDeg + 90) % 360)
    override fun duplicate() = copy(id = UUID.randomUUID().toString(), xMm = xMm + 2f, yMm = yMm + 2f)
}

data class TableElement(
    override val id: String = UUID.randomUUID().toString(),
    override val xMm: Float = 2.5f,
    override val yMm: Float = 3f,
    override val wMm: Float = 45f,
    override val hMm: Float = 24f,
    override val rotationDeg: Int = 0,
    val rows: Int = 3,
    val cols: Int = 2,
    val cells: List<String> = listOf("品名", "示例物品", "规格", "50×30mm", "日期", "2026-12-13"),
    val headerBold: Boolean = true,
    val fontSizePt: Float = 8f,
    val borderWidthMm: Float = 0.28f
) : LabelElement {
    override fun moveTo(x: Float, y: Float) = copy(xMm = x, yMm = y)
    override fun resizeTo(w: Float, h: Float) = copy(wMm = w.coerceAtLeast(12f), hMm = h.coerceAtLeast(8f))
    override fun rotateBy90() = copy(rotationDeg = (rotationDeg + 90) % 360)
    override fun duplicate() = copy(id = UUID.randomUUID().toString(), xMm = xMm + 2f, yMm = yMm + 2f)

    fun cellText(r: Int, c: Int): String {
        val idx = r * cols + c
        return cells.getOrElse(idx) { "" }
    }

    fun withCell(r: Int, c: Int, value: String): TableElement {
        val total = rows * cols
        val mutable = MutableList(total) { idx -> cells.getOrElse(idx) { "" } }
        val idx = r * cols + c
        if (idx in 0 until total) mutable[idx] = value
        return copy(cells = mutable)
    }

    fun withGridSize(newRows: Int, newCols: Int): TableElement {
        val rCount = newRows.coerceIn(1, 6)
        val cCount = newCols.coerceIn(1, 4)
        val next = MutableList(rCount * cCount) { "" }
        for (r in 0 until minOf(rows, rCount)) {
            for (c in 0 until minOf(cols, cCount)) {
                next[r * cCount + c] = cellText(r, c)
            }
        }
        return copy(rows = rCount, cols = cCount, cells = next)
    }
}

data class LabelDocument(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "未命名标签",
    val widthMm: Float = 50f,
    val heightMm: Float = 30f,
    val dpi: Int = 300,
    val elements: List<LabelElement> = emptyList(),
    val category: String = "自定义",
    val updatedAt: Long = System.currentTimeMillis()
)

object BatchVariableResolver {
    fun resolve(doc: LabelDocument, vars: Map<String, String>): LabelDocument {
        if (vars.isEmpty()) return doc
        fun subst(raw: String): String {
            var out = raw
            for ((k, v) in vars) {
                out = out.replace(k, v)
            }
            return out
        }
        return doc.copy(
            elements = doc.elements.map { el ->
                when (el) {
                    is TextElement -> el.copy(text = subst(el.text))
                    is QrCodeElement -> el.copy(content = subst(el.content))
                    is BarcodeElement -> el.copy(content = subst(el.content))
                    is TableElement -> el.copy(cells = el.cells.map(::subst))
                    else -> el
                }
            }
        )
    }
}
