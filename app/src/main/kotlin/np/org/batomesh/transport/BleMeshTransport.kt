package np.org.batomesh.transport

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import np.org.batomesh.data.PacketRepository
import np.org.batomesh.protocol.BatoPacket
import np.org.batomesh.protocol.BatoWireCodec
import np.org.batomesh.protocol.PacketType
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class BleScanMode {
    HIGHWAY_FAST_PASS,
    TREK_BATTERY_SAVER
}

data class DiscoveredBlePeer(
    val address: String,
    val rssi: Int,
    val beacon: BatoWireCodec.BleBeaconInfo?,
    val lastSeenMs: Long
)

/**
 * Layer 1 — Native Bluetooth LE Mesh (Peripheral GATT Server + Advertiser & Central Scanner + GATT Client).
 */
@SuppressLint("MissingPermission")
class BleMeshTransport(
    private val context: Context,
    private val repository: PacketRepository
) {
    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? get() = bluetoothManager?.adapter

    private var gattServer: BluetoothGattServer? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private var scanner: BluetoothLeScanner? = null
    private var activeScanCallback: ScanCallback? = null
    private var activeAdvCallback: AdvertiseCallback? = null

    private val _peers = MutableStateFlow<Map<String, DiscoveredBlePeer>>(emptyMap())
    val peers: StateFlow<Map<String, DiscoveredBlePeer>> = _peers.asStateFlow()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val chunkBuffers = ConcurrentHashMap<String, Array<ByteArray?>>()
    private val lastSyncedInventory = ConcurrentHashMap<String, String>()

    fun start(scanMode: BleScanMode) {
        val bt = adapter ?: return
        if (!bt.isEnabled) return
        stop()
        runCatching {
            startGattServer()
            startAdvertising(scanMode)
            startScanning(scanMode)
            _isRunning.value = true
        }
    }

    fun stop() {
        _isRunning.value = false
        runCatching {
            activeScanCallback?.let { scanner?.stopScan(it) }
            activeAdvCallback?.let { advertiser?.stopAdvertising(it) }
            gattServer?.close()
        }
        activeScanCallback = null
        activeAdvCallback = null
        gattServer = null
    }

    fun refreshAdvertisement(scanMode: BleScanMode) {
        if (!_isRunning.value) return
        runCatching {
            activeAdvCallback?.let { advertiser?.stopAdvertising(it) }
            startAdvertising(scanMode)
        }
    }

    private fun startGattServer() {
        val mgr = bluetoothManager ?: return
        val server = mgr.openGattServer(context, object : BluetoothGattServerCallback() {
            override fun onCharacteristicReadRequest(
                device: BluetoothDevice,
                requestId: Int,
                offset: Int,
                characteristic: BluetoothGattCharacteristic
            ) {
                if (characteristic.uuid == CHAR_DIGEST_UUID) {
                    val digest = repository.currentDigestBytes()
                    val slice = if (offset < digest.size) digest.copyOfRange(offset, digest.size) else ByteArray(0)
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, slice)
                } else {
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_FAILURE, offset, null)
                }
            }

            override fun onCharacteristicWriteRequest(
                device: BluetoothDevice,
                requestId: Int,
                characteristic: BluetoothGattCharacteristic,
                preparedWrite: Boolean,
                responseNeeded: Boolean,
                offset: Int,
                value: ByteArray?
            ) {
                if (characteristic.uuid == CHAR_PACKET_UUID && value != null) {
                    handleIncomingBlePayload(device.address, value)
                }
                if (responseNeeded) {
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, null)
                }
            }
        }) ?: return

        val service = BluetoothGattService(SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        val digestChar = BluetoothGattCharacteristic(
            CHAR_DIGEST_UUID,
            BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ
        )
        val packetChar = BluetoothGattCharacteristic(
            CHAR_PACKET_UUID,
            BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
            BluetoothGattCharacteristic.PERMISSION_WRITE
        )
        service.addCharacteristic(digestChar)
        service.addCharacteristic(packetChar)
        server.addService(service)
        gattServer = server
    }

    private fun handleIncomingBlePayload(address: String, value: ByteArray) {
        // Check multi-chunk header [0xBA, 0x70, seq, total]
        if (value.size >= 4 && value[0] == 0xBA.toByte() && value[1] == 0x70.toByte()) {
            val seq = value[2].toInt() and 0xFF
            val total = value[3].toInt() and 0xFF
            if (total in 1..32 && seq < total) {
                val arr = chunkBuffers.getOrPut(address) { arrayOfNulls(total) }
                if (arr.size == total) {
                    arr[seq] = value.copyOfRange(4, value.size)
                    if (arr.all { it != null }) {
                        val full = ByteArrayOutputStream()
                        arr.forEach { full.write(it!!) }
                        chunkBuffers.remove(address)
                        repository.ingestWireBytes(full.toByteArray(), "BLE:$address")
                    }
                }
            }
        } else {
            repository.ingestWireBytes(value, "BLE:$address")
        }
    }

    private fun startAdvertising(scanMode: BleScanMode) {
        val bt = adapter ?: return
        advertiser = bt.bluetoothLeAdvertiser ?: return
        val packets = repository.packets.value.map { it.packet }
        val activeSos = packets.any { it.packetType == PacketType.SOS_BEACON && !it.isExpired() }
        val beaconBytes = BatoWireCodec.buildBleBeaconData(
            inventoryHash8 = repository.currentInventoryHash8(),
            cachedCount = packets.size,
            activeSos = activeSos,
            highwayFastPass = scanMode == BleScanMode.HIGHWAY_FAST_PASS,
            nodeShortId4 = repository.identity.value.edPublicKey.copyOfRange(0, 4)
        )

        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(
                if (scanMode == BleScanMode.HIGHWAY_FAST_PASS)
                    AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY
                else
                    AdvertiseSettings.ADVERTISE_MODE_BALANCED
            )
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(true)
            .build()

        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceUuid(ParcelUuid(SERVICE_UUID))
            .addServiceData(ParcelUuid(SERVICE_UUID), beaconBytes)
            .build()

        val cb = object : AdvertiseCallback() {}
        activeAdvCallback = cb
        advertiser?.startAdvertising(settings, data, cb)
    }

    private fun startScanning(scanMode: BleScanMode) {
        val bt = adapter ?: return
        scanner = bt.bluetoothLeScanner ?: return

        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(SERVICE_UUID))
            .build()

        val settings = ScanSettings.Builder()
            .setScanMode(
                if (scanMode == BleScanMode.HIGHWAY_FAST_PASS)
                    ScanSettings.SCAN_MODE_LOW_LATENCY
                else
                    ScanSettings.SCAN_MODE_LOW_POWER
            )
            .build()

        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val addr = result.device.address
                val svcData = result.scanRecord?.getServiceData(ParcelUuid(SERVICE_UUID))
                val beacon = svcData?.let { BatoWireCodec.parseBleBeaconData(it) }
                val updated = _peers.value.toMutableMap()
                updated[addr] = DiscoveredBlePeer(
                    address = addr,
                    rssi = result.rssi,
                    beacon = beacon,
                    lastSeenMs = System.currentTimeMillis()
                )
                _peers.value = updated

                // Delta-sync via GATT if peer inventory hash differs from what we last synced
                val remoteInv = beacon?.inventoryHashHex
                if (remoteInv != null && lastSyncedInventory[addr] != remoteInv) {
                    lastSyncedInventory[addr] = remoteInv
                    connectAndSyncPeer(result.device)
                }
            }
        }
        activeScanCallback = cb
        scanner?.startScan(listOf(filter), settings, cb)
    }

    private fun connectAndSyncPeer(device: BluetoothDevice) {
        val transport = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) BluetoothDevice.TRANSPORT_LE else 0
        device.connectGatt(context, false, object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    gatt.requestMtu(512)
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    gatt.close()
                }
            }

            override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
                gatt.discoverServices()
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    gatt.disconnect()
                    return
                }
                val svc = gatt.getService(SERVICE_UUID)
                val digestChar = svc?.getCharacteristic(CHAR_DIGEST_UUID)
                if (digestChar != null) {
                    gatt.readCharacteristic(digestChar)
                } else {
                    gatt.disconnect()
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int
            ) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    gatt.disconnect()
                    return
                }
                val remoteDigest = characteristic.value ?: ByteArray(0)
                val delta = repository.computeDeltaForPeer(remoteDigest)
                val packetChar = gatt.getService(SERVICE_UUID)?.getCharacteristic(CHAR_PACKET_UUID)
                if (packetChar == null || delta.isEmpty()) {
                    gatt.disconnect()
                    return
                }
                pushNextPacket(gatt, packetChar, delta, 0)
            }

            private fun pushNextPacket(
                gatt: BluetoothGatt,
                char: BluetoothGattCharacteristic,
                delta: List<BatoPacket>,
                idx: Int
            ) {
                if (idx >= delta.size) {
                    gatt.disconnect()
                    return
                }
                val wire = BatoWireCodec.encode(delta[idx])
                val chunks = BatoWireCodec.chunkForBle(wire, 180)
                for (chunk in chunks) {
                    char.value = chunk
                    char.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                    gatt.writeCharacteristic(char)
                }
                pushNextPacket(gatt, char, delta, idx + 1)
            }
        }, transport)
    }

    companion object {
        val SERVICE_UUID: UUID = UUID.fromString("B4700001-4E50-4D45-5348-000000000001")
        val CHAR_DIGEST_UUID: UUID = UUID.fromString("B4700002-4E50-4D45-5348-000000000001")
        val CHAR_PACKET_UUID: UUID = UUID.fromString("B4700003-4E50-4D45-5348-000000000001")
    }
}
