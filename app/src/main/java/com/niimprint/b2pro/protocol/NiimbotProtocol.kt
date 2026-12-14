package com.niimprint.b2pro.protocol

import java.io.ByteArrayOutputStream
import java.util.UUID

object NiimbotUuids {
    val SERVICE_UUID: UUID = UUID.fromString("e7810a71-73ae-499d-8c15-faa9aef0c3f2")
    val CHARACTERISTIC_UUID: UUID = UUID.fromString("bef8d6c9-9c21-4c9e-b632-bd58c1009f9f")
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
}

object RequestCmd {
    const val CONNECT = 0xC1
    const val CANCEL_PRINT = 0xDA
    const val HEARTBEAT = 0xDC
    const val LABEL_CALIBRATION = 0x8E
    const val PAGE_START = 0x03
    const val PAGE_END = 0xE3
    const val PRINT_CLEAR = 0x20
    const val PRINT_EMPTY_ROW = 0x84
    const val PRINT_BITMAP_ROW = 0x85
    const val PRINT_BITMAP_ROW_INDEXED = 0x83
    const val PRINT_BITMAP_ROW_GRAY = 0x8D
    const val PRINT_END = 0xF3
    const val PRINTER_INFO = 0x40
    const val PRINTER_STATUS_DATA = 0xA5
    const val PRINTER_RESET = 0x28
    const val PRINT_QUANTITY = 0x15
    const val PRINT_START = 0x01
    const val PRINT_STATUS = 0xA3
    const val RFID_INFO = 0x1A
    const val SET_AUTO_SHUTDOWN = 0x27
    const val SET_DENSITY = 0x21
    const val SET_LABEL_TYPE = 0x23
    const val SET_PAGE_SIZE = 0x13
    const val SOUND_SETTINGS = 0x58
    const val PRINT_TEST_PAGE = 0x5A
}

object ResponseCmd {
    const val NOT_SUPPORTED = 0x00
    const val CONNECT = 0xC2
    const val CANCEL_PRINT = 0xD0
    const val HEARTBEAT_ADVANCED_1 = 0xDD
    const val HEARTBEAT_BASIC = 0xDE
    const val HEARTBEAT_PRINTER_INFO = 0xDF
    const val HEARTBEAT_ADVANCED_2 = 0xD9
    const val LABEL_CALIBRATION = 0x8F
    const val PAGE_START = 0x04
    const val PRINT_CLEAR = 0x30
    const val PRINTER_CHECK_LINE = 0xD3
    const val PRINT_END = 0xF4
    const val PRINTER_INFO_DENSITY = 0x41
    const val PRINTER_INFO_SPEED = 0x42
    const val PRINTER_INFO_LABEL_TYPE = 0x43
    const val PRINTER_INFO_AUTO_SHUTDOWN = 0x47
    const val PRINTER_INFO_MODEL_ID = 0x48
    const val PRINTER_INFO_SW_VERSION = 0x49
    const val PRINTER_INFO_CHARGE_LEVEL = 0x4A
    const val PRINTER_INFO_SERIAL = 0x4B
    const val PRINTER_INFO_HW_VERSION = 0x4C
    const val PRINTER_INFO_BT_ADDR = 0x4D
    const val PRINTER_STATUS_DATA = 0xB5
    const val PRINT_STATUS = 0xB3
    const val PRINT_ERROR = 0xDB
    const val PRINT_START = 0x02
    const val RFID_INFO = 0x1B
    const val SET_AUTO_SHUTDOWN = 0x37
    const val SET_DENSITY = 0x31
    const val SET_LABEL_TYPE = 0x33
    const val SET_PAGE_SIZE = 0x14
    const val SOUND_SETTINGS = 0x68
    const val PAGE_END = 0xE4
    const val PRINT_TEST_PAGE = 0x6A
}

enum class LabelType(val code: Int, val labelZh: String) {
    WITH_GAPS(1, "间隙纸"),
    BLACK_MARK(2, "黑标纸"),
    CONTINUOUS(3, "连续纸"),
    PERFORATED(4, "定孔纸"),
    TRANSPARENT(5, "透明纸");

    companion object {
        fun fromCode(code: Int): LabelType = entries.firstOrNull { it.code == code } ?: WITH_GAPS
    }
}

enum class PageColorType(val code: Int, val labelZh: String) {
    SINGLE_COLOR(0, "黑白高清"),
    GRAYSCALE(3, "16级灰度");
}

