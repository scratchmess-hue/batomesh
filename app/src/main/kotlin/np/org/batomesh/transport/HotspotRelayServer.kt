package np.org.batomesh.transport

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import np.org.batomesh.crypto.BatoCrypto
import np.org.batomesh.data.PacketRepository
import np.org.batomesh.protocol.BatoPayload
import np.org.batomesh.protocol.BatoWireCodec
import np.org.batomesh.protocol.HazardType
import np.org.batomesh.protocol.PacketType
import np.org.batomesh.protocol.RoadStatus
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class HotspotState(
    val running: Boolean = false,
    val ssid: String = "",
    val passphrase: String = "",
    val serverUrl: String = "",
    val clientsServed: Int = 0,
    val statusNote: String = "Off"
)

/**
 * Xender-style Local Wi-Fi Hotspot + Embedded HTTP/Mesh Relay Server (port 8845).
 *
 * Allows any nearby phone (with or without BatoMesh installed) to:
 * 1. Connect to the local-only Wi-Fi Hotspot (or same LAN/hotspot)
 * 2. Browse live mesh feed & broadcast messages via browser (http://<ip>:8845)
 * 3. Download the BatoMesh APK offline (http://<ip>:8845/batomesh.apk)
 * 4. Sync raw binary mesh packets (/api/packets)
 */
