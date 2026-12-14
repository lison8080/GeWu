package com.niimprint.b2pro.protocol

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.min

data class DiscoveredPrinter(
    val name: String,
    val address: String,
    val rssi: Int,
    val isNiimbotLikely: Boolean,
    val device: BluetoothDevice
)

class PrinterCommunicationException(message: String, val errorCode: Int? = null) : Exception(message)

@SuppressLint("MissingPermission")
class NiimbotBleTransport(private val context: Context) {

    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val adapter: BluetoothAdapter? get() = bluetoothManager.adapter

    private val _scannedDevices = MutableStateFlow<List<DiscoveredPrinter>>(emptyList())
    val scannedDevices: StateFlow<List<DiscoveredPrinter>> = _scannedDevices.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _incomingPackets = MutableSharedFlow<NiimbotPacket>(extraBufferCapacity = 128)
    val incomingPackets: SharedFlow<NiimbotPacket> = _incomingPackets.asSharedFlow()

    private val _linkConnected = MutableStateFlow(false)
    val linkConnected: StateFlow<Boolean> = _linkConnected.asStateFlow()

    private val parser = PacketStreamParser()
    private val writeMutex = Mutex()
    private val requestMutex = Mutex()

    private var gatt: BluetoothGatt? = null
    private var rwCharacteristic: BluetoothGattCharacteristic? = null
    private var negotiatedMtu: Int = 23

    private var connectDeferred: CompletableDeferred<Unit>? = null
    private var mtuDeferred: CompletableDeferred<Int>? = null
    private var servicesDeferred: CompletableDeferred<Boolean>? = null
    private var descriptorDeferred: CompletableDeferred<Boolean>? = null
    private var writeDeferred: CompletableDeferred<Boolean>? = null

    private var activeScanCallback: ScanCallback? = null
    private val deviceMap = LinkedHashMap<String, DiscoveredPrinter>()

    fun isBluetoothEnabled(): Boolean = adapter?.isEnabled == true

    fun getRemoteDevice(address: String): BluetoothDevice? {
        return runCatching { adapter?.getRemoteDevice(address) }.getOrNull()
    }

    fun startScan(includeAllDevices: Boolean = false) {
        val bleAdapter = adapter ?: return
        if (!bleAdapter.isEnabled) return
        stopScan()

        deviceMap.clear()
        _scannedDevices.value = emptyList()

        val scanner = bleAdapter.bluetoothLeScanner ?: return
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device ?: return
                val rawName = result.scanRecord?.deviceName ?: device.name ?: ""
                val displayName = rawName.ifBlank { "未知蓝牙设备" }
                val isNiimbot = isLikelyNiimbotDevice(rawName, result)
                if (!includeAllDevices && !isNiimbot) return

                val item = DiscoveredPrinter(
                    name = displayName,
                    address = device.address,
                    rssi = result.rssi,
                    isNiimbotLikely = isNiimbot,
                    device = device
                )
                synchronized(deviceMap) {
                    deviceMap[device.address] = item
                    _scannedDevices.value = deviceMap.values
                        .sortedWith(compareByDescending<DiscoveredPrinter> { it.isNiimbotLikely }.thenByDescending { it.rssi })
                }
            }

