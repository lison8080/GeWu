package com.niimprint.b2pro.protocol

import android.bluetooth.BluetoothDevice
import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.coroutines.coroutineContext

enum class ConnectionStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED
}

data class RfidTagInfo(
    val tagPresent: Boolean = false,
    val uuid: String = "",
    val barcode: String = "",
    val serialNumber: String = "",
    val usedPaper: Int = 0,
    val capacity: Int = 0,
    val printLimit: Int = 0,
    val labelType: LabelType = LabelType.WITH_GAPS
) {
    val remainingPaper: Int
        get() = if (capacity > 0) (capacity - usedPaper).coerceAtLeast(0) else 0
}

data class PrinterDeviceState(
    val status: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    val deviceName: String = "",
    val deviceAddress: String = "",
    val modelSpec: PrinterModelSpec = PrinterModelRegistry.B2_PRO,
    val protocolVersion: Int = 5,
    val printheadWidthPx: Int = 576,
    val serialNumber: String = "",
    val softwareVersion: String = "",
    val hardwareVersion: String = "",
    val batteryPercent: Int? = null,
    val lidClosed: Boolean? = null,
    val paperInserted: Boolean? = null,
    val rfidInfo: RfidTagInfo? = null,
    val lastError: String? = null
)

data class PrintJobState(
    val isPrinting: Boolean = false,
    val currentPage: Int = 0,
    val totalPages: Int = 0,
    val progress: Float = 0f,
    val statusText: String = "",
    val error: String? = null,
    val completed: Boolean = false
)

data class PrintJobConfig(
    val density: Int = 3,
    val labelType: LabelType = LabelType.WITH_GAPS,
    val ditherMode: DitherMode = DitherMode.THRESHOLD,
    val threshold: Int = 148,
    val copies: Int = 1,
    val speed: Int = 0, // 0 = high precision, 1 = fast
    val mirrorHorizontal: Boolean = false
)

class NiimbotPrinterClient(context: Context) {

    val transport = NiimbotBleTransport(context.applicationContext)

    private val _deviceState = MutableStateFlow(PrinterDeviceState())
    val deviceState: StateFlow<PrinterDeviceState> = _deviceState.asStateFlow()

    private val _printJobState = MutableStateFlow(PrintJobState())
    val printJobState: StateFlow<PrintJobState> = _printJobState.asStateFlow()

    @Volatile
    private var cancelRequested = false

    val scannedDevices: StateFlow<List<DiscoveredPrinter>> = transport.scannedDevices
    val isScanning: StateFlow<Boolean> = transport.isScanning

    fun isBluetoothEnabled(): Boolean = transport.isBluetoothEnabled()

    fun startScan(includeAll: Boolean = false) = transport.startScan(includeAll)

    fun stopScan() = transport.stopScan()

    suspend fun connect(printer: DiscoveredPrinter) = withContext(Dispatchers.IO) {
        connectDevice(printer.device, printer.name, printer.address)
    }

    suspend fun connectByAddress(address: String, displayName: String) = withContext(Dispatchers.IO) {
        val dev = transport.getRemoteDevice(address)
            ?: throw PrinterCommunicationException("无法获取上次连接的蓝牙设备，请开启蓝牙后重新扫描")
        connectDevice(dev, displayName, address)
    }

    private suspend fun connectDevice(device: BluetoothDevice, name: String, address: String) {
        _deviceState.value = _deviceState.value.copy(
            status = ConnectionStatus.CONNECTING,
            deviceName = name,
            deviceAddress = address,
            lastError = null
        )
        try {
            transport.connect(device)
            performHandshake(name, address)
        } catch (e: Exception) {
            transport.disconnect()
            _deviceState.value = PrinterDeviceState(
                status = ConnectionStatus.DISCONNECTED,
                lastError = e.message ?: "连接失败"
            )
            throw e
        }
    }

