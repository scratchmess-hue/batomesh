package np.org.batomesh.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import np.org.batomesh.crypto.BatoCrypto
import np.org.batomesh.protocol.BatoWireCodec
import np.org.batomesh.transport.OpticalQrBridge
import np.org.batomesh.ui.BatoText
import np.org.batomesh.ui.MeshViewModel
import np.org.batomesh.ui.theme.ClearEmerald
import np.org.batomesh.ui.theme.SignalAmber

@Composable
fun DiagnosticsScreen(vm: MeshViewModel, strings: BatoText, isNepali: Boolean) {
    val context = LocalContext.current
    val identity by vm.identity.collectAsState()
    val packets by vm.packets.collectAsState()
    val blePeers by vm.blePeers.collectAsState()

    var qrImportText by remember { mutableStateOf("") }
    var exportedQrText by remember { mutableStateOf<String?>(null) }
    var aliasEdit by remember(identity.alias) { mutableStateOf(identity.alias) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                text = strings.diagTitle,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        }

        // Offline APK Share + Multi-Hop Simulator
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { vm.shareApkOffline(context) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = ClearEmerald, contentColor = Color.Black)
                    ) {
                        Text(strings.shareApkOffline, fontWeight = FontWeight.Bold)
                    }
                    FilledTonalButton(
                        onClick = { vm.runSimulation() },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(strings.runSimulation)
                    }
                }
            }
        }

        // Node Identity & Key Backup / Reset
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Node Identity (Ed25519 + X25519)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        text = "Short ID: ${identity.shortIdHex} • PubKey: ${identity.fullPubKeyHex.take(24)}...",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = aliasEdit,
                            onValueChange = { aliasEdit = it },
                            label = { Text("Alias") },
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                        Button(onClick = { vm.repository.updateAlias(aliasEdit) }) {
                            Text("Save")
                        }
                    }
                    OutlinedButton(onClick = { vm.repository.rotateIdentity(aliasEdit) }) {
                        Text("Rotate Ephemeral Keypair")
                    }
                }
            }
        }

        // Optical QR Bridge
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(strings.qrBridge, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (packets.isNotEmpty()) {
                        FilledTonalButton(onClick = {
                            exportedQrText = OpticalQrBridge.encodePacketToQrString(packets.first().packet)
                        }) {
                            Text("Encode Latest Packet to Base45/Zlib QR")
                        }
                    }
                    if (exportedQrText != null) {
                        Text(
                            text = exportedQrText!!,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = SignalAmber
                        )
                    }
                    OutlinedTextField(
                        value = qrImportText,
                        onValueChange = { qrImportText = it },
                        label = { Text("Paste BATO1:... QR String") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(onClick = {
                        if (vm.importQrString(qrImportText)) {
                            qrImportText = ""
                        }
                    }) {
                        Text("Verify & Import QR Packet")
                    }
                }
            }
        }

        // BLE Peers RSSI
        item {
            Text(
                text = "BLE Peers (${blePeers.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }
        items(blePeers.values.toList(), key = { it.address }) { peer ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("${peer.address} • RSSI: ${peer.rssi} dBm", fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "Inv: ${peer.beacon?.inventoryHashHex ?: "n/a"} • Cached: ${peer.beacon?.cachedCount ?: 0}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }

        // Raw Wire Inspector
        item {
            Text(
                text = "Packet Wire Inspector (${packets.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }
        items(packets.take(10), key = { it.packet.packetIdHex }) { sp ->
            val pkt = sp.packet
            val wire = remember(pkt.packetIdHex, pkt.hopCount) { BatoWireCodec.encode(pkt) }
            val sigOk = remember(pkt.packetIdHex) { BatoCrypto.verifyPacketSignature(pkt) }
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "${pkt.packetType.name} • ${wire.size}B • hops=${pkt.hopCount}/${pkt.maxHops} • via=${sp.receivedVia}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "ID: ${pkt.packetIdHex} • Sig: ${if (sigOk) "VALID" else "INVALID"}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = "HEX: ${wire.take(24).joinToString("") { "%02x".format(it) }}...",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
