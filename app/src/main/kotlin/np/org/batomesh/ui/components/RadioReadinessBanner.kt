package np.org.batomesh.ui.components

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import np.org.batomesh.transport.RadioReadiness
import np.org.batomesh.ui.BatoText
import np.org.batomesh.ui.theme.EmergencyCrimson
import np.org.batomesh.ui.theme.SignalAmber

@Composable
fun RadioReadinessBanner(
    readiness: RadioReadiness,
    strings: BatoText,
    onRequestPermissions: () -> Unit,
    onRefresh: () -> Unit
) {
    if (readiness.allReady && readiness.batteryUnrestricted) return
    val context = LocalContext.current

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (!readiness.allReady) EmergencyCrimson.copy(alpha = 0.16f)
            else SignalAmber.copy(alpha = 0.16f)
        )
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = strings.radioBannerTitle,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!readiness.permissionsGranted) {
                    FilledTonalButton(onClick = onRequestPermissions) {
                        Text("Permissions")
                    }
                }
                if (!readiness.bluetoothEnabled) {
                    FilledTonalButton(onClick = {
                        runCatching {
                            context.startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            })
                        }
                    }) {
                        Text("Enable BT")
                    }
                }
                if (!readiness.locationEnabled) {
                    FilledTonalButton(onClick = {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            })
                        }
                    }) {
                        Text("Enable GPS")
                    }
                }
                if (!readiness.batteryUnrestricted) {
                    OutlinedButton(onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                    data = Uri.parse("package:${context.packageName}")
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                            )
                        }
                    }) {
                        Text("Battery OK")
                    }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onRefresh) {
                    Text("↻")
                }
            }
        }
    }
}
