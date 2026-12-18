package np.org.batomesh.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import np.org.batomesh.data.GeoUtils
import np.org.batomesh.protocol.PacketType
import np.org.batomesh.protocol.RoadStatus
import np.org.batomesh.ui.BatoText
import np.org.batomesh.ui.MeshViewModel
import np.org.batomesh.ui.theme.ClearEmerald
import np.org.batomesh.ui.theme.EmergencyCrimson
import np.org.batomesh.ui.theme.SignalAmber
import np.org.batomesh.ui.theme.SkyCyan
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun RadarMapScreen(vm: MeshViewModel, strings: BatoText, isNepali: Boolean) {
    val packets by vm.packets.collectAsState()
    val userLoc by vm.userLocation.collectAsState()
    val heading by vm.compassHeading.collectAsState()
    val mbtilesUri by vm.selectedMbtilesUri.collectAsState()
    var useMbtilesView by remember { mutableStateOf(false) }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            vm.setMbtilesUri(uri.toString())
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = strings.radarTitle,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = !useMbtilesView,
                onClick = { useMbtilesView = false },
                label = { Text(strings.offlineVectorMode) }
            )
            FilterChip(
                selected = useMbtilesView,
                onClick = { useMbtilesView = true },
                label = { Text(strings.mbtilesMode) }
            )
        }

        if (!useMbtilesView) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "Heading: ${heading.toInt()}° ${GeoUtils.cardinalDirection(heading.toDouble())} • Scale: 100 km",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary
                    )
                    Spacer(Modifier.height(8.dp))
                    Canvas(
                        modifier = Modifier
                            .size(250.dp)
                            .padding(8.dp)
                    ) {
                        val center = Offset(size.width / 2f, size.height / 2f)
                        val maxR = size.minDimension / 2f

                        // Concentric rings (25km, 50km, 100km)
                        listOf(0.33f, 0.66f, 1.0f).forEach { frac ->
                            drawCircle(
                                color = SkyCyan.copy(alpha = 0.3f),
                                radius = maxR * frac,
                                center = center,
                                style = Stroke(width = 2f)
                            )
                        }

                        // Crosshairs rotated by -heading
                        val northRad = Math.toRadians(-heading.toDouble() - 90.0)
                        val northEnd = Offset(
                            center.x + (maxR * cos(northRad)).toFloat(),
                            center.y + (maxR * sin(northRad)).toFloat()
                        )
                        drawLine(EmergencyCrimson, center, northEnd, strokeWidth = 3f)

                        // Center self dot
                        drawCircle(ClearEmerald, radius = 7f, center = center)

                        // Plot packets
                        packets.forEach { sp ->
                            val pkt = sp.packet
                            val payload = vm.repository.resolvePayload(pkt)
                            val distKm = GeoUtils.distanceKm(userLoc.lat, userLoc.lon, pkt.latitude, pkt.longitude)
                            val bearing = GeoUtils.bearingDegrees(userLoc.lat, userLoc.lon, pkt.latitude, pkt.longitude)
                            val relAngleRad = Math.toRadians(bearing - heading.toDouble() - 90.0)
                            val normR = (distKm / 100.0).coerceIn(0.08, 0.96)
                            val bx = center.x + (maxR * normR * cos(relAngleRad)).toFloat()
                            val by = center.y + (maxR * normR * sin(relAngleRad)).toFloat()

                            val blipColor = when {
                                pkt.packetType == PacketType.SOS_BEACON -> EmergencyCrimson
                                payload?.roadStatus == RoadStatus.CLEARED -> ClearEmerald
                                else -> SignalAmber
                            }
                            drawCircle(blipColor, radius = 9f, center = Offset(bx, by))
                        }
                    }
                }
            }
        } else {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "MapLibre Offline Tile Loader",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "BatoMesh works 100% offline with zero downloaded maps using the Vector Radar. " +
                            "Optionally select a local Nepal .mbtiles or .pmtiles archive from device storage.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Button(onClick = { filePicker.launch(arrayOf("*/*")) }) {
                        Text(strings.loadMbtiles)
                    }
                    if (mbtilesUri != null) {
                        Text(
                            text = "Active local tile archive: $mbtilesUri",
                            style = MaterialTheme.typography.labelSmall,
                            color = ClearEmerald
                        )
                    }
                }
            }
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(packets.take(12), key = { it.packet.packetIdHex }) { sp ->
                val pkt = sp.packet
                val payload = vm.repository.resolvePayload(pkt)
                val distKm = GeoUtils.distanceKm(userLoc.lat, userLoc.lon, pkt.latitude, pkt.longitude)
                val brg = GeoUtils.bearingDegrees(userLoc.lat, userLoc.lon, pkt.latitude, pkt.longitude)
                ListItem(
                    headlineContent = {
                        Text(
                            text = payload?.let { if (isNepali) it.hazardType.labelNe else it.hazardType.labelEn }
                                ?: "Encrypted Convoy Packet"
                        )
                    },
                    supportingContent = {
                        Text("${GeoUtils.formatDistance(distKm)} ${GeoUtils.cardinalDirection(brg)} (${brg.toInt()}°) • ${pkt.altitudeM}m")
                    }
                )
            }
        }
    }
}