    fun disconnect() {
        transport.disconnect()
        _deviceState.value = PrinterDeviceState(status = ConnectionStatus.DISCONNECTED)
    }

    private suspend fun performHandshake(name: String, address: String) {
        // 1. Connect packet (0xC1 with 0x03 prefix -> 0xC2)
        runCatching {
            transport.sendAndWait(NiimbotPacketFactory.connect(), setOf(ResponseCmd.CONNECT), 3_000L)
        }
        delay(60)

        // 2. PrinterStatusData (0xA5 -> 0xB5) to identify protocol version
        var protocolVersion = 5
        runCatching {
            val statusPkt = transport.sendAndWait(
                NiimbotPacketFactory.printerStatusData(),
                setOf(ResponseCmd.PRINTER_STATUS_DATA),
                2_500L
            )
            if (statusPkt.data.size >= 13) {
                val v = (statusPkt.data[11].toInt() and 0xFF) * 100 + (statusPkt.data[12].toInt() and 0xFF)
                protocolVersion = when {
                    v >= 302 -> 5
                    v in 300..301 -> 4
                    v in 204..299 -> 3
                    else -> 2
                }
            }
        }

        // 3. PrinterInfo sub-queries (also satisfies B1 handshake requirement)
        var modelId = PrinterModelRegistry.B2_PRO.id
        runCatching {
            val pkt = transport.sendAndWait(
                NiimbotPacketFactory.printerInfo(0x08),
                setOf(ResponseCmd.PRINTER_INFO_MODEL_ID),
                2_000L
            )
            if (pkt.data.size == 1) {
                modelId = (pkt.data[0].toInt() and 0xFF) shl 8
            } else if (pkt.data.size >= 2) {
                modelId = ((pkt.data[0].toInt() and 0xFF) shl 8) or (pkt.data[1].toInt() and 0xFF)
            }
        }

        val spec = PrinterModelRegistry.findById(modelId, protocolVersion)

        var serial = ""
        runCatching {
            val pkt = transport.sendAndWait(
                NiimbotPacketFactory.printerInfo(0x0B),
                setOf(ResponseCmd.PRINTER_INFO_SERIAL),
                1_500L
            )
            serial = pkt.data.decodeToString().trim('\u0000', ' ')
        }

        var battery: Int? = null
        runCatching {
            val pkt = transport.sendAndWait(
                NiimbotPacketFactory.printerInfo(0x0A),
                setOf(ResponseCmd.PRINTER_INFO_CHARGE_LEVEL),
                1_500L
            )
            if (pkt.data.isNotEmpty()) {
                battery = normalizeBattery(pkt.data[0].toInt() and 0xFF)
            }
        }

        var swVersion = ""
        runCatching {
            val pkt = transport.sendAndWait(
                NiimbotPacketFactory.printerInfo(0x09),
                setOf(ResponseCmd.PRINTER_INFO_SW_VERSION),
                1_500L
            )
            swVersion = formatVersion(pkt.data)
        }

        var hwVersion = ""
        runCatching {
            val pkt = transport.sendAndWait(
                NiimbotPacketFactory.printerInfo(0x0C),
                setOf(ResponseCmd.PRINTER_INFO_HW_VERSION),
                1_500L
            )
            hwVersion = formatVersion(pkt.data)
        }

        // 4. Read printhead width via Heartbeat(0x03 -> 0xDF)
        var printheadWidth = spec.printheadPixels
        runCatching {
            val pkt = transport.sendAndWait(
                NiimbotPacketFactory.heartbeat(0x03),
                setOf(ResponseCmd.HEARTBEAT_PRINTER_INFO),
                1_500L
            )
            if (pkt.data.size >= 6) {
                val w = ((pkt.data[4].toInt() and 0xFF) shl 8) or (pkt.data[5].toInt() and 0xFF)
                if (w in 96..1200) printheadWidth = w
            }
        }

        _deviceState.value = PrinterDeviceState(
            status = ConnectionStatus.CONNECTED,
            deviceName = name,
            deviceAddress = address,
            modelSpec = spec,
            protocolVersion = protocolVersion,
            printheadWidthPx = printheadWidth,
            serialNumber = serial,
            softwareVersion = swVersion,
            hardwareVersion = hwVersion,
            batteryPercent = battery
        )

        // 5. Heartbeat(0x04) & optional RFID read
        refreshStatus()
    }