enum class PrintDirection {
    TOP,
    LEFT
}

enum class PrintTaskVariant {
    V4, // B2 Pro, B1 Pro, B21 Pro, D11_H, D110M v4
    B1  // B1, B2, B21, M2-H (protocol v3)
}

enum class AutoShutdownTime(val code: Int, val labelZh: String) {
    MIN_15(1, "15 分钟"),
    MIN_30(2, "30 分钟"),
    MIN_45(3, "45 分钟"),
    MIN_60(4, "60 分钟");
}

data class PrinterModelSpec(
    val id: Int,
    val name: String,
    val dpi: Int,
    val printheadPixels: Int,
    val direction: PrintDirection,
    val taskVariant: PrintTaskVariant,
    val supportsGrayscale: Boolean,
    val densityMin: Int = 1,
    val densityMax: Int = 5,
    val densityDefault: Int = 3
)

object PrinterModelRegistry {
    val B2_PRO = PrinterModelSpec(
        id = 6912,
        name = "精臣 B2 Pro",
        dpi = 300,
        printheadPixels = 576,
        direction = PrintDirection.TOP,
        taskVariant = PrintTaskVariant.V4,
        supportsGrayscale = true
    )

    private val knownModels = listOf(
        B2_PRO,
        PrinterModelSpec(6913, "精臣 B2", 203, 384, PrintDirection.TOP, PrintTaskVariant.B1, false),
        PrinterModelSpec(4097, "精臣 B1 Pro", 300, 567, PrintDirection.TOP, PrintTaskVariant.V4, true),
        PrinterModelSpec(4096, "精臣 B1", 203, 384, PrintDirection.TOP, PrintTaskVariant.B1, false),
        PrinterModelSpec(4098, "精臣 B1 SE", 203, 384, PrintDirection.TOP, PrintTaskVariant.B1, false),
        PrinterModelSpec(785, "精臣 B21 Pro", 300, 576, PrintDirection.TOP, PrintTaskVariant.V4, true),
        PrinterModelSpec(768, "精臣 B21", 203, 384, PrintDirection.TOP, PrintTaskVariant.B1, false),
        PrinterModelSpec(777, "精臣 B21S", 203, 384, PrintDirection.TOP, PrintTaskVariant.B1, false),
        PrinterModelSpec(528, "精臣 D11_H", 300, 144, PrintDirection.LEFT, PrintTaskVariant.V4, true),
        PrinterModelSpec(531, "精臣 D11 Pro", 300, 144, PrintDirection.LEFT, PrintTaskVariant.V4, true),
        PrinterModelSpec(2320, "精臣 D110M", 203, 96, PrintDirection.LEFT, PrintTaskVariant.V4, false),
        PrinterModelSpec(4608, "精臣 M2-H", 300, 567, PrintDirection.TOP, PrintTaskVariant.B1, false),
        PrinterModelSpec(6657, "精臣 B4 Pro", 300, 576, PrintDirection.TOP, PrintTaskVariant.V4, true)
    )

    fun findById(modelId: Int, protocolVersion: Int? = null): PrinterModelSpec {
        val exact = knownModels.firstOrNull { it.id == modelId }
        if (exact != null) return exact
        val isV4 = (protocolVersion ?: 4) >= 4
        return B2_PRO.copy(
            id = modelId,
            name = "精臣打印机 (#$modelId)",
            taskVariant = if (isV4) PrintTaskVariant.V4 else PrintTaskVariant.B1,
            dpi = if (isV4) 300 else 203,
            printheadPixels = if (isV4) 576 else 384,
            supportsGrayscale = isV4
        )
    }
}

object PrinterErrorDecoder {
    fun describe(code: Int): String = when (code) {
        0x01 -> "纸仓盖未合上，请关闭盖板"
        0x02 -> "打印机缺纸，请装入标签纸"
        0x03 -> "打印机电量过低，请先充电"
        0x04 -> "电池状态异常"
        0x05 -> "打印已取消"
        0x06 -> "打印数据传输错误"
        0x07 -> "打印头温度过高，请稍后再试"
        0x08 -> "出纸异常，请检查标签纸是否卡纸"
        0x09 -> "打印机正忙"
        0x0A -> "未检测到打印头"
        0x0B -> "环境温度过低"
        0x0C -> "打印头未锁紧"
        0x10 -> "标签纸不匹配"
        0x16 -> "蓝牙通信异常"
        0x17 -> "连接已断开"
        0x18 -> "画布尺寸参数超出打印头范围"
        0x1C -> "标签纸定位检测失败，请尝试校准"
        0x32 -> "页码异常"
        0x34 -> "接收数据超时，请重试"
        else -> "打印机错误 (0x${code.toString(16).uppercase()})"
    }
}

