package com.niimprint.b2pro.cloud

import android.os.Build
import com.niimprint.b2pro.model.BackupSelection
import com.niimprint.b2pro.model.SimpleJson
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class LanPeerInfo(
    val deviceName: String,
    val ip: String,
    val port: Int,
    val boxCount: Int,
    val materialCount: Int,
    val templateCount: Int,
    val pcbCount: Int = 0,
    val recycleCount: Int = 0,
    val hasJlcSession: Boolean = false,
    val lastSeenAt: Long = System.currentTimeMillis()
) {
    val endpointKey: String get() = "$ip:$port"
    val backupUrl: String get() = "http://$ip:$port/backup.json"
}

data class LanShareState(
    val isSharing: Boolean = false,
    val ip: String = "",
    val port: Int = LanSyncEngine.DEFAULT_HTTP_PORT,
    val shareUrl: String = "",
    val downloadCount: Int = 0,
    val boxCount: Int = 0,
    val materialCount: Int = 0,
    val templateCount: Int = 0,
    val pcbCount: Int = 0,
    val recycleCount: Int = 0,
    val hasJlcSession: Boolean = false,
    val jlcUserName: String = "",
    val selection: BackupSelection = BackupSelection(),
    val errorMessage: String? = null
)

data class LanReceiveState(
    val isScanning: Boolean = false,
    val peers: List<LanPeerInfo> = emptyList(),
    val isDownloading: Boolean = false,
    val errorMessage: String? = null
)

/**
 * Zero-dependency LAN peer-to-peer data sync engine for 轻印 Pro:
 * - Sender runs a lightweight embedded HTTP server (TCP 18899) + UDP beacon/probe responder (UDP 18898/18897).
 * - Receiver auto-discovers sharing peers on the same Wi-Fi, OR connects via QR code / manual IP:port,
 *   and fetches `/backup.json` directly into the existing BackupManager preview & merge flow.
 */
object LanSyncEngine {

    const val DEFAULT_HTTP_PORT = 18899
    const val BEACON_UDP_PORT = 18898
    const val PROBE_UDP_PORT = 18897
    private const val APP_TAG = "QingYinProSync"

    fun deviceDisplayName(): String {
        val brand = runCatching { Build.BRAND.orEmpty() }.getOrDefault("")
        val model = runCatching { Build.MODEL.orEmpty() }.getOrDefault("")
        val combined = when {
            model.isBlank() && brand.isBlank() -> "轻印 Pro 设备"
            model.startsWith(brand, ignoreCase = true) -> model
            brand.isBlank() -> model
            else -> "${brand.replaceFirstChar { it.uppercase() }} $model"
        }
        return combined.trim()
    }