    suspend fun refreshStatus() = withContext(Dispatchers.IO) {
        if (!transport.linkConnected.value) return@withContext

        var battery = _deviceState.value.batteryPercent
        var lidClosed = _deviceState.value.lidClosed
        var paperInserted = _deviceState.value.paperInserted

        runCatching {
            val hb = transport.sendAndWait(
                NiimbotPacketFactory.heartbeat(0x04),
                setOf(
                    ResponseCmd.HEARTBEAT_ADVANCED_2,
                    ResponseCmd.HEARTBEAT_ADVANCED_1,
                    ResponseCmd.HEARTBEAT_BASIC
                ),
                1_800L
            )
            when (hb.command) {
                ResponseCmd.HEARTBEAT_ADVANCED_2 -> {
                    if (hb.data.size >= 7) {
                        battery = normalizeBattery(hb.data[2].toInt() and 0xFF)
                        lidClosed = (hb.data[4].toInt() and 0xFF) == 0
                        paperInserted = (hb.data[5].toInt() and 0xFF) == 0
                    }
                }
                ResponseCmd.HEARTBEAT_ADVANCED_1 -> {
                    when (hb.data.size) {
                        10 -> {
                            lidClosed = (hb.data[8].toInt() and 0xFF) == 0
                            battery = normalizeBattery(hb.data[9].toInt() and 0xFF)
                        }
                        13 -> {
                            lidClosed = (hb.data[9].toInt() and 0xFF) == 0
                            battery = normalizeBattery(hb.data[10].toInt() and 0xFF)
                            paperInserted = (hb.data[11].toInt() and 0xFF) == 0
                        }
                        19 -> {
                            lidClosed = (hb.data[15].toInt() and 0xFF) == 0
                            battery = normalizeBattery(hb.data[16].toInt() and 0xFF)
                            paperInserted = (hb.data[17].toInt() and 0xFF) == 0
                        }
                    }
                }
            }
        }

        var rfid = _deviceState.value.rfidInfo
        runCatching {
            val rfidPkt = transport.sendAndWait(
                NiimbotPacketFactory.rfidInfo(),
                setOf(ResponseCmd.RFID_INFO),
                800L
            )
            rfid = parseRfidPayload(rfidPkt.data)
        }

        _deviceState.value = _deviceState.value.copy(
            batteryPercent = battery,
            lidClosed = lidClosed,
            paperInserted = paperInserted,
            rfidInfo = rfid
        )
    }

