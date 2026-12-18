package np.org.batomesh.ui

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import np.org.batomesh.BatoMeshApp
import np.org.batomesh.crypto.BatoCrypto
import np.org.batomesh.data.ConvoyChannel
import np.org.batomesh.data.IngestResult
import np.org.batomesh.data.StoredPacket
import np.org.batomesh.protocol.*
import np.org.batomesh.service.BatoMeshService
import np.org.batomesh.transport.*
import java.io.File

data class GeoPoint(
    val lat: Double = 27.7172,
    val lon: Double = 85.3240,
    val altitudeM: Int = 1350,
    val isLiveGps: Boolean = false
)

class MeshViewModel(application: Application) : AndroidViewModel(application), SensorEventListener {

    private val app = application as BatoMeshApp
    val repository = app.repository
    val transportManager = app.transportManager

    val packets: StateFlow<List<StoredPacket>> = repository.packets
    val identity = repository.identity
    val convoyChannels: StateFlow<List<ConvoyChannel>> = repository.convoyChannels
    val relayedToday = repository.relayedTodayCount
    val blePeers = transportManager.bleTransport.peers
    val meshActive = transportManager.meshActive
    val scanMode = transportManager.scanMode
    val radioReadiness = transportManager.radioReadiness

    private val _isNepali = MutableStateFlow(false)
    val isNepali: StateFlow<Boolean> = _isNepali.asStateFlow()

    private val _myCorridor = MutableStateFlow("PRITHVI")
    val myCorridor: StateFlow<String> = _myCorridor.asStateFlow()

    private val _userLocation = MutableStateFlow(GeoPoint())
    val userLocation: StateFlow<GeoPoint> = _userLocation.asStateFlow()

    private val _compassHeading = MutableStateFlow(0f)
    val compassHeading: StateFlow<Float> = _compassHeading.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _selectedMbtilesUri = MutableStateFlow<String?>(null)
    val selectedMbtilesUri: StateFlow<String?> = _selectedMbtilesUri.asStateFlow()

    private val sensorManager = application.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val locationManager = application.getSystemService(Context.LOCATION_SERVICE) as? LocationManager

    private val locationListener = LocationListener { loc: Location ->
        _userLocation.value = GeoPoint(
            lat = loc.latitude,
            lon = loc.longitude,
            altitudeM = loc.altitude.toInt(),
            isLiveGps = true
        )
    }

    init {
        startSensorsAndLocation()
    }

