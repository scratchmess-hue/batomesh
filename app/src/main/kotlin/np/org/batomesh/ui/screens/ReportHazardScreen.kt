package np.org.batomesh.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import np.org.batomesh.data.NepalCorridors
import np.org.batomesh.protocol.HazardType
import np.org.batomesh.protocol.RoadStatus
import np.org.batomesh.ui.BatoText
import np.org.batomesh.ui.MeshViewModel
import np.org.batomesh.ui.theme.ClearEmerald
import np.org.batomesh.ui.theme.EmergencyCrimson
import np.org.batomesh.ui.theme.SignalAmber

@Composable
fun ReportHazardScreen(vm: MeshViewModel, strings: BatoText, isNepali: Boolean) {
    val userLoc by vm.userLocation.collectAsState()
    var selectedHazard by remember { mutableStateOf(HazardType.LANDSLIDE) }
    var selectedStatus by remember { mutableStateOf(RoadStatus.BLOCKED_ALL) }
    var selectedCorridor by remember { mutableStateOf("PRITHVI") }
    var note by remember { mutableStateOf("") }

    val quickTiles = listOf(
        HazardType.LANDSLIDE to EmergencyCrimson,
        HazardType.TRAFFIC_BLOCK to SignalAmber,
        HazardType.BRIDGE_FLOOD to EmergencyCrimson,
        HazardType.ROAD_CLEARED to ClearEmerald,
        HazardType.FUEL_EV_OPEN to ClearEmerald,
        HazardType.SOS_EMERGENCY to EmergencyCrimson
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = strings.reportTitle,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )

        Text(
            text = "GPS: ${"%.5f".format(userLoc.lat)}, ${"%.5f".format(userLoc.lon)} • ${userLoc.altitudeM}m (${if (userLoc.isLiveGps) "Live" else "Cached"})",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary
        )

        // 2-column oversized gloves-friendly tiles
        for (rowIdx in quickTiles.indices step 2) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                for (col in 0..1) {
                    val (hazard, accent) = quickTiles[rowIdx + col]
                    val isSelected = selectedHazard == hazard
                    ElevatedCard(
                        onClick = {
                            selectedHazard = hazard
                            if (hazard == HazardType.ROAD_CLEARED) selectedStatus = RoadStatus.CLEARED
                            if (hazard == HazardType.SOS_EMERGENCY) selectedStatus = RoadStatus.BLOCKED_ALL
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(76.dp),
                        colors = CardDefaults.elevatedCardColors(
                            containerColor = if (isSelected) accent.copy(alpha = 0.25f)
                            else MaterialTheme.colorScheme.surfaceVariant
                        )
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(10.dp)
                        ) {
                            Text(
                                text = if (isNepali) hazard.labelNe else hazard.labelEn,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (isSelected) accent else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }

        Text(text = strings.selectCorridor, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            NepalCorridors.all.forEach { corridor ->
                FilterChip(
                    selected = selectedCorridor == corridor.id,
                    onClick = {
                        selectedCorridor = corridor.id
                        vm.setCorridor(corridor.id)
                    },
                    label = { Text(if (isNepali) corridor.nameNe else corridor.nameEn) }
                )
            }
        }

        Text(text = strings.selectStatus, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                RoadStatus.BLOCKED_ALL,
                RoadStatus.TWO_WHEELER_OK,
                RoadStatus.ONE_WAY,
                RoadStatus.CLEARED
            ).forEach { st ->
                FilterChip(
                    selected = selectedStatus == st,
                    onClick = { selectedStatus = st },
                    label = { Text(if (isNepali) st.labelNe else st.labelEn) }
                )
            }
        }

        OutlinedTextField(
            value = note,
            onValueChange = { if (it.length <= 72) note = it },
            label = { Text(strings.optionalNote) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )

        Button(
            onClick = {
                vm.broadcastHazard(selectedHazard, selectedStatus, selectedCorridor, note)
                note = ""
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = SignalAmber,
                contentColor = Color.Black
            )
        ) {
            Text(strings.broadcastNow, fontWeight = FontWeight.Bold)
        }
    }
}
