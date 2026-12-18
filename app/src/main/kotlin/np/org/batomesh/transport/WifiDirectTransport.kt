package np.org.batomesh.transport

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import np.org.batomesh.data.PacketRepository
import np.org.batomesh.protocol.BatoWireCodec
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * Layer 2 — Wi-Fi Direct (WifiP2pManager) Bulk Burst Transport for stationary hubs
 * (checkposts, bus parks, teahouses, convoy camps).
 */
@SuppressLint("MissingPermission")
class WifiDirectTransport(
    private val context: Context,
    private val repository: PacketRepository
) {
    private val manager = context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private var channel: WifiP2pManager.Channel? = null
    private var serverSocket: ServerSocket? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _p2pPeersCount = MutableStateFlow(0)
    val p2pPeersCount: StateFlow<Int> = _p2pPeersCount.asStateFlow()

    private val _isActive = MutableStateFlow(false)
    val isActive: StateFlow<Boolean> = _isActive.asStateFlow()

    fun startHubSync() {
        val mgr = manager ?: return
        channel = mgr.initialize(context, context.mainLooper, null)
        _isActive.value = true
        startTcpServer()
        discoverPeers()
    }

    fun stop() {
        _isActive.value = false
        runCatching { serverSocket?.close() }
        serverSocket = null
        val ch = channel ?: return
        runCatching { manager?.stopPeerDiscovery(ch, null) }
    }

    fun discoverPeers() {
        val mgr = manager ?: return
        val ch = channel ?: return
        mgr.discoverPeers(ch, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                mgr.requestPeers(ch) { peerList ->
                    _p2pPeersCount.value = peerList.deviceList.size
                    val first = peerList.deviceList.firstOrNull()
                    if (first != null) {
                        val config = WifiP2pConfig().apply { deviceAddress = first.deviceAddress }
                        mgr.connect(ch, config, null)
                    }
                }
            }
            override fun onFailure(reason: Int) {}
        })
    }

    private fun startTcpServer() {
        scope.launch {
            runCatching {
                val ss = ServerSocket(SYNC_PORT)
                serverSocket = ss
                while (_isActive.value && !ss.isClosed) {
                    val client = ss.accept()
                    launch { handlePeerSocket(client) }
                }
            }
        }
    }

    fun syncWithGroupOwner(hostAddress: String) {
        scope.launch {
            runCatching {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(hostAddress, SYNC_PORT), 4000)
                    handlePeerSocket(socket)
                }
            }
        }
    }

    private fun handlePeerSocket(socket: Socket) {
        socket.use { s ->
            val input = DataInputStream(s.getInputStream())
            val output = DataOutputStream(s.getOutputStream())

            // 1. Exchange digest
            val myDigest = repository.currentDigestBytes()
            output.writeInt(myDigest.size)
            output.write(myDigest)
            output.flush()

            val remoteDigestLen = input.readInt().coerceIn(0, 65536)
            val remoteDigest = ByteArray(remoteDigestLen)
            input.readFully(remoteDigest)

            // 2. Send delta packets
            val delta = repository.computeDeltaForPeer(remoteDigest)
            output.writeInt(delta.size)
            for (pkt in delta) {
                val wire = BatoWireCodec.encode(pkt)
                output.writeInt(wire.size)
                output.write(wire)
            }
            output.flush()

            // 3. Receive peer delta packets
            val incomingCount = input.readInt().coerceIn(0, 500)
            repeat(incomingCount) {
                val len = input.readInt().coerceIn(0, 65536)
                val wire = ByteArray(len)
                input.readFully(wire)
                repository.ingestWireBytes(wire, "WIFI_P2P")
            }
        }
    }

    companion object {
        const val SYNC_PORT = 47470
    }
}