class HotspotRelayServer(
    private val context: Context,
    private val repository: PacketRepository
) {
    private val _state = MutableStateFlow(HotspotState())
    val state: StateFlow<HotspotState> = _state.asStateFlow()

    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var hotspotReservation: WifiManager.LocalOnlyHotspotReservation? = null
    private val executor = Executors.newCachedThreadPool()

    @SuppressLint("MissingPermission")
    fun start(tryLocalHotspot: Boolean = true) {
        if (running.getAndSet(true)) return
        startHttpServer()

        if (tryLocalHotspot && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val wifiMgr = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            if (wifiMgr != null) {
                try {
                    wifiMgr.startLocalOnlyHotspot(object : WifiManager.LocalOnlyHotspotCallback() {
                        override fun onStarted(reservation: WifiManager.LocalOnlyHotspotReservation) {
                            hotspotReservation = reservation
                            val ssid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                reservation.softApConfiguration.ssid ?: "BatoMesh-AP"
                            } else {
                                @Suppress("DEPRECATION")
                                reservation.wifiConfiguration?.SSID ?: "BatoMesh-AP"
                            }
                            val pass = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                reservation.softApConfiguration.passphrase ?: ""
                            } else {
                                @Suppress("DEPRECATION")
                                reservation.wifiConfiguration?.preSharedKey ?: ""
                            }
                            val ip = findLocalIpv4() ?: "192.168.43.1"
                            _state.value = _state.value.copy(
                                running = true,
                                ssid = ssid,
                                passphrase = pass,
                                serverUrl = "http://$ip:$PORT",
                                statusNote = "Local Hotspot Active"
                            )
                        }

                        override fun onStopped() {
                            hotspotReservation = null
                            if (running.get()) {
                                val ip = findLocalIpv4() ?: "127.0.0.1"
                                _state.value = _state.value.copy(
                                    ssid = "",
                                    passphrase = "",
                                    serverUrl = "http://$ip:$PORT",
                                    statusNote = "LAN Relay Active (Hotspot stopped)"
                                )
                            }
                        }

                        override fun onFailed(reason: Int) {
                            val ip = findLocalIpv4() ?: "192.168.43.1"
                            _state.value = _state.value.copy(
                                running = true,
                                serverUrl = "http://$ip:$PORT",
                                statusNote = "LAN Relay Active (turn on Phone Hotspot to share)"
                            )
                        }
                    }, Handler(Looper.getMainLooper()))
                    return
                } catch (_: Throwable) {
                    // Fall back to LAN/tethering HTTP relay mode
                }
            }
        }

        val ip = findLocalIpv4() ?: "192.168.43.1"
        _state.value = HotspotState(
            running = true,
            serverUrl = "http://$ip:$PORT",
            statusNote = "LAN Relay Active"
        )
    }

    fun stop() {
        running.set(false)
        runCatching { hotspotReservation?.close() }
        hotspotReservation = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        _state.value = HotspotState(running = false, statusNote = "Off")
    }

    private fun startHttpServer() {
        executor.execute {
            try {
                val ss = ServerSocket(PORT)
                serverSocket = ss
                val ip = findLocalIpv4() ?: "192.168.43.1"
                _state.value = _state.value.copy(
                    running = true,
                    serverUrl = "http://$ip:$PORT",
                    statusNote = "Relay Server Listening (:$PORT)"
                )
                while (running.get() && !ss.isClosed) {
                    val client = runCatching { ss.accept() }.getOrNull() ?: break
                    executor.execute { handleClient(client) }
                }
            } catch (e: Exception) {
                if (running.get()) {
                    _state.value = _state.value.copy(statusNote = "Server error: ${e.message}")
                }
            }
        }
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 6000
            val reader = BufferedReader(InputStreamReader(s.getInputStream()))
            val reqLine = reader.readLine() ?: return
            val parts = reqLine.split(" ")
            val method = parts.getOrNull(0) ?: "GET"
            val path = parts.getOrNull(1) ?: "/"

            var contentLength = 0
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.lowercase().startsWith("content-length:")) {
                    contentLength = line.substringAfter(":").trim().toIntOrNull() ?: 0
                }
            }

            val body = if (contentLength in 1..65536) {
                val buf = CharArray(contentLength)
                var read = 0
                while (read < contentLength) {
                    val n = reader.read(buf, read, contentLength - read)
                    if (n <= 0) break
                    read += n
                }
                String(buf, 0, read)
            } else ""

            _state.value = _state.value.copy(clientsServed = _state.value.clientsServed + 1)

            val out = s.getOutputStream()
            when {
                path.startsWith("/batomesh.apk") -> {
                    val apkFile = File(context.applicationInfo.sourceDir)
                    val bytes = apkFile.readBytes()
                    val header = "HTTP/1.1 200 OK\r\n" +
                        "Content-Type: application/vnd.android.package-archive\r\n" +
                        "Content-Disposition: attachment; filename=\"BatoMesh.apk\"\r\n" +
                        "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                    out.write(header.toByteArray())
                    out.write(bytes)
                    out.flush()
                }
                path.startsWith("/api/packets") && method == "GET" -> {
                    val lines = repository.packets.value.map {
                        Base64.getEncoder().encodeToString(BatoWireCodec.encode(it.packet))
                    }.joinToString("\n")
                    writeResponse(out, "text/plain; charset=utf-8", lines)
                }
                path.startsWith("/broadcast") && method == "POST" -> {
                    val params = parseForm(body)
                    val msg = params["msg"]?.trim().orEmpty()
                    val alias = params["alias"]?.trim().orEmpty().ifBlank { "HotspotGuest" }
                    if (msg.isNotEmpty()) {
                        val pkt = BatoCrypto.createSignedPacket(
                            identity = repository.identity.value,
                            packetType = PacketType.CONVOY_CHAT,
                            payloadObj = BatoPayload(
                                hazardType = HazardType.CHAT_NOTE,
                                roadStatus = RoadStatus.UNKNOWN,
                                corridorId = "HOTSPOT",
                                note = msg.take(160),
                                authorAlias = alias.take(24)
                            ),
                            lat = 27.7172,
                            lon = 85.3240,
                            altitudeM = 1350,
                            ttlHours = 24
                        )
                        repository.ingestPacket(pkt, "WIFI_HOTSPOT", incrementHopOnRelay = false)
                    }
                    val redirect = "HTTP/1.1 303 See Other\r\nLocation: /\r\nConnection: close\r\n\r\n"
                    out.write(redirect.toByteArray())
                    out.flush()
                }
                else -> {
                    writeResponse(out, "text/html; charset=utf-8", renderPortalHtml())
                }
            }
        }
    }

    private fun parseForm(body: String): Map<String, String> =
        body.split("&").mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) null
            else URLDecoder.decode(pair.substring(0, idx), "UTF-8") to
                URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
        }.toMap()

    private fun writeResponse(out: java.io.OutputStream, contentType: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 200 OK\r\nContent-Type: $contentType\r\n" +
            "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        out.write(header.toByteArray())
        out.write(bytes)
        out.flush()
    }

    private fun renderPortalHtml(): String {
        val items = repository.packets.value.take(25).joinToString("") { sp ->
            val pl = repository.resolvePayload(sp.packet)
            val title = escapeHtml(pl?.hazardType?.labelEn ?: sp.packet.packetType.name)
            val note = escapeHtml(pl?.note ?: "[Encrypted Convoy Packet]")
            val alias = escapeHtml(pl?.authorAlias?.ifBlank { sp.packet.authorKeyHex.take(8) } ?: sp.packet.authorKeyHex.take(8))
            "<div class='card'><div class='meta'>$title • $alias • ${sp.packet.hopCount} hops</div><div class='msg'>$note</div></div>"
        }
        return """
            <!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
            <title>BatoMesh Hotspot Relay</title>
            <style>
            body{background:#0b1120;color:#f8fafc;font-family:system-ui,sans-serif;margin:0;padding:16px}
            .card{background:#131c31;border:1px solid #2a3b5c;border-radius:12px;padding:12px;margin:10px 0}
            .meta{color:#38bdf8;font-size:12px;margin-bottom:4px}.msg{font-size:15px}
            input,button{width:100%;box-sizing:border-box;padding:10px;border-radius:8px;border:1px solid #2a3b5c;margin:6px 0;font-size:14px}
            input{background:#0b1120;color:#fff}button{background:#10b981;color:#0b1120;font-weight:700;border:none}
            a.dl{display:block;text-align:center;background:#f59e0b;color:#0b1120;padding:10px;border-radius:8px;text-decoration:none;font-weight:700;margin:10px 0}
            </style></head><body>
            <h2>BatoMesh Offline Hotspot Relay</h2>
            <a class="dl" href="/batomesh.apk">⬇ Download BatoMesh APK (Offline)</a>
            <form method="POST" action="/broadcast" class="card">
              <input name="alias" placeholder="Your name / callsign">
              <input name="msg" placeholder="Broadcast any message to the mesh..." required>
              <button type="submit">📡 Broadcast to Mesh</button>
            </form>
            $items
            </body></html>
        """.trimIndent()
    }

    private fun escapeHtml(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun findLocalIpv4(): String? {
        return runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            ifaces.asSequence()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList().asSequence() }
                .filterIsInstance<Inet4Address>()
                .map { it.hostAddress }
                .firstOrNull { !it.isNullOrBlank() && !it.startsWith("127.") }
        }.getOrNull()
    }

    companion object {
        const val PORT = 8845
    }
}
