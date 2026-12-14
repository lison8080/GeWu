package com.niimprint.b2pro.render

import com.niimprint.b2pro.model.BarcodeFormat
import com.niimprint.b2pro.model.QrEccLevel

/**
 * Pure Kotlin ISO-18004 QR Code & 1D Barcode (Code 128, EAN-13, Code 39) encoder.
 * Produces exact pixel matrices for razor-sharp 300 DPI thermal printing with zero external dependencies.
 */
object BarcodeQrEngine {

    // ========================== QR CODE (ISO 18004, Versions 1..10, Byte Mode UTF-8) ==========================

    private data class QrVersionSpec(
        val version: Int,
        val totalCodewords: Int,
        // Per ECC level (L, M, Q, H): Pair(ecCodewordsPerBlock, numBlocks)
        // Note: Simplified equal/two-group layout from ISO 18004 Table 9
        val blocksL: Pair<Int, Int>,
        val blocksM: Pair<Int, Int>,
        val blocksQ: Pair<Int, Int>,
        val blocksH: Pair<Int, Int>,
        val alignCenters: IntArray
    )

    // Standard ISO 18004 Table 9 parameters for Versions 1..10 (ecPerBlock to totalBlocks)
    private val QR_SPECS = arrayOf(
        QrVersionSpec(1, 26, 7 to 1, 10 to 1, 13 to 1, 17 to 1, intArrayOf()),
        QrVersionSpec(2, 44, 10 to 1, 16 to 1, 22 to 1, 28 to 1, intArrayOf(6, 18)),
        QrVersionSpec(3, 70, 15 to 1, 26 to 1, 18 to 2, 22 to 2, intArrayOf(6, 22)),
        QrVersionSpec(4, 100, 20 to 1, 18 to 2, 26 to 2, 16 to 4, intArrayOf(6, 26)),
        QrVersionSpec(5, 134, 26 to 1, 24 to 2, 18 to 4, 22 to 4, intArrayOf(6, 30)),
        QrVersionSpec(6, 172, 18 to 2, 16 to 4, 24 to 4, 28 to 4, intArrayOf(6, 34)),
        QrVersionSpec(7, 196, 20 to 2, 18 to 4, 18 to 6, 26 to 5, intArrayOf(6, 22, 38)),
        QrVersionSpec(8, 242, 24 to 2, 22 to 4, 22 to 6, 26 to 6, intArrayOf(6, 24, 42)),
        QrVersionSpec(9, 292, 30 to 2, 22 to 5, 20 to 8, 24 to 8, intArrayOf(6, 26, 46)),
        QrVersionSpec(10, 346, 18 to 4, 26 to 5, 24 to 8, 28 to 8, intArrayOf(6, 28, 50))
    )