    /**
     * Prints one or more label bitmaps in a single continuous print job.
     * Supports both single-label multi-copy (using hardware copies) and multi-page batch printing.
     */
    suspend fun printBitmaps(
        bitmaps: List<Bitmap>,
        config: PrintJobConfig
    ) = withContext(Dispatchers.IO) {
        if (bitmaps.isEmpty()) return@withContext
        if (!transport.linkConnected.value) {
            throw PrinterCommunicationException("请先连接精臣打印机")
        }

        cancelRequested = false
        val state = _deviceState.value
        val spec = state.modelSpec
        val copiesPerBitmap = config.copies.coerceIn(1, 99)
        val totalPhysicalPages = bitmaps.size * copiesPerBitmap
        val isV4 = spec.taskVariant == PrintTaskVariant.V4

        _printJobState.value = PrintJobState(
            isPrinting = true,
            currentPage = 0,
            totalPages = totalPhysicalPages,
            progress = 0.02f,
            statusText = "正在编码标签图像…"
        )

        try {
            // Encode all pages upfront
            val encodedPages = bitmaps.map { bmp ->
                val clampedBmp = clampBitmapToPrinthead(bmp, state.printheadWidthPx, spec.direction)
                NiimbotImageEncoder.encodeBitmap(
                    source = clampedBmp,
                    direction = spec.direction,
                    ditherMode = config.ditherMode,
                    threshold = config.threshold,
                    supportsGrayscale = spec.supportsGrayscale && isV4,
                    mirrorHorizontal = config.mirrorHorizontal
                )
            }

            val pageColor = encodedPages.first().pageColor

            // 1. Pre-print configuration
            _printJobState.value = _printJobState.value.copy(
                progress = 0.06f,
                statusText = "配置打印浓度与纸张类型…"
            )
            transport.sendAndWait(
                NiimbotPacketFactory.setLabelType(config.labelType),
                setOf(ResponseCmd.SET_LABEL_TYPE),
                3_000L
            )
            transport.sendAndWait(
                NiimbotPacketFactory.setDensity(config.density.coerceIn(spec.densityMin, spec.densityMax)),
                setOf(ResponseCmd.SET_DENSITY),
                3_000L
            )

            // 2. PrintStart
            val startPkt = if (isV4) {
                NiimbotPacketFactory.printStartV4(totalPhysicalPages, pageColor, config.speed)
            } else {
                NiimbotPacketFactory.printStartB1(totalPhysicalPages, PageColorType.SINGLE_COLOR)
            }
            transport.sendAndWait(startPkt, setOf(ResponseCmd.PRINT_START), 4_000L)

            // 3. Stream each page
            for ((pageIdx, page) in encodedPages.withIndex()) {
                if (cancelRequested || !coroutineContext.isActive) {
                    runCatching {
                        transport.sendAndWait(NiimbotPacketFactory.cancelPrint(), setOf(ResponseCmd.CANCEL_PRINT), 2_000L)
                    }
                    throw PrinterCommunicationException("已取消打印")
                }

                if (isV4) {
                    // B2 Pro / B21 Pro BLE workaround: send one-way PrintStatus + 35ms pause
                    transport.sendOneWay(NiimbotPacketFactory.printStatus(oneWay = true))
                    delay(35)
                    transport.sendAndWait(
                        NiimbotPacketFactory.setPageSizeV4(page.rows, page.cols, copiesPerBitmap),
                        setOf(ResponseCmd.SET_PAGE_SIZE),
                        4_000L
                    )
                } else {
                    transport.sendAndWait(
                        NiimbotPacketFactory.pageStart(),
                        setOf(ResponseCmd.PAGE_START),
                        3_000L
                    )
                    transport.sendAndWait(
                        NiimbotPacketFactory.setPageSizeB1(page.rows, page.cols, copiesPerBitmap),
                        setOf(ResponseCmd.SET_PAGE_SIZE),
                        4_000L
                    )
                }

                // Stream raster rows with smart MTU frame bundling
                val baseProgress = 0.08f + (pageIdx.toFloat() / encodedPages.size) * 0.65f
                val pageSpan = 0.65f / encodedPages.size
                streamRowPackets(
                    packets = page.packets,
                    paceDelayMs = if (isV4) 0L else 10L
                ) { ratio ->
                    _printJobState.value = _printJobState.value.copy(
                        currentPage = pageIdx * copiesPerBitmap + 1,
                        progress = (baseProgress + ratio * pageSpan).coerceIn(0.08f, 0.78f),
                        statusText = "正在发送第 ${pageIdx + 1}/${encodedPages.size} 张图像数据…"
                    )
                }

                // PageEnd (0xE3 -> 0xE4) — allow up to 12s as V4 printers process buffer before ack
                _printJobState.value = _printJobState.value.copy(
                    statusText = "等待打印机处理第 ${pageIdx + 1} 张…"
                )
                transport.sendAndWait(
                    NiimbotPacketFactory.pageEnd(),
                    setOf(ResponseCmd.PAGE_END),
                    12_000L
                )
            }

            // 4. Poll PrintStatus (0xA3 -> 0xB3) until all physical pages finish printing
            _printJobState.value = _printJobState.value.copy(
                progress = 0.80f,
                statusText = "正在打印出纸…"
            )
            val deadline = System.currentTimeMillis() + (25_000L + totalPhysicalPages * 5_000L)
            while (System.currentTimeMillis() < deadline && !cancelRequested) {
                val statusResp = runCatching {
                    transport.sendAndWait(
                        NiimbotPacketFactory.printStatus(oneWay = false),
                        setOf(ResponseCmd.PRINT_STATUS),
                        2_500L
                    )
                }.getOrNull()

                if (statusResp != null && statusResp.data.size >= 4) {
                    val printedPages = ((statusResp.data[0].toInt() and 0xFF) shl 8) or
                        (statusResp.data[1].toInt() and 0xFF)
                    val printPct = statusResp.data[2].toInt() and 0xFF
                    val overall = 0.80f + 0.18f * ((printedPages.toFloat() + printPct / 100f) / totalPhysicalPages).coerceIn(0f, 1f)
                    _printJobState.value = _printJobState.value.copy(
                        currentPage = printedPages.coerceAtMost(totalPhysicalPages),
                        progress = overall,
                        statusText = "正在打印 (${printedPages.coerceAtMost(totalPhysicalPages)}/$totalPhysicalPages)…"
                    )
                    if (printedPages >= totalPhysicalPages) {
                        break
                    }
                }
                delay(250)
            }

            // 5. Finalize job with PrintEnd (0xF3 -> 0xF4)
            transport.sendAndWait(
                NiimbotPacketFactory.printEnd(),
                setOf(ResponseCmd.PRINT_END),
                5_000L
            )

            // Post-PrintEnd BLE workaround for V4 models
            if (isV4) {
                runCatching { transport.sendOneWay(NiimbotPacketFactory.heartbeatOneWay(1)) }
            }

            _printJobState.value = PrintJobState(
                isPrinting = false,
                currentPage = totalPhysicalPages,
                totalPages = totalPhysicalPages,
                progress = 1f,
                statusText = "打印完成",
                completed = true
            )

            // Refresh remaining paper & battery after print
            delay(400)
            runCatching { refreshStatus() }
        } catch (e: Exception) {
            runCatching {
                transport.sendAndWait(NiimbotPacketFactory.printEnd(), setOf(ResponseCmd.PRINT_END), 1_500L)
            }
            _printJobState.value = PrintJobState(
                isPrinting = false,
                error = e.message ?: "打印失败"
            )
            throw e
        }
    }

