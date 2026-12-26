package np.org.batomesh.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import np.org.batomesh.crypto.BatoCrypto
import np.org.batomesh.crypto.NodeIdentity
import np.org.batomesh.protocol.BatoPacket
import np.org.batomesh.protocol.BatoPayload
import np.org.batomesh.protocol.BatoWireCodec
import np.org.batomesh.protocol.MeshRateLimiter
import np.org.batomesh.protocol.SyncDigest

enum class IngestResult {
    ACCEPTED_NEW,
    DUPLICATE,
    REJECTED_INVALID_SIGNATURE,
    REJECTED_EXPIRED,
    REJECTED_MAX_HOPS,
    REJECTED_RATE_LIMIT
}

class PacketRepository(private val db: BatoDatabase) {

    private val rateLimiter = MeshRateLimiter()

    private val _packets = MutableStateFlow<List<StoredPacket>>(emptyList())
    val packets: StateFlow<List<StoredPacket>> = _packets.asStateFlow()

    private val _identity = MutableStateFlow(loadOrCreateIdentity())
    val identity: StateFlow<NodeIdentity> = _identity.asStateFlow()

    private val _convoyChannels = MutableStateFlow<List<ConvoyChannel>>(emptyList())
    val convoyChannels: StateFlow<List<ConvoyChannel>> = _convoyChannels.asStateFlow()

    private val _companions = MutableStateFlow<List<PairedCompanion>>(emptyList())
    val companions: StateFlow<List<PairedCompanion>> = _companions.asStateFlow()

    private val _relayedTodayCount = MutableStateFlow(0)
    val relayedTodayCount: StateFlow<Int> = _relayedTodayCount.asStateFlow()

    init {
        refreshFromDb()
    }

    private fun loadOrCreateIdentity(): NodeIdentity {
        val existing = db.loadIdentity()
        return if (existing != null) {
            BatoCrypto.identityFromSeed(existing.first, existing.second)
        } else {
            val fresh = BatoCrypto.generateIdentity("NepalNode")
            db.saveIdentity(fresh.edSeed, fresh.alias)
            fresh
        }
    }

    fun rotateIdentity(newAlias: String = _identity.value.alias): NodeIdentity {
        val fresh = BatoCrypto.generateIdentity(newAlias)
        db.saveIdentity(fresh.edSeed, fresh.alias)
        _identity.value = fresh
        return fresh
    }

    fun updateAlias(alias: String) {
        val cur = _identity.value
        db.saveIdentity(cur.edSeed, alias)
        _identity.value = cur.copy(alias = alias)
    }

    fun restoreIdentityFromSeed(seed: ByteArray, alias: String): NodeIdentity {
        val id = BatoCrypto.identityFromSeed(seed, alias)
        db.saveIdentity(id.edSeed, id.alias)
        _identity.value = id
        return id
    }

    fun addConvoyChannel(name: String, passphrase: String): ConvoyChannel {
        val chIdHex = BatoCrypto.deriveChannelId(passphrase).joinToString("") { "%02x".format(it) }
        db.saveConvoyChannel(chIdHex, name, passphrase)
        val updated = db.loadConvoyChannels()
        _convoyChannels.value = updated
        return ConvoyChannel(chIdHex, name, passphrase)
    }

    fun generateCompanionInviteCode(groupName: String, passphrase: String): String {
        val id = _identity.value
        val safeName = groupName.trim().replace("|", "-").ifBlank { id.alias }
        val safePass = passphrase.trim().replace("|", "-")
        addConvoyChannel(safeName, safePass)
        val chIdHex = BatoCrypto.deriveChannelId(safePass).joinToString("") { "%02x".format(it) }
        db.saveCompanion(id.shortIdHex, "$safeName (Host)", chIdHex, safePass)
        _companions.value = db.loadCompanions()
        return "BATOPAIR1|$safeName|${id.shortIdHex}|$safePass"
    }

    fun pairWithCompanionCode(code: String): PairedCompanion? {
        val parts = code.trim().split("|")
        if (parts.size < 4 || parts[0] != "BATOPAIR1") return null
        val name = parts[1].trim().ifBlank { "Companion" }
        val peerId = parts[2].trim().ifBlank { "peer" }
        val pass = parts.subList(3, parts.size).joinToString("|").trim()
        if (pass.isEmpty()) return null
        val ch = addConvoyChannel(name, pass)
        db.saveCompanion(peerId, name, ch.channelIdHex, pass)
        val updated = db.loadCompanions()
        _companions.value = updated
        return updated.firstOrNull { it.peerIdHex == peerId }
    }

    fun refreshFromDb() {
        db.purgeExpired()
        _packets.value = db.loadAllValidPackets()
        _convoyChannels.value = db.loadConvoyChannels()
        _companions.value = db.loadCompanions()
    }

    fun ingestWireBytes(wireBytes: ByteArray, receivedVia: String, incrementHopOnRelay: Boolean = true): IngestResult {
        val packet = runCatching { BatoWireCodec.decode(wireBytes) }.getOrNull()
            ?: return IngestResult.REJECTED_INVALID_SIGNATURE
        return ingestPacket(packet, receivedVia, incrementHopOnRelay)
    }

    fun ingestPacket(
        packet: BatoPacket,
        receivedVia: String,
        incrementHopOnRelay: Boolean = true
    ): IngestResult {
        if (packet.isExpired()) return IngestResult.REJECTED_EXPIRED
        if (packet.hopCount > packet.maxHops) return IngestResult.REJECTED_MAX_HOPS
        if (!BatoCrypto.verifyPacketSignature(packet)) return IngestResult.REJECTED_INVALID_SIGNATURE
        if (!rateLimiter.allowPacket(packet)) return IngestResult.REJECTED_RATE_LIMIT

        val storedPacket = if (incrementHopOnRelay && receivedVia != "LOCAL") {
            if (!packet.canRelay()) return IngestResult.REJECTED_MAX_HOPS
            packet.withIncrementedHop()
        } else {
            packet
        }

        val inserted = db.upsertPacket(storedPacket, receivedVia)
        if (!inserted) return IngestResult.DUPLICATE

        if (receivedVia != "LOCAL") {
            _relayedTodayCount.value = _relayedTodayCount.value + 1
        }
        refreshFromDb()
        return IngestResult.ACCEPTED_NEW
    }

    fun currentInventoryHash8(): ByteArray {
        return SyncDigest.computeInventoryHash8(_packets.value.map { it.packet })
    }

    fun currentDigestBytes(): ByteArray {
        val ids = _packets.value.map { it.packet.packetId }
        return SyncDigest.encodeDigest(ids)
    }

    fun computeDeltaForPeer(remoteDigestBytes: ByteArray): List<BatoPacket> {
        val remoteIds = SyncDigest.decodeDigest(remoteDigestBytes).toSet()
        return SyncDigest.computeDeltaForPeer(_packets.value.map { it.packet }, remoteIds)
    }

    fun resolvePayload(packet: BatoPacket): BatoPayload? {
        if (packet.isPublicChannel) {
            return BatoPayload.fromCborBytes(packet.payload)
        }
        val ch = _convoyChannels.value.firstOrNull { it.channelIdHex == packet.channelIdHex }
            ?: return null
        return BatoCrypto.decryptConvoyPayload(packet, ch.passphrase)
    }
}