    // GF(256) with primitive polynomial 0x11D
    private val GF_EXP = IntArray(512)
    private val GF_LOG = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            GF_EXP[i] = x
            GF_LOG[x] = i
            x = x shl 1
            if (x >= 256) x = x xor 0x11D
        }
        for (i in 255 until 512) {
            GF_EXP[i] = GF_EXP[i - 255]
        }
    }

    private fun gfMul(a: Int, b: Int): Int {
        if (a == 0 || b == 0) return 0
        return GF_EXP[GF_LOG[a] + GF_LOG[b]]
    }

    private fun rsGeneratorPoly(degree: Int): IntArray {
        var poly = intArrayOf(1)
        for (i in 0 until degree) {
            val next = IntArray(poly.size + 1)
            val factor = GF_EXP[i]
            for (j in poly.indices) {
                next[j] = next[j] xor poly[j]
                next[j + 1] = next[j + 1] xor gfMul(poly[j], factor)
            }
            poly = next
        }
        return poly
    }

    private fun rsComputeRemainder(data: ByteArray, ecLen: Int): ByteArray {
        val gen = rsGeneratorPoly(ecLen)
        val rem = IntArray(ecLen)
        for (b in data) {
            val factor = (b.toInt() and 0xFF) xor rem[0]
            System.arraycopy(rem, 1, rem, 0, ecLen - 1)
            rem[ecLen - 1] = 0
            if (factor != 0) {
                for (j in 0 until ecLen) {
                    rem[j] = rem[j] xor gfMul(gen[j + 1], factor)
                }
            }
        }
        return ByteArray(ecLen) { rem[it].toByte() }
    }

    fun encodeQr(text: String, ecc: QrEccLevel = QrEccLevel.M): Array<BooleanArray> {
        val payload = text.ifEmpty { " " }.toByteArray(Charsets.UTF_8)

        // Pick smallest version 1..10 that fits UTF-8 byte mode payload
        var chosenSpec: QrVersionSpec? = null
        var chosenEcc = ecc
        val eccOrder = listOf(ecc, QrEccLevel.M, QrEccLevel.L).distinct()

        outer@ for (candidateEcc in eccOrder) {
            for (spec in QR_SPECS) {
                val (ecPerBlock, numBlocks) = blocksFor(spec, candidateEcc)
                val dataCodewords = spec.totalCodewords - ecPerBlock * numBlocks
                val countBits = if (spec.version <= 9) 8 else 16
                val neededBits = 4 + countBits + payload.size * 8
                if (neededBits <= dataCodewords * 8) {
                    chosenSpec = spec
                    chosenEcc = candidateEcc
                    break@outer
                }
            }
        }

        val spec = chosenSpec ?: QR_SPECS.last()
        val (ecPerBlock, numBlocks) = blocksFor(spec, chosenEcc)
        val dataCodewords = spec.totalCodewords - ecPerBlock * numBlocks
        val countBits = if (spec.version <= 9) 8 else 16
        val maxBytes = ((dataCodewords * 8 - 4 - countBits) / 8).coerceAtLeast(1)
        val safePayload = if (payload.size > maxBytes) payload.copyOf(maxBytes) else payload

        // Build bitstream: mode 0100 (Byte), length, data, terminator, pad bytes
        val bits = ArrayList<Int>(dataCodewords * 8)
        appendBits(bits, 0b0100, 4)
        appendBits(bits, safePayload.size, countBits)
        for (b in safePayload) {
            appendBits(bits, b.toInt() and 0xFF, 8)
        }
        val capBits = dataCodewords * 8
        val term = minOf(4, capBits - bits.size)
        repeat(term) { bits.add(0) }
        while (bits.size % 8 != 0) bits.add(0)

        var padToggle = true
        while (bits.size < capBits) {
            appendBits(bits, if (padToggle) 0xEC else 0x11, 8)
            padToggle = !padToggle
        }

        val dataBytes = ByteArray(dataCodewords) { i ->
            var v = 0
            for (b in 0 until 8) v = (v shl 1) or bits[i * 8 + b]
            v.toByte()
        }

        // Split into blocks & interleave data + ECC codewords (ISO 18004 Section 8.6)
        val shortBlockLen = dataCodewords / numBlocks
        val numLongBlocks = dataCodewords % numBlocks
        val numShortBlocks = numBlocks - numLongBlocks

        val dataBlocks = ArrayList<ByteArray>(numBlocks)
        val ecBlocks = ArrayList<ByteArray>(numBlocks)
        var offset = 0
        for (i in 0 until numBlocks) {
            val len = shortBlockLen + if (i >= numShortBlocks) 1 else 0
            val block = dataBytes.copyOfRange(offset, offset + len)
            offset += len
            dataBlocks.add(block)
            ecBlocks.add(rsComputeRemainder(block, ecPerBlock))
        }

        val finalBytes = ArrayList<Byte>(spec.totalCodewords)
        val maxDataBlockLen = shortBlockLen + if (numLongBlocks > 0) 1 else 0
        for (i in 0 until maxDataBlockLen) {
            for (b in dataBlocks) {
                if (i < b.size) finalBytes.add(b[i])
            }
        }
        for (i in 0 until ecPerBlock) {
            for (e in ecBlocks) {
                finalBytes.add(e[i])
            }
        }

        // Build matrix
        val size = spec.version * 4 + 17
        val modules = Array(size) { BooleanArray(size) }
        val isFunction = Array(size) { BooleanArray(size) }

        fun setFunc(x: Int, y: Int, dark: Boolean) {
            if (x in 0 until size && y in 0 until size) {
                modules[y][x] = dark
                isFunction[y][x] = true
            }
        }

        // Timing patterns
        for (i in 0 until size) {
            setFunc(6, i, i % 2 == 0)
            setFunc(i, 6, i % 2 == 0)
        }

        // Finder patterns + separators
        fun drawFinder(cx: Int, cy: Int) {
            for (dy in -4..4) {
                for (dx in -4..4) {
                    val x = cx + dx
                    val y = cy + dy
                    if (x !in 0 until size || y !in 0 until size) continue
                    val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                    setFunc(x, y, dist != 2 && dist != 4)
                }
            }
        }
        drawFinder(3, 3)
        drawFinder(size - 4, 3)
        drawFinder(3, size - 4)

        // Alignment patterns
        val centers = spec.alignCenters
        for (cy in centers) {
            for (cx in centers) {
                if (isFunction[cy][cx]) continue
                for (dy in -2..2) {
                    for (dx in -2..2) {
                        val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                        setFunc(cx + dx, cy + dy, dist != 1)
                    }
                }
            }
        }

        // Reserve format info areas + dark module
        for (i in 0..8) {
            if (i != 6) {
                setFunc(8, i, false)
                setFunc(i, 8, false)
            }
        }
        for (i in 0..7) {
            setFunc(size - 1 - i, 8, false)
            setFunc(8, size - 1 - i, false)
        }
        setFunc(8, size - 8, true) // Dark module

        // Version info for versions >= 7
        if (spec.version >= 7) {
            var rem = spec.version
            repeat(12) { rem = (rem shl 1) xor ((rem ushr 11) * 0x1F25) }
            val vBits = (spec.version shl 12) or rem
            for (i in 0 until 18) {
                val dark = ((vBits ushr i) and 1) != 0
                val a = size - 11 + i % 3
                val b = i / 3
                setFunc(a, b, dark)
                setFunc(b, a, dark)
            }
        }

        // Place data bits in zigzag columns
        var bitIdx = 0
        val totalBits = finalBytes.size * 8
        var right = size - 1
        var upward = true
        while (right >= 1) {
            if (right == 6) right--
            for (vert in 0 until size) {
                val y = if (upward) size - 1 - vert else vert
                for (j in 0..1) {
                    val x = right - j
                    if (!isFunction[y][x]) {
                        val dark = if (bitIdx < totalBits) {
                            ((finalBytes[bitIdx / 8].toInt() ushr (7 - (bitIdx % 8))) and 1) != 0
                        } else {
                            false
                        }
                        modules[y][x] = dark
                        bitIdx++
                    }
                }
            }
            upward = !upward
            right -= 2
        }

        // Evaluate all 8 mask patterns and pick the lowest penalty
        var bestMask = 0
        var bestPenalty = Int.MAX_VALUE
        var bestMatrix = modules

        for (mask in 0 until 8) {
            val candidate = Array(size) { y -> modules[y].copyOf() }
            for (y in 0 until size) {
                for (x in 0 until size) {
                    if (!isFunction[y][x] && maskMatches(mask, x, y)) {
                        candidate[y][x] = !candidate[y][x]
                    }
                }
            }
            applyFormatBits(candidate, chosenEcc.formatBits, mask)
            val penalty = computePenalty(candidate)
            if (penalty < bestPenalty) {
                bestPenalty = penalty
                bestMask = mask
                bestMatrix = candidate
            }
        }

        // Ensure format bits match bestMask
        applyFormatBits(bestMatrix, chosenEcc.formatBits, bestMask)
        return bestMatrix
    }

    private fun blocksFor(spec: QrVersionSpec, ecc: QrEccLevel): Pair<Int, Int> = when (ecc) {
        QrEccLevel.L -> spec.blocksL
        QrEccLevel.M -> spec.blocksM
        QrEccLevel.Q -> spec.blocksQ
        QrEccLevel.H -> spec.blocksH
    }

    private fun appendBits(list: MutableList<Int>, value: Int, bitCount: Int) {
        for (i in bitCount - 1 downTo 0) {
            list.add((value ushr i) and 1)
        }
    }

    private fun maskMatches(mask: Int, x: Int, y: Int): Boolean = when (mask) {
        0 -> (x + y) % 2 == 0
        1 -> y % 2 == 0
        2 -> x % 3 == 0
        3 -> (x + y) % 3 == 0
        4 -> (y / 2 + x / 3) % 2 == 0
        5 -> (x * y) % 2 + (x * y) % 3 == 0
        6 -> ((x * y) % 2 + (x * y) % 3) % 2 == 0
        else -> ((x + y) % 2 + (x * y) % 3) % 2 == 0
    }

    private fun applyFormatBits(matrix: Array<BooleanArray>, eccBits: Int, mask: Int) {
        val size = matrix.size
        val data = (eccBits shl 3) or mask
        var rem = data
        repeat(10) { rem = (rem shl 1) xor ((rem ushr 9) * 0x537) }
        val bits = ((data shl 10) or rem) xor 0x5412

        for (i in 0..5) matrix[i][8] = ((bits ushr i) and 1) != 0
        matrix[7][8] = ((bits ushr 6) and 1) != 0
        matrix[8][8] = ((bits ushr 7) and 1) != 0
        matrix[8][7] = ((bits ushr 8) and 1) != 0
        for (i in 9..14) matrix[8][14 - i] = ((bits ushr i) and 1) != 0

        for (i in 0..7) matrix[8][size - 1 - i] = ((bits ushr i) and 1) != 0
        for (i in 8..14) matrix[size - 15 + i][8] = ((bits ushr i) and 1) != 0
        matrix[size - 8][8] = true
    }

    private fun computePenalty(m: Array<BooleanArray>): Int {
        val n = m.size
        var score = 0
        // Rule 1: adjacent runs >= 5
        for (y in 0 until n) {
            var runLen = 1
            for (x in 1 until n) {
                if (m[y][x] == m[y][x - 1]) {
                    runLen++
                    if (runLen == 5) score += 3 else if (runLen > 5) score += 1
                } else runLen = 1
            }
        }
        for (x in 0 until n) {
            var runLen = 1
            for (y in 1 until n) {
                if (m[y][x] == m[y - 1][x]) {
                    runLen++
                    if (runLen == 5) score += 3 else if (runLen > 5) score += 1
                } else runLen = 1
            }
        }
        // Rule 2: 2x2 blocks
        for (y in 0 until n - 1) {
            for (x in 0 until n - 1) {
                val c = m[y][x]
                if (c == m[y][x + 1] && c == m[y + 1][x] && c == m[y + 1][x + 1]) score += 3
            }
        }
        // Rule 4: dark ratio balance
        var dark = 0
        for (row in m) for (c in row) if (c) dark++
        val pct = (dark * 100) / (n * n)
        score += (kotlin.math.abs(pct - 50) / 5) * 10
        return score
    }

    // ========================== 1D BARCODES (CODE 128, EAN-13, CODE 39) ==========================

    data class EncodedBarcode(
        val bars: BooleanArray,
        val displayText: String
    )

    fun encodeBarcode(content: String, format: BarcodeFormat): EncodedBarcode = when (format) {
        BarcodeFormat.CODE_128 -> encodeCode128(content)
        BarcodeFormat.EAN_13 -> encodeEan13(content)
        BarcodeFormat.CODE_39 -> encodeCode39(content)
    }

    private val CODE128_PATTERNS = arrayOf(
        "212222", "222122", "222221", "121223", "121322", "131222", "122213", "122312",
        "132212", "221213", "221312", "231212", "112232", "122132", "122231", "113222",
        "123122", "123221", "223211", "221132", "221231", "213212", "223112", "312131",
        "311222", "321122", "321221", "312212", "322112", "322211", "212123", "212321",
        "232121", "111323", "131123", "131321", "112313", "132113", "132311", "211313",
        "231113", "231311", "112133", "112331", "132131", "113123", "113321", "133121",
        "313121", "211331", "231131", "213113", "213311", "213131", "311123", "311321",
        "331121", "312113", "312311", "332111", "314111", "221411", "431111", "111224",
        "111422", "121124", "121421", "141122", "141221", "112214", "112412", "122114",
        "122411", "142112", "142211", "241211", "221114", "413111", "241112", "134111",
        "111242", "121142", "121241", "114212", "124112", "124211", "411212", "421112",
        "421211", "212141", "214121", "412121", "111143", "111341", "131141", "114113",
        "114311", "411113", "411311", "113141", "114131", "311141", "411131", "211412",
        "211214", "211232", "2331112" // 103=StartA, 104=StartB, 105=StartC, 106=Stop
    )

    private fun encodeCode128(raw: String): EncodedBarcode {
        val clean = raw.filter { it.code in 32..126 }.ifEmpty { "000000" }
        val codes = ArrayList<Int>(clean.length + 3)
        codes.add(104) // Start Code B
        var checksum = 104
        for ((idx, ch) in clean.withIndex()) {
            val code = ch.code - 32
            codes.add(code)
            checksum += code * (idx + 1)
        }
        codes.add(checksum % 103)
        codes.add(106) // Stop

        val bits = ArrayList<Boolean>(codes.size * 11 + 20)
        repeat(10) { bits.add(false) } // Quiet zone
        for (code in codes) {
            val pattern = CODE128_PATTERNS[code]
            var isBar = true
            for (c in pattern) {
                val width = c - '0'
                repeat(width) { bits.add(isBar) }
                isBar = !isBar
            }
        }
        repeat(10) { bits.add(false) } // Quiet zone
        return EncodedBarcode(bits.toBooleanArray(), clean)
    }

    private val EAN_L = arrayOf(
        "0001101", "0011001", "0010011", "0111101", "0100011",
        "0110001", "0101111", "0111011", "0110111", "0001011"
    )
    private val EAN_G = arrayOf(
        "0100111", "0110011", "0011011", "0100001", "0011101",
        "0111001", "0000101", "0010001", "0001001", "0010111"
    )
    private val EAN_R = arrayOf(
        "1110010", "1100110", "1101100", "1000010", "1011100",
        "1001110", "1010000", "1000100", "1001000", "1110100"
    )
    private val EAN_FIRST_PARITY = arrayOf(
        "LLLLLL", "LLGLGG", "LLGGLG", "LLGGGL", "LGLLGG",
        "LGGLLG", "LGGGLL", "LGLGLG", "LGLGGL", "LGGLGL"
    )

    private fun encodeEan13(raw: String): EncodedBarcode {
        val digitsOnly = raw.filter { it.isDigit() }
        val base12 = digitsOnly.take(12).padEnd(12, '0')
        var sum = 0
        for (i in 0 until 12) {
            val d = base12[i] - '0'
            sum += if (i % 2 == 0) d else d * 3
        }
        val checkDigit = (10 - (sum % 10)) % 10
        val full13 = base12 + checkDigit

        val sb = StringBuilder()
        sb.append("000000000") // Left quiet zone
        sb.append("101")       // Start guard
        val parity = EAN_FIRST_PARITY[full13[0] - '0']
        for (i in 1..6) {
            val d = full13[i] - '0'
            sb.append(if (parity[i - 1] == 'L') EAN_L[d] else EAN_G[d])
        }
        sb.append("01010")     // Center guard
        for (i in 7..12) {
            sb.append(EAN_R[full13[i] - '0'])
        }
        sb.append("101")       // End guard
        sb.append("000000000") // Right quiet zone

        val arr = BooleanArray(sb.length) { sb[it] == '1' }
        return EncodedBarcode(arr, full13)
    }

    private val CODE39_MAP = mapOf(
        '0' to "nnnwwnwnn", '1' to "wnnwnnnnw", '2' to "nnwwnnnnw", '3' to "wnwwnnnnn",
        '4' to "nnnwwnnnw", '5' to "wnnwwnnnn", '6' to "nnwwwnnnn", '7' to "nnnwnnwnw",
        '8' to "wnnwnnwnn", '9' to "nnwwnnwnn", 'A' to "wnnnnwnnw", 'B' to "nnwnnwnnw",
        'C' to "wnwnnwnnn", 'D' to "nnnnwwnnw", 'E' to "wnnnwwnnn", 'F' to "nnwnwwnnn",
        'G' to "nnnnnwwnw", 'H' to "wnnnnwwnn", 'I' to "nnwnnwwnn", 'J' to "nnnnwwwnn",
        'K' to "wnnnnnnww", 'L' to "nnwnnnnww", 'M' to "wnwnnnnwn", 'N' to "nnnnwnnww",
        'O' to "wnnnwnnwn", 'P' to "nnwnwnnwn", 'Q' to "nnnnnnwww", 'R' to "wnnnnnwwn",
        'S' to "nnwnnnwwn", 'T' to "nnnnwnwwn", 'U' to "wwnnnnnnw", 'V' to "nwwnnnnnw",
        'W' to "wwwnnnnnn", 'X' to "nwnnwnnnw", 'Y' to "wwnnwnnnn", 'Z' to "nwwnwnnnn",
        '-' to "nwnnnnwnw", '.' to "wwnnnnwnn", ' ' to "nwwnnnwnn", '$' to "nwnwnwnnn",
        '/' to "nwnwnnnwn", '+' to "nwnnnwnwn", '%' to "nnnwnwnwn", '*' to "nwnnwnwnn"
    )

    private fun encodeCode39(raw: String): EncodedBarcode {
        val clean = raw.uppercase().filter { it in CODE39_MAP && it != '*' }.ifEmpty { "0000" }
        val full = "*$clean*"
        val bits = ArrayList<Boolean>()
        repeat(8) { bits.add(false) }
        for (ch in full) {
            val pat = CODE39_MAP[ch] ?: continue
            var isBar = true
            for (c in pat) {
                val width = if (c == 'w') 3 else 1
                repeat(width) { bits.add(isBar) }
                isBar = !isBar
            }
            bits.add(false) // Inter-character gap
        }
        repeat(8) { bits.add(false) }
        return EncodedBarcode(bits.toBooleanArray(), clean)
    }
}