            override fun onScanFailed(errorCode: Int) {
                _isScanning.value = false
            }
        }

        activeScanCallback = callback
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        scanner.startScan(null, settings, callback)
        _isScanning.value = true
    }

    fun stopScan() {
        val cb = activeScanCallback ?: return
        runCatching { adapter?.bluetoothLeScanner?.stopScan(cb) }
        activeScanCallback = null
        _isScanning.value = false
    }

    private fun isLikelyNiimbotDevice(name: String, result: ScanResult): Boolean {
        val upper = name.uppercase()
        val prefixes = listOf("B2", "B1", "B21", "B3", "B4", "D11", "D110", "D101", "M2", "M3", "K2", "K3", "K4", "H1", "N1", "P1", "JC", "NIIM")
        if (prefixes.any { upper.startsWith(it) }) return true
        val uuids = result.scanRecord?.serviceUuids
        if (uuids != null && uuids.any { it.uuid == NiimbotUuids.SERVICE_UUID }) return true
        return false
    }

    suspend fun connect(device: BluetoothDevice) = withContext(Dispatchers.IO) {
        stopScan()
        disconnect()
        parser.clear()
        negotiatedMtu = 23

        val connDef = CompletableDeferred<Unit>()
        connectDeferred = connDef

        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    _linkConnected.value = true
                    connectDeferred?.complete(Unit)
                } else {
                    _linkConnected.value = false
                    connectDeferred?.completeExceptionally(
                        PrinterCommunicationException("蓝牙连接失败 (status=$status)")
                    )
                    servicesDeferred?.complete(false)
                    descriptorDeferred?.complete(false)
                    writeDeferred?.complete(false)
                }
            }

            override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    negotiatedMtu = mtu
                }
                mtuDeferred?.complete(negotiatedMtu)
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                servicesDeferred?.complete(status == BluetoothGatt.GATT_SUCCESS)
            }

            override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
                descriptorDeferred?.complete(status == BluetoothGatt.GATT_SUCCESS)
            }

            override fun onCharacteristicWrite(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
                writeDeferred?.complete(status == BluetoothGatt.GATT_SUCCESS)
            }

            override fun onCharacteristicChanged(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray
            ) {
                handleIncomingBytes(value)
            }

            @Deprecated("Deprecated in Android 13")
            override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    @Suppress("DEPRECATION")
                    val bytes = characteristic.value ?: return
                    handleIncomingBytes(bytes)
                }
            }
        }

        val createdGatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            ?: throw PrinterCommunicationException("无法发起 BLE 连接")
        gatt = createdGatt

        try {
            withTimeout(12_000L) { connDef.await() }
            delay(180)

            // Request larger MTU for fast 300 DPI raster streaming
            val mtuDef = CompletableDeferred<Int>()
            mtuDeferred = mtuDef
            if (createdGatt.requestMtu(512)) {
                withTimeoutOrNull(2_000L) { mtuDef.await() }
            }
            delay(100)

            // Discover GATT services
            val srvDef = CompletableDeferred<Boolean>()
            servicesDeferred = srvDef
            if (!createdGatt.discoverServices()) {
                throw PrinterCommunicationException("无法发现蓝牙服务")
            }
            val discovered = withTimeout(8_000L) { srvDef.await() }
            if (!discovered) throw PrinterCommunicationException("发现蓝牙服务失败")

            val targetChar = findTargetCharacteristic(createdGatt)
                ?: throw PrinterCommunicationException("未找到精臣打印服务特征值，请确认设备型号")
            rwCharacteristic = targetChar

            // Enable GATT notifications
            createdGatt.setCharacteristicNotification(targetChar, true)
            val cccd = targetChar.getDescriptor(NiimbotUuids.CCCD_UUID)
            if (cccd != null) {
                val descDef = CompletableDeferred<Boolean>()
                descriptorDeferred = descDef
                val started = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    createdGatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) ==
                        android.bluetooth.BluetoothStatusCodes.SUCCESS
                } else {
                    @Suppress("DEPRECATION")
                    cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    @Suppress("DEPRECATION")
                    createdGatt.writeDescriptor(cccd)
                }
                if (started) {
                    withTimeoutOrNull(3_000L) { descDef.await() }
                }
            }
            delay(120)
        } catch (e: Exception) {
            disconnect()
            throw e
        }
    }

    private fun findTargetCharacteristic(g: BluetoothGatt): BluetoothGattCharacteristic? {
        val exactService = g.getService(NiimbotUuids.SERVICE_UUID)
        val exactChar = exactService?.getCharacteristic(NiimbotUuids.CHARACTERISTIC_UUID)
        if (exactChar != null) return exactChar

        // Fallback: find any characteristic supporting NOTIFY + WRITE/WRITE_NO_RESPONSE
        for (service in g.services) {
            for (ch in service.characteristics) {
                val props = ch.properties
                val canNotify = (props and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0
                val canWrite = (props and (BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE or BluetoothGattCharacteristic.PROPERTY_WRITE)) != 0
                if (canNotify && canWrite) return ch
            }
        }
        return null
    }

    private fun handleIncomingBytes(bytes: ByteArray) {
        val parsed = parser.feed(bytes)
        for (pkt in parsed) {
            _incomingPackets.tryEmit(pkt)
        }
    }

    fun disconnect() {
        runCatching { gatt?.disconnect() }
        runCatching { gatt?.close() }
        gatt = null
        rwCharacteristic = null
        _linkConnected.value = false
        parser.clear()
    }

    fun maxChunkSize(): Int = (negotiatedMtu - 3).coerceIn(20, 244)

    suspend fun writeRawBytes(bytes: ByteArray, paceDelayMs: Long = 0L) = writeMutex.withLock {
        val g = gatt ?: throw PrinterCommunicationException("打印机未连接")
        val ch = rwCharacteristic ?: throw PrinterCommunicationException("蓝牙通道未就绪")
        val chunkLimit = maxChunkSize()
        val writeType = if ((ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }

        var offset = 0
        while (offset < bytes.size) {
            val end = min(offset + chunkLimit, bytes.size)
            val slice = bytes.copyOfRange(offset, end)
            val wDef = CompletableDeferred<Boolean>()
            writeDeferred = wDef

            val ok = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeCharacteristic(ch, slice, writeType) == android.bluetooth.BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                ch.writeType = writeType
                @Suppress("DEPRECATION")
                ch.value = slice
                @Suppress("DEPRECATION")
                g.writeCharacteristic(ch)
            }

            if (!ok) {
                delay(15)
                // Retry once on transient BLE busy
                val retryOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    g.writeCharacteristic(ch, slice, writeType) == android.bluetooth.BluetoothStatusCodes.SUCCESS
                } else {
                    @Suppress("DEPRECATION")
                    ch.writeType = writeType
                    @Suppress("DEPRECATION")
                    ch.value = slice
                    @Suppress("DEPRECATION")
                    g.writeCharacteristic(ch)
                }
                if (!retryOk) throw PrinterCommunicationException("蓝牙写入失败，请检查打印机连接")
            }

            withTimeoutOrNull(300L) { wDef.await() }
            if (paceDelayMs > 0L) delay(paceDelayMs)
            offset = end
        }
    }

    suspend fun sendOneWay(packet: NiimbotPacket, paceDelayMs: Long = 0L) {
        writeRawBytes(packet.toBytes(), paceDelayMs)
    }

    suspend fun sendAndWait(
        packet: NiimbotPacket,
        expectedResponses: Set<Int>,
        timeoutMs: Long = 4_000L
    ): NiimbotPacket = requestMutex.withLock {
        val waiter = CompletableDeferred<NiimbotPacket>()
        withContext(Dispatchers.IO) {
            val collectorJob = launch(start = CoroutineStart.UNDISPATCHED) {
                val received = _incomingPackets.first { pkt ->
                    pkt.command == ResponseCmd.PRINT_ERROR ||
                        pkt.command == ResponseCmd.NOT_SUPPORTED ||
                        pkt.command in expectedResponses
                }
                waiter.complete(received)
            }
            try {
                writeRawBytes(packet.toBytes())
                val resp = withTimeout(timeoutMs) { waiter.await() }
                if (resp.command == ResponseCmd.PRINT_ERROR) {
                    val code = resp.data.firstOrNull()?.toInt()?.and(0xFF) ?: -1
                    throw PrinterCommunicationException(PrinterErrorDecoder.describe(code), code)
                }
                resp
            } finally {
                collectorJob.cancel()
            }
        }
    }
}
