package com.niimprint.b2pro.render

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Base64
import com.niimprint.b2pro.model.BarcodeElement
import com.niimprint.b2pro.model.IconElement
import com.niimprint.b2pro.model.ImageElement
import com.niimprint.b2pro.model.LabelDocument
import com.niimprint.b2pro.model.LabelElement
import com.niimprint.b2pro.model.LabelIconKind
import com.niimprint.b2pro.model.QrCodeElement
import com.niimprint.b2pro.model.ShapeElement
import com.niimprint.b2pro.model.ShapeKind
import com.niimprint.b2pro.model.TableElement
import com.niimprint.b2pro.model.TextAlignMode
import com.niimprint.b2pro.model.TextElement
import com.niimprint.b2pro.protocol.DitherMode
import com.niimprint.b2pro.protocol.NiimbotImageEncoder
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt

object LabelRenderer {

    private const val MM_PER_INCH = 25.4f

    /**
     * Renders a LabelDocument at full print DPI (300 DPI for B2 Pro).
     * Clamps width cleanly to printheadMaxPx (576px for B2 Pro) while keeping crisp aspect ratio.
     */
    fun renderForPrint(
        doc: LabelDocument,
        dpi: Int = doc.dpi,
        printheadMaxPx: Int = 576
    ): Bitmap {
        val rawW = (doc.widthMm * dpi / MM_PER_INCH).roundToInt().coerceAtLeast(32)
        val rawH = (doc.heightMm * dpi / MM_PER_INCH).roundToInt().coerceAtLeast(32)
        val scale = if (rawW > printheadMaxPx) printheadMaxPx.toFloat() / rawW.toFloat() else 1f
        val widthPx = (ceil((rawW * scale) / 8.0).toInt() * 8).coerceAtMost(printheadMaxPx)
        val heightPx = (rawH * scale).roundToInt().coerceAtLeast(24)
        val pxPerMmX = widthPx / doc.widthMm
        val pxPerMmY = heightPx / doc.heightMm

        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)

