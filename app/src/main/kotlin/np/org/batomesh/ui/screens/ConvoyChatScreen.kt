package np.org.batomesh.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import np.org.batomesh.data.BikramSambat
import np.org.batomesh.protocol.PacketType
import np.org.batomesh.ui.BatoText
import np.org.batomesh.ui.MeshViewModel
import np.org.batomesh.ui.theme.ClearEmerald
import np.org.batomesh.ui.theme.SignalAmber

@Composable
fun ConvoyChatScreen(vm: MeshViewModel, strings: BatoText, isNepali: Boolean) {
    val packets by vm.packets.collectAsState()
    val convoys by vm.convoyChannels.collectAsState()

    var selectedPassphrase by remember { mutableStateOf<String?>(null) }
    var selectedChannelIdHex by remember { mutableStateOf("00000000") }
    var messageInput by remember { mutableStateOf("") }
    var showJoinDialog by remember { mutableStateOf(false) }

    val chatMessages = remember(packets, selectedChannelIdHex) {
        packets.filter {
            it.packet.channelIdHex == selectedChannelIdHex &&
                (it.packet.packetType == PacketType.CONVOY_CHAT || selectedChannelIdHex != "00000000")
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = strings.convoyTitle,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            FilledTonalButton(onClick = { showJoinDialog = true }) {
                Text("+ Convoy")
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = selectedChannelIdHex == "00000000",
                onClick = {
                    selectedChannelIdHex = "00000000"
                    selectedPassphrase = null
                },
                label = { Text(strings.publicMeshChannel) }
            )
            convoys.forEach { ch ->
                FilterChip(
                    selected = selectedChannelIdHex == ch.channelIdHex,
                    onClick = {
                        selectedChannelIdHex = ch.channelIdHex
                        selectedPassphrase = ch.passphrase
                    },
                    label = { Text("🔒 ${ch.name}") }
                )
            }
        }

        Text(
            text = if (selectedPassphrase == null) {
                "Open signed mesh broadcast (Ed25519)"
            } else {
                "E2E Encrypted (ChaCha20-Poly1305) • Blindly relayed by public nodes"
            },
            style = MaterialTheme.typography.labelSmall,
            color = if (selectedPassphrase == null) SignalAmber else ClearEmerald
        )

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(chatMessages, key = { it.packet.packetIdHex }) { sp ->
                val payload = vm.repository.resolvePayload(sp.packet)
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "${payload?.authorAlias?.ifBlank { sp.packet.authorKeyHex.take(8) } ?: sp.packet.authorKeyHex.take(8)} • ${sp.packet.hopCount} hops",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        Text(
                            text = payload?.note ?: "[Encrypted payload — passphrase required]",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = BikramSambat.formatDualTimestamp(sp.packet.timestampUtc, isNepali),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = messageInput,
                onValueChange = { if (it.length <= 72) messageInput = it },
                placeholder = { Text("Message...") },
                modifier = Modifier.weight(1f),
                singleLine = true
            )
            Button(
                onClick = {
                    vm.sendChatMessage(messageInput, selectedPassphrase)
                    messageInput = ""
                },
                modifier = Modifier.height(56.dp)
            ) {
                Text("Send")
            }
        }
    }

    if (showJoinDialog) {
        var name by remember { mutableStateOf("") }
        var pass by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showJoinDialog = false },
            title = { Text(strings.joinOrCreateConvoy) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Convoy Name (e.g. Mustang Riders)") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = pass,
                        onValueChange = { pass = it },
                        label = { Text("Shared Passphrase") },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    vm.joinConvoyChannel(name, pass)
                    showJoinDialog = false
                }) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showJoinDialog = false }) { Text("Cancel") }
            }
        )
    }
}
