package np.org.batomesh.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import np.org.batomesh.crypto.BatoCrypto
import np.org.batomesh.data.BikramSambat
import np.org.batomesh.data.GeoUtils
import np.org.batomesh.data.NepalCorridors
import np.org.batomesh.data.StoredPacket
import np.org.batomesh.protocol.HazardType
import np.org.batomesh.protocol.PacketType
import np.org.batomesh.protocol.RoadStatus
import np.org.batomesh.transport.BleScanMode
import np.org.batomesh.transport.SmsEmergencyComposer
import np.org.batomesh.ui.BatoText
import np.org.batomesh.ui.MeshViewModel
import np.org.batomesh.ui.theme.ClearEmerald
import np.org.batomesh.ui.theme.EmergencyCrimson
import np.org.batomesh.ui.theme.SignalAmber
import np.org.batomesh.ui.theme.SkyCyan

private enum class FeedFilter { ALL, LANDSLIDE, BLOCK, SOS, MY_CORRIDOR }

@Composable
fun LiveFeedScreen(vm: MeshViewModel, strings: BatoText, isNepali: Boolean) {
    val packets by vm.packets.collectAsState()
    val meshActive by vm.meshActive.collectAsState()
    val scanMode by vm.scanMode.collectAsState()
    val blePeers by vm.blePeers.collectAsState()
    val relayedToday by vm.relayedToday.collectAsState()
    val userLoc by vm.userLocation.collectAsState()
    val myCorridor by vm.myCorridor.collectAsState()
    var filter by remember { mutableStateOf(FeedFilter.ALL) }

    val filtered = remember(packets, filter, myCorridor) {
        packets.filter { sp ->
            val pkt = sp.packet
            if (!pkt.isPublicChannel) return@filter false
            val payload = vm.repository.resolvePayload(pkt) ?: return@filter false
            when (filter) {
                FeedFilter.ALL -> true
                FeedFilter.LANDSLIDE -> payload.hazardType == HazardType.LANDSLIDE
                FeedFilter.BLOCK -> payload.roadStatus == RoadStatus.BLOCKED_ALL || payload.hazardType == HazardType.TRAFFIC_BLOCK
                FeedFilter.SOS -> pkt.packetType == PacketType.SOS_BEACON || payload.hazardType == HazardType.SOS_EMERGENCY
                FeedFilter.MY_CORRIDOR -> payload.corridorId.equals(myCorridor, ignoreCase = true)
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            MeshPulseHeader(
                meshActive = meshActive,
                scanMode = scanMode,
                peersCount = blePeers.size,
                relayedToday = relayedToday,
                cachedCount = packets.size,
                strings = strings,
                onToggleMesh = { vm.toggleMeshService() },
                onSelectScanMode = { vm.setScanMode(it) }
            )
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = filter == FeedFilter.ALL,
                    onClick = { filter = FeedFilter.ALL },
                    label = { Text(strings.filterAll) }
                )
                FilterChip(
                    selected = filter == FeedFilter.LANDSLIDE,
                    onClick = { filter = FeedFilter.LANDSLIDE },
                    label = { Text(strings.filterLandslide) }
                )
                FilterChip(
                    selected = filter == FeedFilter.BLOCK,
                    onClick = { filter = FeedFilter.BLOCK },
                    label = { Text(strings.filterBlock) }
                )
                FilterChip(
                    selected = filter == FeedFilter.SOS,
                    onClick = { filter = FeedFilter.SOS },
                    label = { Text(strings.filterSos) }
                )
                FilterChip(
                    selected = filter == FeedFilter.MY_CORRIDOR,
                    onClick = { filter = FeedFilter.MY_CORRIDOR },
                    label = { Text("${strings.filterCorridor} ($myCorridor)") }
                )
            }
        }

        if (filtered.isEmpty()) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = if (isNepali) "अहिले कुनै मेस सूचना छैन।" else "No mesh alerts cached yet.",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (isNepali) {
                                "रिपोर्ट ट्याबबाट सूचना पठाउनुहोस् वा निदान ट्याबमा सिमुलेसन चलाउनुहोस्।"
                            } else {
                                "Broadcast a report in the Report tab or run Multi-Hop Simulation in Mesh tab."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(filtered, key = { it.packet.packetIdHex }) { sp ->
                AlertPacketCard(
                    stored = sp,
                    vm = vm,
                    userLat = userLoc.lat,
                    userLon = userLoc.lon,
                    strings = strings,
                    isNepali = isNepali
                )
            }
        }
    }
}