    /**
     * Resolves the device's primary LAN IPv4 address (preferring Wi-Fi / wlan0 / 192.168.x.x).
     */
    fun getLocalLanIp(): String {
        var fallback: String? = null
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                val name = iface.name.lowercase()
                val isWifi = name.startsWith("wlan") || name.startsWith("eth") || name.startsWith("ap") || name.startsWith("en")
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (isWifi && (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172."))) {
                            return ip
                        }
                        if (fallback == null) fallback = ip
                    }
                }
            }
        }
        return fallback ?: "127.0.0.1"
    }

    internal fun getBroadcastAddresses(): List<InetAddress> {
        val list = LinkedHashSet<InetAddress>()
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                for (ia in iface.interfaceAddresses) {
                    val b = ia.broadcast
                    if (b is Inet4Address) list.add(b)
                }
            }
        }
        runCatching { list.add(InetAddress.getByName("255.255.255.255")) }
        return list.toList()
    }

    /**
     * Normalizes user-entered IP / host:port / QR URL into a full `http://ip:port/backup.json` URL.
     */
    fun normalizeBackupUrl(rawInput: String): String {
        var s = rawInput.trim()
        if (s.isEmpty()) throw IllegalArgumentException("请输入局域网设备 IP 或地址")
        if (!s.startsWith("http://", ignoreCase = true) && !s.startsWith("https://", ignoreCase = true)) {
            s = "http://$s"
        }
        val url = URL(s)
        val host = url.host
        if (host.isNullOrBlank()) throw IllegalArgumentException("地址格式不正确：$rawInput")
        val port = if (url.port > 0) url.port else DEFAULT_HTTP_PORT
        val path = url.path.orEmpty()
        val finalPath = if (path.isBlank() || path == "/") "/backup.json" else path
        return "${url.protocol}://$host:$port$finalPath"
    }

    /**
     * Downloads raw backup JSON text from a LAN peer URL or IP address.
     */
    fun fetchBackupJson(rawAddress: String): String {
        val targetUrl = normalizeBackupUrl(rawAddress)
        val conn = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8_000
            readTimeout = 15_000
            setRequestProperty("Accept", "application/json, text/plain, */*")
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("对方设备返回错误 (HTTP $code)")
            }
            conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    internal fun buildBeaconJson(
        deviceName: String,
        ip: String,
        port: Int,
        boxCount: Int,
        materialCount: Int,
        templateCount: Int,
        pcbCount: Int = 0,
        recycleCount: Int = 0,
        hasJlcSession: Boolean = false
    ): String = SimpleJson.stringify(
        linkedMapOf(
            "app" to APP_TAG,
            "name" to deviceName,
            "ip" to ip,
            "port" to port,
            "boxes" to boxCount,
            "materials" to materialCount,
            "templates" to templateCount,
            "pcbs" to pcbCount,
            "recycle" to recycleCount,
            "jlc" to hasJlcSession
        )
    )

    internal fun parseBeaconJson(raw: String, senderIp: String? = null): LanPeerInfo? {
        val obj = SimpleJson.asObject(runCatching { SimpleJson.parse(raw) }.getOrNull()) ?: return null
        if (SimpleJson.asString(obj["app"]) != APP_TAG) return null
        val ip = SimpleJson.asString(obj["ip"])?.takeIf { it.isNotBlank() && it != "127.0.0.1" }
            ?: senderIp?.takeIf { it.isNotBlank() }
            ?: return null
        val port = SimpleJson.asInt(obj["port"]) ?: DEFAULT_HTTP_PORT
        return LanPeerInfo(
            deviceName = SimpleJson.asString(obj["name"]).orEmpty().ifBlank { "轻印 Pro 设备" },
            ip = ip,
            port = port,
            boxCount = SimpleJson.asInt(obj["boxes"]) ?: 0,
            materialCount = SimpleJson.asInt(obj["materials"]) ?: 0,
            templateCount = SimpleJson.asInt(obj["templates"]) ?: 0,
            pcbCount = SimpleJson.asInt(obj["pcbs"]) ?: 0,
            recycleCount = SimpleJson.asInt(obj["recycle"]) ?: 0,
            hasJlcSession = SimpleJson.asBoolean(obj["jlc"]) ?: false,
            lastSeenAt = System.currentTimeMillis()
        )
    }

    /**
     * Embedded HTTP backup sharing server + UDP discovery broadcaster/responder.
     */
    class ShareServer(
        initialBackupJsonBytes: ByteArray,
        private val deviceName: String,
        initialBoxCount: Int,
        initialMaterialCount: Int,
        initialTemplateCount: Int,
        initialPcbCount: Int = 0,
        initialRecycleCount: Int = 0,
        initialHasJlcSession: Boolean = false,
        private val onDownloadCountChanged: (Int) -> Unit
    ) {
        @Volatile private var backupJsonBytes: ByteArray = initialBackupJsonBytes
        @Volatile private var boxCount: Int = initialBoxCount
        @Volatile private var materialCount: Int = initialMaterialCount
        @Volatile private var templateCount: Int = initialTemplateCount
        @Volatile private var pcbCount: Int = initialPcbCount
        @Volatile private var recycleCount: Int = initialRecycleCount
        @Volatile private var hasJlcSession: Boolean = initialHasJlcSession

        private val running = AtomicBoolean(false)
        private val downloads = AtomicInteger(0)
        private var serverSocket: ServerSocket? = null
        private var probeSocket: DatagramSocket? = null
        private val threads = ArrayList<Thread>()

        var boundIp: String = "127.0.0.1"
            private set
        var boundPort: Int = DEFAULT_HTTP_PORT
            private set

        fun updatePayload(
            newBytes: ByteArray,
            newBoxCount: Int,
            newMaterialCount: Int,
            newTemplateCount: Int,
            newPcbCount: Int,
            newRecycleCount: Int,
            newHasJlcSession: Boolean
        ) {
            backupJsonBytes = newBytes
            boxCount = newBoxCount
            materialCount = newMaterialCount
            templateCount = newTemplateCount
            pcbCount = newPcbCount
            recycleCount = newRecycleCount
            hasJlcSession = newHasJlcSession
        }

        fun start(): Pair<String, Int> {
            if (!running.compareAndSet(false, true)) return boundIp to boundPort
            val sock = runCatching { ServerSocket(DEFAULT_HTTP_PORT) }
                .getOrElse { ServerSocket(0) }
            sock.soTimeout = 1000
            serverSocket = sock
            boundIp = getLocalLanIp()
            boundPort = sock.localPort

            // 1. HTTP accept loop
            val httpThread = Thread({
                while (running.get()) {
                    try {
                        val client = sock.accept()
                        Thread({ handleHttpClient(client) }, "LanSyncHttpClient").start()
                    } catch (_: SocketTimeoutException) {
                        // check running flag
                    } catch (_: Throwable) {
                        if (!running.get()) break
                    }
                }
            }, "LanSyncHttpAccept").apply { isDaemon = true; start() }
            threads.add(httpThread)

            // 2. UDP periodic beacon broadcaster
            val beaconThread = Thread({
                runCatching {
                    DatagramSocket().use { ds ->
                        ds.broadcast = true
                        while (running.get()) {
                            val currentIp = getLocalLanIp()
                            if (currentIp != "127.0.0.1") boundIp = currentIp
                            val payload = buildBeaconJson(deviceName, boundIp, boundPort, boxCount, materialCount, templateCount, pcbCount, recycleCount, hasJlcSession)
                                .toByteArray(StandardCharsets.UTF_8)
                            for (bAddr in getBroadcastAddresses()) {
                                runCatching {
                                    ds.send(DatagramPacket(payload, payload.size, bAddr, BEACON_UDP_PORT))
                                }
                            }
                            Thread.sleep(1200)
                        }
                    }
                }
            }, "LanSyncBeacon").apply { isDaemon = true; start() }
            threads.add(beaconThread)

            // 3. UDP unicast probe responder (for networks where only receiver->sender probes pass)
            val probeThread = Thread({
                runCatching {
                    val ds = DatagramSocket(null).apply {
                        reuseAddress = true
                        bind(InetSocketAddress(PROBE_UDP_PORT))
                        soTimeout = 1000
                    }
                    probeSocket = ds
                    val buf = ByteArray(512)
                    while (running.get()) {
                        try {
                            val pkt = DatagramPacket(buf, buf.size)
                            ds.receive(pkt)
                            val msg = String(pkt.data, 0, pkt.length, StandardCharsets.UTF_8)
                            if (msg.contains("QingYinProDiscover")) {
                                val reply = buildBeaconJson(deviceName, boundIp, boundPort, boxCount, materialCount, templateCount, pcbCount, recycleCount, hasJlcSession)
                                    .toByteArray(StandardCharsets.UTF_8)
                                ds.send(DatagramPacket(reply, reply.size, pkt.address, pkt.port))
                            }
                        } catch (_: SocketTimeoutException) {
                            // loop
                        }
                    }
                }
            }, "LanSyncProbeResp").apply { isDaemon = true; start() }
            threads.add(probeThread)

            return boundIp to boundPort
        }

        private fun handleHttpClient(socket: Socket) {
            socket.use { s ->
                runCatching {
                    s.soTimeout = 6000
                    val reader = BufferedReader(InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8))
                    val reqLine = reader.readLine() ?: return
                    // Drain HTTP headers
                    while (true) {
                        val line = reader.readLine()
                        if (line.isNullOrEmpty()) break
                    }
                    val path = reqLine.split(" ").getOrNull(1).orEmpty().substringBefore('?')
                    val out = s.getOutputStream()

                    when (path) {
                        "/info" -> {
                            val infoBytes = buildBeaconJson(deviceName, boundIp, boundPort, boxCount, materialCount, templateCount, pcbCount, recycleCount, hasJlcSession)
                                .toByteArray(StandardCharsets.UTF_8)
                            writeHttpResponse(out, "200 OK", "application/json; charset=utf-8", infoBytes)
                        }
                        "/backup.json", "/download" -> {
                            val bytes = backupJsonBytes
                            writeHttpResponse(
                                out,
                                "200 OK",
                                "application/json; charset=utf-8",
                                bytes,
                                extraHeaders = "Content-Disposition: attachment; filename=\"qingyin_backup.json\"\r\n"
                            )
                            onDownloadCountChanged(downloads.incrementAndGet())
                        }
                        else -> {
                            val html = """<!doctype html><html><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
                                <body style="font-family:-apple-system,sans-serif;padding:24px;background:#f2f2f7;color:#111">
                                <h2>轻印 Pro · 局域网数据同步</h2>
                                <p>设备：$deviceName（$boxCount 个物料盒 · $materialCount 种物料 · $templateCount 个模板 · $pcbCount 块 PCB · 回收站 $recycleCount 项）</p>
                                <p><a href="/backup.json" style="display:inline-block;padding:12px 20px;background:#007aff;color:#fff;border-radius:10px;text-decoration:none;font-weight:600">下载备份文件 (backup.json)</a></p>
                                </body></html>""".trimIndent().toByteArray(StandardCharsets.UTF_8)
                            writeHttpResponse(out, "200 OK", "text/html; charset=utf-8", html)
                        }
                    }
                    out.flush()
                }
            }
        }

        private fun writeHttpResponse(
            out: java.io.OutputStream,
            status: String,
            contentType: String,
            body: ByteArray,
            extraHeaders: String = ""
        ) {
            val header = buildString {
                append("HTTP/1.1 ").append(status).append("\r\n")
                append("Content-Type: ").append(contentType).append("\r\n")
                append("Content-Length: ").append(body.size).append("\r\n")
                append("Access-Control-Allow-Origin: *\r\n")
                append("Connection: close\r\n")
                if (extraHeaders.isNotEmpty()) append(extraHeaders)
                append("\r\n")
            }
            out.write(header.toByteArray(StandardCharsets.US_ASCII))
            out.write(body)
        }

        fun stop() {
            running.set(false)
            runCatching { serverSocket?.close() }
            runCatching { probeSocket?.close() }
            serverSocket = null
            probeSocket = null
        }
    }

    /**
     * UDP peer discovery listener + active probe sender for discovering sharing 轻印 Pro devices on LAN.
     */
    class PeerDiscoverer(
        private val onPeerDiscovered: (LanPeerInfo) -> Unit
    ) {
        private val running = AtomicBoolean(false)
        private var beaconSocket: DatagramSocket? = null
        private var probeSocket: DatagramSocket? = null

        fun start() {
            if (!running.compareAndSet(false, true)) return
            val myIp = getLocalLanIp()

            // 1. Listen for periodic beacons on UDP 18898
            Thread({
                runCatching {
                    val ds = DatagramSocket(null).apply {
                        reuseAddress = true
                        bind(InetSocketAddress(BEACON_UDP_PORT))
                        soTimeout = 1000
                    }
                    beaconSocket = ds
                    val buf = ByteArray(1024)
                    while (running.get()) {
                        try {
                            val pkt = DatagramPacket(buf, buf.size)
                            ds.receive(pkt)
                            val raw = String(pkt.data, 0, pkt.length, StandardCharsets.UTF_8)
                            val peer = parseBeaconJson(raw, pkt.address?.hostAddress)
                            if (peer != null && peer.ip != myIp) {
                                onPeerDiscovered(peer)
                            }
                        } catch (_: SocketTimeoutException) {
                            // loop
                        }
                    }
                }
            }, "LanSyncBeaconListen").apply { isDaemon = true; start() }

            // 2. Actively send UDP discovery probes to port 18897 and listen for unicast replies
            Thread({
                runCatching {
                    val ds = DatagramSocket().apply {
                        broadcast = true
                        soTimeout = 700
                    }
                    probeSocket = ds
                    val probeBytes = """{"app":"QingYinProDiscover"}""".toByteArray(StandardCharsets.UTF_8)
                    val buf = ByteArray(1024)
                    var lastSend = 0L
                    while (running.get()) {
                        val now = System.currentTimeMillis()
                        if (now - lastSend >= 1500L) {
                            lastSend = now
                            for (bAddr in getBroadcastAddresses()) {
                                runCatching {
                                    ds.send(DatagramPacket(probeBytes, probeBytes.size, bAddr, PROBE_UDP_PORT))
                                }
                            }
                        }
                        try {
                            val pkt = DatagramPacket(buf, buf.size)
                            ds.receive(pkt)
                            val raw = String(pkt.data, 0, pkt.length, StandardCharsets.UTF_8)
                            val peer = parseBeaconJson(raw, pkt.address?.hostAddress)
                            if (peer != null && peer.ip != myIp) {
                                onPeerDiscovered(peer)
                            }
                        } catch (_: SocketTimeoutException) {
                            // continue
                        }
                    }
                }
            }, "LanSyncActiveProbe").apply { isDaemon = true; start() }
        }

        fun stop() {
            running.set(false)
            runCatching { beaconSocket?.close() }
            runCatching { probeSocket?.close() }
            beaconSocket = null
            probeSocket = null
        }
    }
}