        for (element in doc.elements) {
            drawElement(canvas, element, pxPerMmX, pxPerMmY, dpi * scale)
        }
        return bitmap
    }

    /**
     * Renders a sharp screen preview bitmap (at targetWidthPx) optionally showing simulated thermal dithering.
     */
    fun renderPreview(
        doc: LabelDocument,
        targetWidthPx: Int = 640,
        simulateThermal: Boolean = false,
        ditherMode: DitherMode = DitherMode.THRESHOLD,
        threshold: Int = 148
    ): Bitmap {
        val widthPx = targetWidthPx.coerceAtLeast(120)
        val heightPx = (widthPx * (doc.heightMm / doc.widthMm)).roundToInt().coerceAtLeast(60)
        val pxPerMmX = widthPx / doc.widthMm
        val pxPerMmY = heightPx / doc.heightMm
        val effectiveDpi = pxPerMmX * MM_PER_INCH

        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)

        for (element in doc.elements) {
            drawElement(canvas, element, pxPerMmX, pxPerMmY, effectiveDpi)
        }
        return if (simulateThermal) {
            NiimbotImageEncoder.createThermalPreview(bitmap, ditherMode, threshold)
        } else {
            bitmap
        }
    }

    private fun drawElement(
        canvas: Canvas,
        el: LabelElement,
        pxPerMmX: Float,
        pxPerMmY: Float,
        effectiveDpi: Float
    ) {
        val left = el.xMm * pxPerMmX
        val top = el.yMm * pxPerMmY
        val w = el.wMm * pxPerMmX
        val h = el.hMm * pxPerMmY

        canvas.save()
        canvas.translate(left + w / 2f, top + h / 2f)
        if (el.rotationDeg != 0) {
            canvas.rotate(el.rotationDeg.toFloat())
        }
        canvas.translate(-w / 2f, -h / 2f)

        when (el) {
            is TextElement -> drawText(canvas, el, w, h, effectiveDpi)
            is QrCodeElement -> drawQr(canvas, el, w, h)
            is BarcodeElement -> drawBarcode(canvas, el, w, h, effectiveDpi)
            is ImageElement -> drawImage(canvas, el, w, h)
            is ShapeElement -> drawShape(canvas, el, w, h, pxPerMmX)
            is IconElement -> drawIcon(canvas, el, w, h)
            is TableElement -> drawTable(canvas, el, w, h, pxPerMmX, effectiveDpi)
        }

        canvas.restore()
    }

    private fun drawText(canvas: Canvas, el: TextElement, w: Float, h: Float, dpi: Float) {
        val textPx = (el.fontSizePt * dpi / 72f).coerceAtLeast(8f)
        val pad = if (el.inverted) textPx * 0.28f else 0f

        if (el.inverted) {
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                style = Paint.Style.FILL
            }
            val radius = min(w, h) * 0.2f
            canvas.drawRoundRect(RectF(0f, 0f, w, h), radius, radius, bgPaint)
        }

        val style = when {
            el.bold && el.italic -> Typeface.BOLD_ITALIC
            el.bold -> Typeface.BOLD
            el.italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (el.inverted) Color.WHITE else Color.BLACK
            textSize = textPx
            typeface = Typeface.create(Typeface.SANS_SERIF, style)
            isUnderlineText = el.underline
        }

        val layoutAlign = when (el.align) {
            TextAlignMode.LEFT -> Layout.Alignment.ALIGN_NORMAL
            TextAlignMode.CENTER -> Layout.Alignment.ALIGN_CENTER
            TextAlignMode.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
        }

        val availW = (w - pad * 2f).roundToInt().coerceAtLeast(8)
        val availH = (h - pad * 1.4f).coerceAtLeast(8f)
        fun buildLayout(): StaticLayout =
            StaticLayout.Builder.obtain(el.text, 0, el.text.length, paint, availW)
                .setAlignment(layoutAlign)
                .setIncludePad(false)
                .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
                .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
                .setLineSpacing(0f, 1.04f)
                .build()

        var layout = buildLayout()
        // Auto-shrink font slightly if wrapped text exceeds box height so it never clips or bleeds into neighbor elements
        var shrinkSteps = 0
        while (layout.height > availH && paint.textSize > 6f && shrinkSteps < 10) {
            paint.textSize = (paint.textSize * 0.90f).coerceAtLeast(6f)
            layout = buildLayout()
            shrinkSteps++
        }

        canvas.save()
        canvas.clipRect(0f, 0f, w, h)
        val offsetY = ((h - layout.height) / 2f).coerceAtLeast(pad * 0.3f)
        canvas.translate(pad, offsetY)
        layout.draw(canvas)
        canvas.restore()
    }

    private fun drawQr(canvas: Canvas, el: QrCodeElement, w: Float, h: Float) {
        val hasCenterBadge = el.centerLabel.isNotBlank()
        // Automatically enforce ECC-H (30% recovery) whenever a center label overlays the QR code
        val effectiveEcc = if (hasCenterBadge) com.niimprint.b2pro.model.QrEccLevel.H else el.eccLevel
        val matrix = BarcodeQrEngine.encodeQr(el.content, effectiveEcc)
        val modules = matrix.size
        val side = min(w, h)
        val quiet = if (side <= 190f) 1 else 2
        val total = modules + quiet * 2
        val cell = floor(side / total).coerceAtLeast(1f)
        val drawSize = cell * total
        val startX = (w - drawSize) / 2f
        val startY = (h - drawSize) / 2f

        val paint = Paint().apply {
            color = Color.BLACK
            style = Paint.Style.FILL
            isAntiAlias = false
        }
        for (y in 0 until modules) {
            for (x in 0 until modules) {
                if (matrix[y][x]) {
                    val rx = startX + (x + quiet) * cell
                    val ry = startY + (y + quiet) * cell
                    canvas.drawRect(rx, ry, rx + cell, ry + cell, paint)
                }
            }
        }

        if (hasCenterBadge) {
            val label = el.centerLabel.trim()
            val qrCoreSize = cell * modules
            // Keep badge compact (~27%-31% of QR core) -> <9.5% area covered, safely inside ECC-H 30% budget!
            val badgeH = qrCoreSize * 0.27f
            val badgeW = when {
                label.length <= 2 -> qrCoreSize * 0.27f
                label.length == 3 -> qrCoreSize * 0.30f
                else -> qrCoreSize * 0.33f
            }
            val cx = w / 2f
            val cy = h / 2f
            canvas.save()
            if (el.centerLabelRotationDeg != 0) {
                canvas.rotate(el.centerLabelRotationDeg.toFloat(), cx, cy)
            }
            val rect = RectF(cx - badgeW / 2f, cy - badgeH / 2f, cx + badgeW / 2f, cy + badgeH / 2f)
            val corner = badgeH * 0.18f

            // Pure white halo pad clears covered modules cleanly
            val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.FILL
            }
            canvas.drawRoundRect(rect, corner, corner, whitePaint)

            // Thin crisp frame separating center badge from QR modules
            val borderStroke = (qrCoreSize * 0.015f).coerceAtLeast(1.2f)
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                style = Paint.Style.STROKE
                strokeWidth = borderStroke
            }
            val inset = borderStroke * 1.1f
            canvas.drawRoundRect(
                RectF(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset),
                corner * 0.8f,
                corner * 0.8f,
                borderPaint
            )

            // Auto-fit bold centered number text inside badge
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
                textSize = badgeH * 0.64f
            }
            val maxTextW = (badgeW - inset * 3.5f).coerceAtLeast(4f)
            val measured = textPaint.measureText(label)
            if (measured > maxTextW && measured > 0f) {
                textPaint.textSize = (textPaint.textSize * (maxTextW / measured)).coerceAtLeast(6f)
            }
            val fm = textPaint.fontMetrics
            val baseline = cy - (fm.ascent + fm.descent) / 2f
            canvas.drawText(label, cx, baseline, textPaint)
            canvas.restore()
        }
    }

    private fun drawBarcode(canvas: Canvas, el: BarcodeElement, w: Float, h: Float, dpi: Float) {
        val encoded = BarcodeQrEngine.encodeBarcode(el.content, el.format)
        val bars = encoded.bars
        if (bars.isEmpty()) return

        val textHeight = if (el.showText) (h * 0.26f).coerceIn(10f, dpi * 0.14f) else 0f
        val barHeight = (h - textHeight - if (el.showText) 2f else 0f).coerceAtLeast(8f)

        val moduleW = w / bars.size.toFloat()
        val paint = Paint().apply {
            color = Color.BLACK
            style = Paint.Style.FILL
            isAntiAlias = false
        }

        var i = 0
        while (i < bars.size) {
            if (bars[i]) {
                val start = i
                while (i < bars.size && bars[i]) i++
                val left = start * moduleW
                val right = i * moduleW
                canvas.drawRect(left, 0f, right, barHeight, paint)
            } else {
                i++
            }
        }

        if (el.showText) {
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = (textHeight * 0.85f).coerceAtLeast(8f)
                textAlign = Paint.Align.CENTER
                typeface = Typeface.MONOSPACE
            }
            val baseline = barHeight + textHeight * 0.88f
            canvas.drawText(encoded.displayText, w / 2f, baseline, textPaint)
        }
    }

    private fun drawImage(canvas: Canvas, el: ImageElement, w: Float, h: Float) {
        val decoded = decodeBase64Bitmap(el.imageBase64) ?: return
        val scaled = Bitmap.createScaledBitmap(
            decoded,
            w.roundToInt().coerceAtLeast(4),
            h.roundToInt().coerceAtLeast(4),
            true
        )
        val processed = NiimbotImageEncoder.createThermalPreview(scaled, el.ditherMode, el.threshold)
        canvas.drawBitmap(processed, 0f, 0f, null)
    }

    private fun drawShape(canvas: Canvas, el: ShapeElement, w: Float, h: Float, pxPerMm: Float) {
        val stroke = (el.strokeWidthMm * pxPerMm).coerceAtLeast(1.5f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            strokeWidth = stroke
            style = if (el.filled && el.kind != ShapeKind.LINE && el.kind != ShapeKind.DASHED_LINE) {
                Paint.Style.FILL
            } else {
                Paint.Style.STROKE
            }
            if (el.kind == ShapeKind.DASHED_LINE) {
                pathEffect = DashPathEffect(floatArrayOf(stroke * 4f, stroke * 2.5f), 0f)
            }
        }
        val half = stroke / 2f
        when (el.kind) {
            ShapeKind.RECT -> canvas.drawRect(half, half, w - half, h - half, paint)
            ShapeKind.ROUND_RECT -> {
                val r = min(w, h) * 0.14f
                canvas.drawRoundRect(RectF(half, half, w - half, h - half), r, r, paint)
            }
            ShapeKind.CIRCLE -> canvas.drawOval(RectF(half, half, w - half, h - half), paint)
            ShapeKind.LINE, ShapeKind.DASHED_LINE -> canvas.drawLine(0f, h / 2f, w, h / 2f, paint)
        }
    }

    private fun drawIcon(canvas: Canvas, el: IconElement, w: Float, h: Float) {
        val s = min(w, h)
        val ox = (w - s) / 2f
        val oy = (h - s) / 2f
        canvas.save()
        canvas.translate(ox, oy)
        val stroke = (s * 0.085f).coerceAtLeast(1.6f)
        val pStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = stroke
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val pFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.FILL
        }

        when (el.icon) {
            LabelIconKind.HOME -> {
                val roof = Path().apply {
                    moveTo(s * 0.12f, s * 0.5f)
                    lineTo(s * 0.5f, s * 0.15f)
                    lineTo(s * 0.88f, s * 0.5f)
                }
                canvas.drawPath(roof, pStroke)
                canvas.drawRect(s * 0.24f, s * 0.48f, s * 0.76f, s * 0.86f, pStroke)
                canvas.drawRect(s * 0.43f, s * 0.62f, s * 0.57f, s * 0.86f, pFill)
            }
            LabelIconKind.BOX -> {
                canvas.drawRoundRect(RectF(s * 0.14f, s * 0.22f, s * 0.86f, s * 0.84f), s * 0.08f, s * 0.08f, pStroke)
                canvas.drawLine(s * 0.14f, s * 0.42f, s * 0.86f, s * 0.42f, pStroke)
                canvas.drawLine(s * 0.38f, s * 0.56f, s * 0.62f, s * 0.56f, pStroke)
            }
            LabelIconKind.PRICE -> {
                val p = Path().apply {
                    moveTo(s * 0.16f, s * 0.46f)
                    lineTo(s * 0.52f, s * 0.12f)
                    lineTo(s * 0.86f, s * 0.12f)
                    lineTo(s * 0.86f, s * 0.46f)
                    lineTo(s * 0.50f, s * 0.86f)
                    close()
                }
                canvas.drawPath(p, pStroke)
                canvas.drawCircle(s * 0.68f, s * 0.30f, s * 0.065f, pFill)
            }
            LabelIconKind.WIFI -> {
                canvas.drawArc(RectF(s * 0.10f, s * 0.24f, s * 0.90f, s * 1.04f), 225f, 90f, false, pStroke)
                canvas.drawArc(RectF(s * 0.25f, s * 0.40f, s * 0.75f, s * 0.90f), 225f, 90f, false, pStroke)
                canvas.drawCircle(s * 0.50f, s * 0.78f, s * 0.075f, pFill)
            }
            LabelIconKind.PHONE -> {
                canvas.drawRoundRect(RectF(s * 0.26f, s * 0.10f, s * 0.74f, s * 0.90f), s * 0.10f, s * 0.10f, pStroke)
                canvas.drawLine(s * 0.42f, s * 0.22f, s * 0.58f, s * 0.22f, pStroke)
                canvas.drawCircle(s * 0.50f, s * 0.78f, s * 0.045f, pFill)
            }
            LabelIconKind.LOCATION -> {
                val pin = Path().apply {
                    moveTo(s * 0.50f, s * 0.88f)
                    cubicTo(s * 0.18f, s * 0.56f, s * 0.18f, s * 0.14f, s * 0.50f, s * 0.14f)
                    cubicTo(s * 0.82f, s * 0.14f, s * 0.82f, s * 0.56f, s * 0.50f, s * 0.88f)
                    close()
                }
                canvas.drawPath(pin, pStroke)
                canvas.drawCircle(s * 0.50f, s * 0.40f, s * 0.10f, pFill)
            }
            LabelIconKind.WARNING -> {
                val tri = Path().apply {
                    moveTo(s * 0.50f, s * 0.14f)
                    lineTo(s * 0.88f, s * 0.84f)
                    lineTo(s * 0.12f, s * 0.84f)
                    close()
                }
                canvas.drawPath(tri, pStroke)
                canvas.drawLine(s * 0.50f, s * 0.38f, s * 0.50f, s * 0.62f, pStroke)
                canvas.drawCircle(s * 0.50f, s * 0.73f, s * 0.045f, pFill)
            }
            LabelIconKind.FRAGILE -> {
                // Wine glass with crack
                val glass = Path().apply {
                    moveTo(s * 0.28f, s * 0.14f)
                    lineTo(s * 0.72f, s * 0.14f)
                    quadTo(s * 0.72f, s * 0.56f, s * 0.50f, s * 0.56f)
                    quadTo(s * 0.28f, s * 0.56f, s * 0.28f, s * 0.14f)
                }
                canvas.drawPath(glass, pStroke)
                canvas.drawLine(s * 0.50f, s * 0.56f, s * 0.50f, s * 0.84f, pStroke)
                canvas.drawLine(s * 0.32f, s * 0.84f, s * 0.68f, s * 0.84f, pStroke)
                val crack = Path().apply {
                    moveTo(s * 0.52f, s * 0.15f)
                    lineTo(s * 0.44f, s * 0.30f)
                    lineTo(s * 0.56f, s * 0.36f)
                    lineTo(s * 0.48f, s * 0.48f)
                }
                canvas.drawPath(crack, pStroke)
            }
            LabelIconKind.CLOCK -> {
                canvas.drawCircle(s * 0.50f, s * 0.50f, s * 0.37f, pStroke)
                canvas.drawLine(s * 0.50f, s * 0.50f, s * 0.50f, s * 0.28f, pStroke)
                canvas.drawLine(s * 0.50f, s * 0.50f, s * 0.68f, s * 0.56f, pStroke)
            }
            LabelIconKind.LEAF -> {
                val leaf = Path().apply {
                    moveTo(s * 0.20f, s * 0.80f)
                    quadTo(s * 0.20f, s * 0.20f, s * 0.82f, s * 0.18f)
                    quadTo(s * 0.80f, s * 0.80f, s * 0.20f, s * 0.80f)
                }
                canvas.drawPath(leaf, pStroke)
                canvas.drawLine(s * 0.20f, s * 0.80f, s * 0.68f, s * 0.32f, pStroke)
            }
            LabelIconKind.HEART -> {
                val heart = Path().apply {
                    moveTo(s * 0.50f, s * 0.84f)
                    cubicTo(s * 0.10f, s * 0.56f, s * 0.12f, s * 0.20f, s * 0.34f, s * 0.20f)
                    cubicTo(s * 0.44f, s * 0.20f, s * 0.50f, s * 0.28f, s * 0.50f, s * 0.34f)
                    cubicTo(s * 0.50f, s * 0.28f, s * 0.56f, s * 0.20f, s * 0.66f, s * 0.20f)
                    cubicTo(s * 0.88f, s * 0.20f, s * 0.90f, s * 0.56f, s * 0.50f, s * 0.84f)
                    close()
                }
                canvas.drawPath(heart, pFill)
            }
            LabelIconKind.STAR -> {
                val star = Path()
                for (i in 0 until 10) {
                    val rad = Math.toRadians((i * 36 - 90).toDouble())
                    val r = if (i % 2 == 0) s * 0.40f else s * 0.17f
                    val px = s * 0.50f + (r * kotlin.math.cos(rad)).toFloat()
                    val py = s * 0.50f + (r * kotlin.math.sin(rad)).toFloat()
                    if (i == 0) star.moveTo(px, py) else star.lineTo(px, py)
                }
                star.close()
                canvas.drawPath(star, pFill)
            }
            LabelIconKind.CHECK -> {
                canvas.drawCircle(s * 0.50f, s * 0.50f, s * 0.38f, pStroke)
                val tick = Path().apply {
                    moveTo(s * 0.30f, s * 0.52f)
                    lineTo(s * 0.45f, s * 0.66f)
                    lineTo(s * 0.72f, s * 0.36f)
                }
                canvas.drawPath(tick, pStroke)
            }
            LabelIconKind.UP_ARROW -> {
                canvas.drawLine(s * 0.50f, s * 0.84f, s * 0.50f, s * 0.18f, pStroke)
                val head = Path().apply {
                    moveTo(s * 0.24f, s * 0.44f)
                    lineTo(s * 0.50f, s * 0.18f)
                    lineTo(s * 0.76f, s * 0.44f)
                }
                canvas.drawPath(head, pStroke)
            }
        }
        canvas.restore()
    }

    private fun drawTable(
        canvas: Canvas,
        el: TableElement,
        w: Float,
        h: Float,
        pxPerMm: Float,
        dpi: Float
    ) {
        val stroke = (el.borderWidthMm * pxPerMm).coerceAtLeast(1.2f)
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = stroke
        }
        val cellW = w / el.cols.coerceAtLeast(1)
        val cellH = h / el.rows.coerceAtLeast(1)
        val half = stroke / 2f
        canvas.drawRect(half, half, w - half, h - half, borderPaint)

        for (r in 1 until el.rows) {
            canvas.drawLine(0f, r * cellH, w, r * cellH, borderPaint)
        }
        for (c in 1 until el.cols) {
            canvas.drawLine(c * cellW, 0f, c * cellW, h, borderPaint)
        }

        val textSizePx = (el.fontSizePt * dpi / 72f).coerceAtLeast(7f)
        val pad = stroke * 2.2f
        for (r in 0 until el.rows) {
            for (c in 0 until el.cols) {
                val txt = el.cellText(r, c)
                if (txt.isEmpty()) continue
                val isBold = el.headerBold && (r == 0 || c == 0)
                val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.BLACK
                    textSize = textSizePx
                    typeface = Typeface.create(Typeface.SANS_SERIF, if (isBold) Typeface.BOLD else Typeface.NORMAL)
                }
                val availW = (cellW - pad * 2).roundToInt().coerceAtLeast(6)
                val layout = StaticLayout.Builder.obtain(txt, 0, txt.length, tp, availW)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .setIncludePad(false)
                    .build()
                canvas.save()
                canvas.clipRect(c * cellW + 1f, r * cellH + 1f, (c + 1) * cellW - 1f, (r + 1) * cellH - 1f)
                val ty = r * cellH + ((cellH - layout.height) / 2f).coerceAtLeast(1f)
                canvas.translate(c * cellW + pad, ty)
                layout.draw(canvas)
                canvas.restore()
            }
        }
    }

    fun decodeBase64Bitmap(base64: String): Bitmap? {
        return runCatching {
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }.getOrNull()
    }
}