    @SuppressLint("MissingPermission")
    fun startSensorsAndLocation() {
        sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let { sensor ->
            sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
        }
        runCatching {
            val lastGps = locationManager?.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: locationManager?.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            if (lastGps != null) {
                _userLocation.value = GeoPoint(
                    lat = lastGps.latitude,
                    lon = lastGps.longitude,
                    altitudeM = lastGps.altitude.toInt(),
                    isLiveGps = true
                )
            }
            locationManager?.requestLocationUpdates(LocationManager.GPS_PROVIDER, 5000L, 10f, locationListener)
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type == Sensor.TYPE_ROTATION_VECTOR) {
            val rotMat = FloatArray(9)
            SensorManager.getRotationMatrixFromVector(rotMat, event.values)
            val orientation = FloatArray(3)
            SensorManager.getOrientation(rotMat, orientation)
            val deg = (Math.toDegrees(orientation[0].toDouble()).toFloat() + 360f) % 360f
            _compassHeading.value = deg
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onCleared() {
        sensorManager?.unregisterListener(this)
        runCatching { locationManager?.removeUpdates(locationListener) }
        super.onCleared()
    }

    fun toggleLanguage() {
        _isNepali.value = !_isNepali.value
    }

    fun setCorridor(id: String) {
        _myCorridor.value = id
    }

    fun refreshRadios() {
        transportManager.checkRadioReadiness()
    }

    fun toggleMeshService() {
        if (meshActive.value) {
            BatoMeshService.stop(app)
        } else {
            BatoMeshService.start(app)
        }
    }

    fun setScanMode(mode: BleScanMode) {
        transportManager.setScanMode(mode)
    }

    fun broadcastHazard(
        hazardType: HazardType,
        roadStatus: RoadStatus,
        corridorId: String,
        note: String
    ) {
        val loc = _userLocation.value
        val pType = when (hazardType) {
            HazardType.SOS_EMERGENCY -> PacketType.SOS_BEACON
            HazardType.WEATHER_TRAIL -> PacketType.WEATHER_TRAIL
            else -> PacketType.ROAD_HAZARD
        }
        val ttl = when (pType) {
            PacketType.SOS_BEACON -> 72
            PacketType.ROAD_HAZARD -> if (hazardType == HazardType.LANDSLIDE) 24 else 6
            else -> 24
        }
        val pkt = BatoCrypto.createSignedPacket(
            identity = identity.value,
            packetType = pType,
            payloadObj = BatoPayload(
                hazardType = hazardType,
                roadStatus = roadStatus,
                corridorId = corridorId,
                note = note.trim(),
                authorAlias = identity.value.alias
            ),
            lat = loc.lat,
            lon = loc.lon,
            altitudeM = loc.altitudeM,
            ttlHours = ttl
        )
        repository.ingestPacket(pkt, "LOCAL", incrementHopOnRelay = false)
        transportManager.notifyInventoryChanged()
        _statusBanner.value = "Signed & queued ${pkt.packetIdHex.take(8)} to mesh"
    }

    fun corroboratePacket(original: BatoPacket, stillBlocked: Boolean) {
        val loc = _userLocation.value
        val origPayload = repository.resolvePayload(original) ?: return
        val status = if (stillBlocked) origPayload.roadStatus else RoadStatus.CLEARED
        val hazard = if (stillBlocked) origPayload.hazardType else HazardType.ROAD_CLEARED
        val note = if (stillBlocked) "Confirmed still blocked" else "Verified cleared by passing node"
        val pkt = BatoCrypto.createSignedPacket(
            identity = identity.value,
            packetType = PacketType.CORROBORATION,
            payloadObj = BatoPayload(
                hazardType = hazard,
                roadStatus = status,
                corridorId = origPayload.corridorId,
                note = note,
                authorAlias = identity.value.alias,
                refPacketIdHex = original.packetIdHex
            ),
            lat = loc.lat,
            lon = loc.lon,
            altitudeM = loc.altitudeM,
            ttlHours = 12
        )
        repository.ingestPacket(pkt, "LOCAL", incrementHopOnRelay = false)
        transportManager.notifyInventoryChanged()
        _statusBanner.value = "Corroboration signed (${pkt.packetIdHex.take(8)})"
    }

    fun sendChatMessage(text: String, channelPassphrase: String?) {
        if (text.isBlank()) return
        val loc = _userLocation.value
        val pkt = BatoCrypto.createSignedPacket(
            identity = identity.value,
            packetType = PacketType.CONVOY_CHAT,
            payloadObj = BatoPayload(
                hazardType = HazardType.CHAT_NOTE,
                roadStatus = RoadStatus.UNKNOWN,
                corridorId = _myCorridor.value,
                note = text.trim(),
                authorAlias = identity.value.alias
            ),
            lat = loc.lat,
            lon = loc.lon,
            altitudeM = loc.altitudeM,
            ttlHours = 24,
            channelPassphrase = channelPassphrase
        )
        repository.ingestPacket(pkt, "LOCAL", incrementHopOnRelay = false)
        transportManager.notifyInventoryChanged()
    }

    fun joinConvoyChannel(name: String, passphrase: String) {
        if (name.isBlank() || passphrase.isBlank()) return
        repository.addConvoyChannel(name.trim(), passphrase.trim())
        _statusBanner.value = "Joined encrypted convoy: ${name.trim()}"
    }

    fun runSimulation() {
        val report = MeshSimulator.runMultiHopSimulation(repository)
        transportManager.notifyInventoryChanged()
        _statusBanner.value =
            "Sim: ${report.acceptedNew}/${report.packetsInjected} new packets synced • Tampered rejected=${report.tamperedRejected}"
    }

    fun importQrString(qrText: String): Boolean {
        val pkt = OpticalQrBridge.decodeQrStringToPacket(qrText)
        if (pkt == null) {
            _statusBanner.value = "Invalid BatoMesh QR payload"
            return false
        }
        val res = repository.ingestPacket(pkt, "OPTICAL_QR", incrementHopOnRelay = true)
        _statusBanner.value = "QR Import: $res"
        return res == IngestResult.ACCEPTED_NEW || res == IngestResult.DUPLICATE
    }

    fun setMbtilesUri(uriString: String) {
        _selectedMbtilesUri.value = uriString
        _statusBanner.value = "Loaded local map source: $uriString"
    }

    fun shareApkOffline(context: Context) {
        runCatching {
            val sourceApk = File(context.applicationInfo.sourceDir)
            val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
            val exportApk = File(exportDir, "BatoMesh-v1.0.0.apk")
            sourceApk.copyTo(exportApk, overwrite = true)

            val uri = FileProvider.getUriForFile(
                context,
                "np.org.batomesh.fileprovider",
                exportApk
            )
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/vnd.android.package-archive"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "BatoMesh Offline Mesh APK")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(shareIntent, "Share BatoMesh APK Offline").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }.onFailure {
            _statusBanner.value = "APK export error: ${it.message}"
        }
    }

    fun clearStatusBanner() {
        _statusBanner.value = null
    }
}