data class NiimbotPacket(
    val command: Int,
    val data: ByteArray,
    val use16BitLength: Boolean = false,
    val oneWay: Boolean = false
) {
    fun toBytes(): ByteArray {
        val out = ByteArrayOutputStream(data.size + if (use16BitLength) 9 else 8)
        if (command == RequestCmd.CONNECT) {
            out.write(0x03)
        }
        out.write(0x55)
        out.write(0x55)
        out.write(command and 0xFF)
        var crc = command and 0xFF
        if (use16BitLength) {
            val hi = (data.size shr 8) and 0xFF
            val lo = data.size and 0xFF
            out.write(hi)
            out.write(lo)
            crc = crc xor hi xor lo
        } else {
            val len = data.size and 0xFF
            out.write(len)
            crc = crc xor len
        }
        for (b in data) {
            val v = b.toInt() and 0xFF
            out.write(v)
            crc = crc xor v
        }
        out.write(crc and 0xFF)
        out.write(0xAA)
        out.write(0xAA)
        return out.toByteArray()
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is NiimbotPacket) return false
        return command == other.command &&
            use16BitLength == other.use16BitLength &&
            data.contentEquals(other.data)
    }

    override fun hashCode(): Int {
        var result = command
        result = 31 * result + data.contentHashCode()
        result = 31 * result + use16BitLength.hashCode()
        return result
    }
}

/**
 * Reassembles framed Niimbot packets from fragmented or concatenated BLE notifications.
 * Frame format: [0x55, 0x55, cmd, len, ...data, crc, 0xAA, 0xAA]
 */
class PacketStreamParser {
    private val buffer = ArrayList<Byte>(256)

    @Synchronized
    fun feed(chunk: ByteArray): List<NiimbotPacket> {
        for (b in chunk) {
            buffer.add(b)
        }
        val packets = mutableListOf<NiimbotPacket>()
        while (buffer.size >= 7) {
            // Find 0x55 0x55 header
            var headerIdx = -1
            for (i in 0 until buffer.size - 1) {
                if ((buffer[i].toInt() and 0xFF) == 0x55 &&
                    (buffer[i + 1].toInt() and 0xFF) == 0x55
                ) {
                    headerIdx = i
                    break
                }
            }
            if (headerIdx < 0) {
                // Keep last byte if it is 0x55
                val keepLast = buffer.isNotEmpty() && (buffer.last().toInt() and 0xFF) == 0x55
                buffer.clear()
                if (keepLast) buffer.add(0x55)
                break
            }
            if (headerIdx > 0) {
                repeat(headerIdx) { buffer.removeAt(0) }
            }
            if (buffer.size < 7) break

            val cmd = buffer[2].toInt() and 0xFF
            val len = buffer[3].toInt() and 0xFF
            val totalLen = 2 + 1 + 1 + len + 1 + 2
            if (buffer.size < totalLen) {
                break // Wait for more BLE chunks
            }

            val tail0 = buffer[totalLen - 2].toInt() and 0xFF
            val tail1 = buffer[totalLen - 1].toInt() and 0xFF
            if (tail0 != 0xAA || tail1 != 0xAA) {
                // False header sync; drop first byte and retry
                buffer.removeAt(0)
                continue
            }

            val payload = ByteArray(len)
            var crc = cmd xor len
            for (i in 0 until len) {
                val v = buffer[4 + i].toInt() and 0xFF
                payload[i] = v.toByte()
                crc = crc xor v
            }
            val expectedCrc = buffer[4 + len].toInt() and 0xFF
            repeat(totalLen) { buffer.removeAt(0) }

            if (crc == expectedCrc) {
                packets.add(NiimbotPacket(cmd, payload))
            }
        }
        return packets
    }

    @Synchronized
    fun clear() {
        buffer.clear()
    }
}

object NiimbotPacketFactory {
    fun connect() = NiimbotPacket(RequestCmd.CONNECT, byteArrayOf(0x01))

    fun printerStatusData() = NiimbotPacket(RequestCmd.PRINTER_STATUS_DATA, byteArrayOf(0x01))