    private suspend fun streamRowPackets(
        packets: List<NiimbotPacket>,
        paceDelayMs: Long,
        onProgress: (Float) -> Unit
    ) {
        val maxBundle = transport.maxChunkSize().coerceAtMost(240)
        val bundle = ByteArrayOutputStream(maxBundle)
        val total = packets.size.coerceAtLeast(1)

        for (i in packets.indices) {
            if (cancelRequested) throw PrinterCommunicationException("已取消打印")
            val frame = packets[i].toBytes()
            if (bundle.size() > 0 && bundle.size() + frame.size > maxBundle) {
                transport.writeRawBytes(bundle.toByteArray(), paceDelayMs)
                bundle.reset()
            }
            if (frame.size > maxBundle) {
                if (bundle.size() > 0) {
                    transport.writeRawBytes(bundle.toByteArray(), paceDelayMs)
                    bundle.reset()
                }
                transport.writeRawBytes(frame, paceDelayMs)
            } else {
                bundle.write(frame)
            }

            if (i % 12 == 0 || i == total - 1) {
                onProgress((i + 1).toFloat() / total)
            }
        }
        if (bundle.size() > 0) {
            transport.writeRawBytes(bundle.toByteArray(), paceDelayMs)
        }
    }

    fun requestCancelPrint() {
        cancelRequested = true
    }

