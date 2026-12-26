package np.org.batomesh.transport

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import np.org.batomesh.data.PacketRepository

data class RadioReadiness(
    val bluetoothEnabled: Boolean,
    val locationEnabled: Boolean,
    val wifiEnabled: Boolean,
    val permissionsGranted: Boolean,
    val batteryUnrestricted: Boolean
) {
    val allReady: Boolean
        get() = bluetoothEnabled && locationEnabled && permissionsGranted
}

/**
 * Orchestrates BatoMesh's 4 transport layers:
 * 1. Native BLE Mesh (Primary)
 * 2. Wi-Fi Direct Bulk Burst
 * 3. Optical QR Bridge
 * 4. 2G SMS Emergency Composer
 */
class MeshTransportManager(
    private val context: Context,
    val repository: PacketRepository
) {
    val bleTransport = BleMeshTransport(context, repository)
    val wifiDirectTransport = WifiDirectTransport(context, repository)
    val hotspotRelay = HotspotRelayServer(context, repository)

    private val _scanMode = MutableStateFlow(BleScanMode.HIGHWAY_FAST_PASS)
    val scanMode: StateFlow<BleScanMode> = _scanMode.asStateFlow()

    private val _meshActive = MutableStateFlow(false)
    val meshActive: StateFlow<Boolean> = _meshActive.asStateFlow()

    private val _radioReadiness = MutableStateFlow(computeRadioReadiness())
    val radioReadiness: StateFlow<RadioReadiness> = _radioReadiness.asStateFlow()

    fun checkRadioReadiness(): RadioReadiness =
        computeRadioReadiness().also { _radioReadiness.value = it }

    private fun computeRadioReadiness(): RadioReadiness {
        val btMgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val btOn = btMgr?.adapter?.isEnabled == true

        val locMgr = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        val locOn = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            locMgr?.isLocationEnabled == true
        } else {
            @Suppress("DEPRECATION")
            locMgr?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true
        }

        val wifiMgr = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val wifiOn = wifiMgr?.isWifiEnabled == true

        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batOk = pm?.isIgnoringBatteryOptimizations(context.packageName) == true

        val permsOk = requiredPermissions().all { perm ->
            ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }

        return RadioReadiness(
            bluetoothEnabled = btOn,
            locationEnabled = locOn,
            wifiEnabled = wifiOn,
            permissionsGranted = permsOk,
            batteryUnrestricted = batOk
        )
    }

    fun startMesh() {
        checkRadioReadiness()
        _meshActive.value = true
        bleTransport.start(_scanMode.value)
    }

    fun stopMesh() {
        _meshActive.value = false
        bleTransport.stop()
        wifiDirectTransport.stop()
        hotspotRelay.stop()
    }

    fun setScanMode(mode: BleScanMode) {
        _scanMode.value = mode
        if (_meshActive.value) {
            bleTransport.start(mode)
        }
    }

    fun notifyInventoryChanged() {
        if (_meshActive.value) {
            bleTransport.refreshAdvertisement(_scanMode.value)
        }
    }

    companion object {
        fun requiredPermissions(): List<String> {
            val list = mutableListOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                list.add(Manifest.permission.BLUETOOTH_SCAN)
                list.add(Manifest.permission.BLUETOOTH_ADVERTISE)
                list.add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                list.add(Manifest.permission.NEARBY_WIFI_DEVICES)
                list.add(Manifest.permission.POST_NOTIFICATIONS)
            }
            return list
        }
    }
}
