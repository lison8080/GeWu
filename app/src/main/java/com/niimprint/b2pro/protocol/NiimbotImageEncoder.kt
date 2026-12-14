package com.niimprint.b2pro.protocol

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.ceil
import kotlin.math.roundToInt

enum class DitherMode(val labelZh: String) {
    THRESHOLD("锐利黑白"),
    FLOYD_STEINBERG("照片抖动"),
    ATKINSON("精致抖动"),
    GRAYSCALE_16("B2 Pro 灰度")
}

data class EncodedPrintPage(
    val rows: Int,
    val cols: Int,
    val pageColor: PageColorType,
    val packets: List<NiimbotPacket>
)

object NiimbotImageEncoder {

    /**
     * Converts an ARGB Bitmap into thermal-ready Niimbot row packets.
     * Supports 1-bit monochrome (Threshold / Floyd-Steinberg / Atkinson) and B2 Pro native 16-level Grayscale.
     */
    fun encodeBitmap(
        source: Bitmap,
        direction: PrintDirection,
        ditherMode: DitherMode,
        threshold: Int = 148,
        supportsGrayscale: Boolean = true,
        mirrorHorizontal: Boolean = false
    ): EncodedPrintPage {
        val useGrayscale = ditherMode == DitherMode.GRAYSCALE_16 && supportsGrayscale
        val pageColor = if (useGrayscale) PageColorType.GRAYSCALE else PageColorType.SINGLE_COLOR

        val srcW = source.width
        val srcH = source.height
        val pixels = IntArray(srcW * srcH)
        source.getPixels(pixels, 0, srcW, 0, 0, srcW, srcH)

        // Effective print dimensions after direction rotation
        val origCols = if (direction == PrintDirection.LEFT) srcH else srcW
        val rows = if (direction == PrintDirection.LEFT) srcW else srcH
        val cols = ceil(origCols / 8.0).toInt() * 8

        // Build luminance grid (0 = black, 255 = white), alpha composited onto white
        val lum = FloatArray(rows * cols) { 255f }
        for (r in 0 until rows) {
            for (c in 0 until origCols) {
                val srcCol = if (mirrorHorizontal) (origCols - 1 - c) else c
                val px = if (direction == PrintDirection.LEFT) {
                    val sx = r
                    val sy = srcH - 1 - srcCol
                    pixels[sy * srcW + sx]
                } else {
                    pixels[r * srcW + srcCol]
                }
                val a = Color.alpha(px) / 255f
                val red = Color.red(px) * a + 255f * (1f - a)
                val green = Color.green(px) * a + 255f * (1f - a)
                val blue = Color.blue(px) * a + 255f * (1f - a)
                lum[r * cols + c] = 0.299f * red + 0.587f * green + 0.114f * blue
            }
        }

        return if (useGrayscale) {
            encodeGrayscaleRows(lum, rows, cols)
        } else {
            val binary = binarize(lum, rows, cols, ditherMode, threshold)
            encodeMonoRows(binary, rows, cols)
        }
    }