    fun printerInfo(subCode: Int) = NiimbotPacket(RequestCmd.PRINTER_INFO, byteArrayOf(subCode.toByte()))

    fun heartbeat(type: Int) = NiimbotPacket(RequestCmd.HEARTBEAT, byteArrayOf(type.toByte()))

    fun heartbeatOneWay(type: Int) = NiimbotPacket(RequestCmd.HEARTBEAT, byteArrayOf(type.toByte()), oneWay = true)

    fun rfidInfo() = NiimbotPacket(RequestCmd.RFID_INFO, byteArrayOf(0x01))

    fun setDensity(density: Int) = NiimbotPacket(RequestCmd.SET_DENSITY, byteArrayOf(density.coerceIn(1, 5).toByte()))

    fun setLabelType(labelType: LabelType) = NiimbotPacket(RequestCmd.SET_LABEL_TYPE, byteArrayOf(labelType.code.toByte()))

    /** Protocol V4 PrintStart (9 bytes): [pages_hi, pages_lo, 0, 0, 0, 0, pageColor, speed, 0] */
    fun printStartV4(totalPages: Int, pageColor: PageColorType, speed: Int = 0): NiimbotPacket {
        return NiimbotPacket(
            RequestCmd.PRINT_START,
            byteArrayOf(
                ((totalPages shr 8) and 0xFF).toByte(),
                (totalPages and 0xFF).toByte(),
                0x00, 0x00, 0x00, 0x00,
                pageColor.code.toByte(),
                speed.coerceIn(0, 1).toByte(),
                0x00
            )
        )
    }

    /** Protocol V3 (B1) PrintStart (7 bytes): [pages_hi, pages_lo, 0, 0, 0, 0, pageColor] */
    fun printStartB1(totalPages: Int, pageColor: PageColorType = PageColorType.SINGLE_COLOR): NiimbotPacket {
        return NiimbotPacket(
            RequestCmd.PRINT_START,
            byteArrayOf(
                ((totalPages shr 8) and 0xFF).toByte(),
                (totalPages and 0xFF).toByte(),
                0x00, 0x00, 0x00, 0x00,
                pageColor.code.toByte()
            )
        )
    }

    fun pageStart() = NiimbotPacket(RequestCmd.PAGE_START, byteArrayOf(0x01))

    /** Protocol V4 SetPageSize (13 bytes) */
    fun setPageSizeV4(rows: Int, cols: Int, copies: Int = 1): NiimbotPacket {
        return NiimbotPacket(
            RequestCmd.SET_PAGE_SIZE,
            byteArrayOf(
                ((rows shr 8) and 0xFF).toByte(),
                (rows and 0xFF).toByte(),
                ((cols shr 8) and 0xFF).toByte(),
                (cols and 0xFF).toByte(),
                ((copies shr 8) and 0xFF).toByte(),
                (copies and 0xFF).toByte(),
                0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00
            )
        )
    }

    /** Protocol V3 (B1) SetPageSize (6 bytes) */
    fun setPageSizeB1(rows: Int, cols: Int, copies: Int = 1): NiimbotPacket {
        return NiimbotPacket(
            RequestCmd.SET_PAGE_SIZE,
            byteArrayOf(
                ((rows shr 8) and 0xFF).toByte(),
                (rows and 0xFF).toByte(),
                ((cols shr 8) and 0xFF).toByte(),
                (cols and 0xFF).toByte(),
                ((copies shr 8) and 0xFF).toByte(),
                (copies and 0xFF).toByte()
            )
        )
    }

    fun printStatus(oneWay: Boolean = false) =
        NiimbotPacket(RequestCmd.PRINT_STATUS, byteArrayOf(0x01), oneWay = oneWay)

    fun pageEnd() = NiimbotPacket(RequestCmd.PAGE_END, byteArrayOf(0x01))

    fun printEnd() = NiimbotPacket(RequestCmd.PRINT_END, byteArrayOf(0x01))

    fun cancelPrint() = NiimbotPacket(RequestCmd.CANCEL_PRINT, byteArrayOf(0x01))

    fun printTestPage() = NiimbotPacket(RequestCmd.PRINT_TEST_PAGE, byteArrayOf(0x01))

    fun calibrateLabel(labelType: LabelType) =
        NiimbotPacket(RequestCmd.LABEL_CALIBRATION, byteArrayOf(labelType.code.toByte()))