    fun clearPrintJobState() {
        _printJobState.value = PrintJobState()
    }

    suspend fun printTestPage() = withContext(Dispatchers.IO) {
        transport.sendAndWait(NiimbotPacketFactory.printTestPage(), setOf(ResponseCmd.PRINT_TEST_PAGE), 4_000L)
    }

    suspend fun calibrateLabel(labelType: LabelType) = withContext(Dispatchers.IO) {
        transport.sendAndWait(NiimbotPacketFactory.calibrateLabel(labelType), setOf(ResponseCmd.LABEL_CALIBRATION), 4_000L)
    }

    suspend fun setAutoShutdown(time: AutoShutdownTime) = withContext(Dispatchers.IO) {
        transport.sendAndWait(NiimbotPacketFactory.setAutoShutdown(time), setOf(ResponseCmd.SET_AUTO_SHUTDOWN), 3_000L)
    }

    suspend fun setSoundEnabled(connectionSound: Boolean, powerSound: Boolean) = withContext(Dispatchers.IO) {
        transport.sendAndWait(NiimbotPacketFactory.setSound(0x01, connectionSound), setOf(ResponseCmd.SOUND_SETTINGS), 2_500L)
        transport.sendAndWait(NiimbotPacketFactory.setSound(0x02, powerSound), setOf(ResponseCmd.SOUND_SETTINGS), 2_500L)
    }

    private fun clampBitmapToPrinthead(source: Bitmap, maxHeadPx: Int, direction: PrintDirection): Bitmap {
        val headAxis = if (direction == PrintDirection.LEFT) source.height else source.width
        if (headAxis <= maxHeadPx) return source
        val scale = maxHeadPx.toFloat() / headAxis.toFloat()
        val newW = (source.width * scale).toInt().coerceAtLeast(8)
        val newH = (source.height * scale).toInt().coerceAtLeast(8)
        return Bitmap.createScaledBitmap(source, newW, newH, true)
    }

    private fun normalizeBattery(raw: Int): Int {
        return when {
            raw in 0..4 -> raw * 25
            raw in 5..100 -> raw
            else -> 100
        }
    }

    private fun formatVersion(bytes: ByteArray): String {
        if (bytes.size >= 2) {
            val v = ((bytes[0].toInt() and 0xFF) shl 8) or (bytes[1].toInt() and 0xFF)
            return "${v / 100}.${(v % 100).toString().padStart(2, '0')}"
        }
        return ""
    }

    private fun parseRfidPayload(data: ByteArray): RfidTagInfo {
        if (data.size <= 1) return RfidTagInfo(tagPresent = false)
        return try {
            var pos = 0
            val uuidBytes = data.copyOfRange(pos, pos + 8)
            pos += 8
            val uuid = uuidBytes.joinToString("") { "%02X".format(it) }

            val barLen = data[pos++].toInt() and 0xFF
            val barcode = data.copyOfRange(pos, pos + barLen).decodeToString()
            pos += barLen

            val serLen = data[pos++].toInt() and 0xFF
            val serial = data.copyOfRange(pos, pos + serLen).decodeToString()
            pos += serLen

            val printLimit = ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)
            pos += 2
            val usedPaper = ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)
            pos += 2
            val typeCode = data[pos++].toInt() and 0xFF
            val capacity = if (pos + 2 <= data.size) {
                ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)
            } else {
                0
            }

            RfidTagInfo(
                tagPresent = true,
                uuid = uuid,
                barcode = barcode,
                serialNumber = serial,
                usedPaper = usedPaper,
                capacity = capacity,
                printLimit = printLimit,
                labelType = LabelType.fromCode(typeCode)
            )
        } catch (_: Exception) {
            RfidTagInfo(tagPresent = false)
        }
    }
}