@Composable
private fun MeshPulseHeader(
    meshActive: Boolean,
    scanMode: BleScanMode,
    peersCount: Int,
    relayedToday: Int,
    cachedCount: Int,
    strings: BatoText,
    onToggleMesh: () -> Unit,
    onSelectScanMode: (BleScanMode) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = if (meshActive) "● ${strings.meshActive}" else "○ ${strings.meshPaused}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (meshActive) ClearEmerald else SignalAmber
                    )
                    Text(
                        text = "${strings.peersSeen}: $peersCount  •  ${strings.relayed}: $relayedToday  •  ${strings.cached}: $cachedCount",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Button(
                    onClick = onToggleMesh,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (meshActive) EmergencyCrimson else ClearEmerald
                    )
                ) {
                    Text(if (meshActive) "Stop" else "Start")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = scanMode == BleScanMode.HIGHWAY_FAST_PASS,
                    onClick = { onSelectScanMode(BleScanMode.HIGHWAY_FAST_PASS) },
                    label = { Text(strings.highwayMode) }
                )
                FilterChip(
                    selected = scanMode == BleScanMode.TREK_BATTERY_SAVER,
                    onClick = { onSelectScanMode(BleScanMode.TREK_BATTERY_SAVER) },
                    label = { Text(strings.trekMode) }
                )
            }
        }
    }
}

@Composable
private fun AlertPacketCard(
    stored: StoredPacket,
    vm: MeshViewModel,
    userLat: Double,
    userLon: Double,
    strings: BatoText,
    isNepali: Boolean
) {
    val context = LocalContext.current
    val pkt = stored.packet
    val payload = remember(pkt.packetIdHex) { vm.repository.resolvePayload(pkt) } ?: return
    val sigOk = remember(pkt.packetIdHex) { BatoCrypto.verifyPacketSignature(pkt) }

    val distKm = GeoUtils.distanceKm(userLat, userLon, pkt.latitude, pkt.longitude)
    val bearing = GeoUtils.bearingDegrees(userLat, userLon, pkt.latitude, pkt.longitude)
    val dir = GeoUtils.cardinalDirection(bearing)
    val statusColor = when (payload.roadStatus) {
        RoadStatus.BLOCKED_ALL -> EmergencyCrimson
        RoadStatus.TWO_WHEELER_OK, RoadStatus.ONE_WAY -> SignalAmber
        RoadStatus.CLEARED -> ClearEmerald
        RoadStatus.UNKNOWN -> SkyCyan
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isNepali) payload.hazardType.labelNe else payload.hazardType.labelEn,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Surface(
                    color = statusColor.copy(alpha = 0.2f),
                    shape = MaterialTheme.shapes.small
                ) {
                    Text(
                        text = if (isNepali) payload.roadStatus.labelNe else payload.roadStatus.labelEn,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        color = statusColor,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Text(
                text = "${NepalCorridors.displayName(payload.corridorId, isNepali)} • ${GeoUtils.formatDistance(distKm)} $dir (${bearing.toInt()}°) • ${pkt.altitudeM}m",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary
            )

            if (payload.note.isNotBlank()) {
                Text(text = payload.note, style = MaterialTheme.typography.bodyMedium)
            }

            Text(
                text = "${BikramSambat.formatDualTimestamp(pkt.timestampUtc, isNepali)} • Relayed via ${pkt.hopCount} hops",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (sigOk) "✓ ${strings.verifiedEd25519}" else "✗ Invalid Sig",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (sigOk) ClearEmerald else EmergencyCrimson
                )
                if (pkt.packetType == PacketType.SOS_BEACON || payload.hazardType == HazardType.LANDSLIDE) {
                    TextButton(onClick = { SmsEmergencyComposer.launchSmsComposer(context, pkt, payload) }) {
                        Text(strings.smsFallback)
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { vm.corroboratePacket(pkt, stillBlocked = true) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(strings.confirmBlocked, maxLines = 1)
                }
                Button(
                    onClick = { vm.corroboratePacket(pkt, stillBlocked = false) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = ClearEmerald, contentColor = Color.Black)
                ) {
                    Text(strings.markCleared, maxLines = 1)
                }
            }
        }
    }
}