    fun setAutoShutdown(time: AutoShutdownTime) =
        NiimbotPacket(RequestCmd.SET_AUTO_SHUTDOWN, byteArrayOf(time.code.toByte()))

    fun setSound(item: Int, enabled: Boolean) =
        NiimbotPacket(RequestCmd.SOUND_SETTINGS, byteArrayOf(0x01, item.toByte(), if (enabled) 0x01 else 0x00))

    fun printEmptyRow(row: Int, repeat: Int): NiimbotPacket {
        return NiimbotPacket(
            RequestCmd.PRINT_EMPTY_ROW,
            byteArrayOf(
                ((row shr 8) and 0xFF).toByte(),
                (row and 0xFF).toByte(),
                repeat.coerceIn(1, 255).toByte()
            ),
            oneWay = true
        )
    }

    /**
     * PrintBitmapRow (0x85) using total-mode black pixel count: [0x00, total_lo, total_hi].
     * Validated on B1 Pro, B2 Pro, B21 Pro, and B1.
     */
    fun printBitmapRow(row: Int, repeat: Int, rowBytes: ByteArray, blackPixels: Int): NiimbotPacket {
        val payload = ByteArray(6 + rowBytes.size)
        payload[0] = ((row shr 8) and 0xFF).toByte()
        payload[1] = (row and 0xFF).toByte()
        payload[2] = 0x00
        payload[3] = (blackPixels and 0xFF).toByte()
        payload[4] = ((blackPixels shr 8) and 0xFF).toByte()
        payload[5] = repeat.coerceIn(1, 255).toByte()
        System.arraycopy(rowBytes, 0, payload, 6, rowBytes.size)
        return NiimbotPacket(RequestCmd.PRINT_BITMAP_ROW, payload, oneWay = true)
    }

    /** Empty grayscale row (0x8D, 16-bit length) */
    fun printGrayEmptyRow(row: Int, repeat: Int): NiimbotPacket {
        return NiimbotPacket(
            RequestCmd.PRINT_BITMAP_ROW_GRAY,
            byteArrayOf(
                0x84.toByte(),
                ((row shr 8) and 0xFF).toByte(),
                (row and 0xFF).toByte(),
                repeat.coerceIn(1, 255).toByte(),
                0x00
            ),
            use16BitLength = true,
            oneWay = true
        )
    }

    /**
     * 16-level Grayscale row (0x8D, 16-bit length) with RLE compression matching niimbluelib.
     * data stores two 4-bit grayscale levels per byte (high nibble first), 0=white, 15=black.
     */
    fun printGrayRow(row: Int, repeat: Int, grayRowBytes: ByteArray): NiimbotPacket {
        val (runs, packed) = compressGrayRow(grayRowBytes)
        val payload = ByteArray(5 + runs.size + packed.size)
        payload[0] = 0x86.toByte()
        payload[1] = ((row shr 8) and 0xFF).toByte()
        payload[2] = (row and 0xFF).toByte()
        payload[3] = repeat.coerceIn(1, 255).toByte()
        payload[4] = (runs.size and 0xFF).toByte()
        for (i in runs.indices) payload[5 + i] = runs[i].toByte()
        for (i in packed.indices) payload[5 + runs.size + i] = packed[i].toByte()
        return NiimbotPacket(
            RequestCmd.PRINT_BITMAP_ROW_GRAY,
            payload,
            use16BitLength = true,
            oneWay = true
        )
    }

    private fun compressGrayRow(data: ByteArray): Pair<IntArray, IntArray> {
        val levels = IntArray(data.size * 2)
        for (i in data.indices) {
            val v = data[i].toInt() and 0xFF
            levels[i * 2] = (v shr 4) and 0x0F
            levels[i * 2 + 1] = v and 0x0F
        }
        val runs = ArrayList<Int>(32)
        val packed = ArrayList<Int>(data.size)
        var x = 0
        while (x < levels.size) {
            val a = levels[x]
            val b = levels[x + 1]
            packed.add((a shl 4) or b)
            x += 2

            if (a != b || runs.size > 250) continue

            var count = 0
            while (x + count < levels.size && count < 252 && levels[x + count] == b) {
                count++
            }
            count = count and 1.inv()
            if (count < 6) continue

            val at = packed.size - 1
            runs.add((count + 2) or ((at shr 8) and 1))
            runs.add(at and 0xFF)
            x += count
        }
        return runs.toIntArray() to packed.toIntArray()
    }
}