    /**
     * Generates a preview Bitmap showing the exact thermal output (1-bit dithered or 16-level grayscale).
     */
    fun createThermalPreview(
        source: Bitmap,
        ditherMode: DitherMode,
        threshold: Int = 148
    ): Bitmap {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        val lum = FloatArray(w * h)
        for (i in pixels.indices) {
            val px = pixels[i]
            val a = Color.alpha(px) / 255f
            val r = Color.red(px) * a + 255f * (1f - a)
            val g = Color.green(px) * a + 255f * (1f - a)
            val b = Color.blue(px) * a + 255f * (1f - a)
            lum[i] = 0.299f * r + 0.587f * g + 0.114f * b
        }

        val outPixels = IntArray(w * h)
        if (ditherMode == DitherMode.GRAYSCALE_16) {
            for (i in lum.indices) {
                val level = ((1f - lum[i] / 255f) * 15f).roundToInt().coerceIn(0, 15)
                val gray = (255 - level * 17).coerceIn(0, 255)
                outPixels[i] = Color.rgb(gray, gray, gray)
            }
        } else {
            val bits = binarize(lum, h, w, ditherMode, threshold)
            for (i in bits.indices) {
                outPixels[i] = if (bits[i]) Color.BLACK else Color.WHITE
            }
        }

        return Bitmap.createBitmap(outPixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun binarize(
        lum: FloatArray,
        rows: Int,
        cols: Int,
        mode: DitherMode,
        threshold: Int
    ): BooleanArray {
        val out = BooleanArray(rows * cols)
        when (mode) {
            DitherMode.THRESHOLD, DitherMode.GRAYSCALE_16 -> {
                val t = threshold.toFloat()
                for (i in lum.indices) {
                    out[i] = lum[i] < t
                }
            }

            DitherMode.FLOYD_STEINBERG -> {
                val buf = lum.copyOf()
                val t = threshold.toFloat()
                for (y in 0 until rows) {
                    val rowOff = y * cols
                    for (x in 0 until cols) {
                        val idx = rowOff + x
                        val oldVal = buf[idx].coerceIn(0f, 255f)
                        val isBlack = oldVal < t
                        out[idx] = isBlack
                        val newVal = if (isBlack) 0f else 255f
                        val err = oldVal - newVal
                        if (x + 1 < cols) buf[idx + 1] += err * (7f / 16f)
                        if (y + 1 < rows) {
                            val nextRow = (y + 1) * cols
                            if (x - 1 >= 0) buf[nextRow + x - 1] += err * (3f / 16f)
                            buf[nextRow + x] += err * (5f / 16f)
                            if (x + 1 < cols) buf[nextRow + x + 1] += err * (1f / 16f)
                        }
                    }
                }
            }

            DitherMode.ATKINSON -> {
                val buf = lum.copyOf()
                val t = threshold.toFloat()
                for (y in 0 until rows) {
                    val rowOff = y * cols
                    for (x in 0 until cols) {
                        val idx = rowOff + x
                        val oldVal = buf[idx].coerceIn(0f, 255f)
                        val isBlack = oldVal < t
                        out[idx] = isBlack
                        val newVal = if (isBlack) 0f else 255f
                        val err = (oldVal - newVal) / 8f
                        if (x + 1 < cols) buf[idx + 1] += err
                        if (x + 2 < cols) buf[idx + 2] += err
                        if (y + 1 < rows) {
                            val r1 = (y + 1) * cols
                            if (x - 1 >= 0) buf[r1 + x - 1] += err
                            buf[r1 + x] += err
                            if (x + 1 < cols) buf[r1 + x + 1] += err
                        }
                        if (y + 2 < rows) {
                            buf[(y + 2) * cols + x] += err
                        }
                    }
                }
            }
        }
        return out
    }

    private fun encodeMonoRows(binary: BooleanArray, rows: Int, cols: Int): EncodedPrintPage {
        val stride = cols / 8
        val packets = ArrayList<NiimbotPacket>(rows)

        var r = 0
        while (r < rows) {
            val rowBytes = ByteArray(stride)
            var blackCount = 0
            val base = r * cols
            for (byteIdx in 0 until stride) {
                var b = 0
                for (bit in 0 until 8) {
                    if (binary[base + byteIdx * 8 + bit]) {
                        b = b or (1 shl (7 - bit))
                        blackCount++
                    }
                }
                rowBytes[byteIdx] = b.toByte()
            }

            // Run-length collapse consecutive identical rows (max 200)
            var run = 1
            while (r + run < rows && run < 200) {
                val nextBase = (r + run) * cols
                var identical = true
                for (c in 0 until cols) {
                    if (binary[base + c] != binary[nextBase + c]) {
                        identical = false
                        break
                    }
                }
                if (!identical) break
                run++
            }

            if (blackCount == 0) {
                packets.add(NiimbotPacketFactory.printEmptyRow(r, run))
            } else {
                packets.add(NiimbotPacketFactory.printBitmapRow(r, run, rowBytes, blackCount))
            }
            r += run
        }

        return EncodedPrintPage(
            rows = rows,
            cols = cols,
            pageColor = PageColorType.SINGLE_COLOR,
            packets = packets
        )
    }

    private fun encodeGrayscaleRows(lum: FloatArray, rows: Int, cols: Int): EncodedPrintPage {
        val packedStride = cols / 2
        val rowData = Array(rows) { ByteArray(packedStride) }
        val rowNonEmpty = BooleanArray(rows)

        for (r in 0 until rows) {
            val base = r * cols
            val arr = rowData[r]
            var hasInk = false
            for (pair in 0 until packedStride) {
                val l1 = ((1f - lum[base + pair * 2] / 255f) * 15f).roundToInt().coerceIn(0, 15)
                val l2 = ((1f - lum[base + pair * 2 + 1] / 255f) * 15f).roundToInt().coerceIn(0, 15)
                if (l1 != 0 || l2 != 0) hasInk = true
                arr[pair] = ((l1 shl 4) or l2).toByte()
            }
            rowNonEmpty[r] = hasInk
        }

        val packets = ArrayList<NiimbotPacket>(rows)
        var r = 0
        while (r < rows) {
            var run = 1
            while (r + run < rows && run < 200) {
                if (rowNonEmpty[r] != rowNonEmpty[r + run]) break
                if (rowNonEmpty[r] && !rowData[r].contentEquals(rowData[r + run])) break
                run++
            }
            if (!rowNonEmpty[r]) {
                packets.add(NiimbotPacketFactory.printGrayEmptyRow(r, run))
            } else {
                packets.add(NiimbotPacketFactory.printGrayRow(r, run, rowData[r]))
            }
            r += run
        }

        return EncodedPrintPage(
            rows = rows,
            cols = cols,
            pageColor = PageColorType.GRAYSCALE,
            packets = packets
        )
    }
}
