package np.org.batomesh.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/**
 * Big-Endian Open Wire Codec for BatoMesh v1.
 * Fixed overhead = 77 bytes header + 64 bytes Ed25519 signature = 141 bytes.
 */
object BatoWireCodec {

    const val HEADER_SIZE = 77
    const val SIGNATURE_SIZE = 64
    const val MIN_PACKET_SIZE = HEADER_SIZE + SIGNATURE_SIZE

    fun computePacketId(
        payload: ByteArray,
        timestampUtc: Long,
        authorPubKey: ByteArray
    ): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(payload)
        val tsBytes = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(timestampUtc).array()
        md.update(tsBytes)
        md.update(authorPubKey)
        return md.digest().copyOfRange(0, 16)
    }

    /**
     * Canonical bytes signed by Ed25519. Excludes mutable `hopCount` so relay nodes
     * can increment hopCount without invalidating the author's signature.
     */
    fun buildSignedRegion(packet: BatoPacket): ByteArray {
        val buf = ByteBuffer.allocate(76 + packet.payload.size).order(ByteOrder.BIG_ENDIAN)
        buf.put(packet.version)
        buf.put(packet.packetId)
        buf.put(packet.packetType.code)
        buf.put(packet.channelId)
        buf.put(packet.authorPubKey)
        buf.putLong(packet.timestampUtc)
        buf.putInt(packet.latE6)
        buf.putInt(packet.lonE6)
        buf.putShort(packet.altitudeM)
        buf.put((packet.ttlHours and 0xFF).toByte())
        buf.put((packet.maxHops and 0xFF).toByte())
        buf.putShort((packet.payload.size and 0xFFFF).toShort())
        buf.put(packet.payload)
        return buf.array()
    }

    fun encode(packet: BatoPacket): ByteArray {
        require(packet.packetId.size == 16) { "packetId must be 16 bytes" }
        require(packet.channelId.size == 4) { "channelId must be 4 bytes" }
        require(packet.authorPubKey.size == 32) { "authorPubKey must be 32 bytes" }
        require(packet.signature.size == 64) { "signature must be 64 bytes" }

        val buf = ByteBuffer.allocate(HEADER_SIZE + packet.payload.size + SIGNATURE_SIZE)
            .order(ByteOrder.BIG_ENDIAN)
        buf.put(packet.version)
        buf.put(packet.packetId)
        buf.put(packet.packetType.code)
        buf.put(packet.channelId)
        buf.put(packet.authorPubKey)
        buf.putLong(packet.timestampUtc)
        buf.putInt(packet.latE6)
        buf.putInt(packet.lonE6)
        buf.putShort(packet.altitudeM)
        buf.put((packet.ttlHours and 0xFF).toByte())
        buf.put((packet.hopCount and 0xFF).toByte())
        buf.put((packet.maxHops and 0xFF).toByte())
        buf.putShort((packet.payload.size and 0xFFFF).toShort())
        buf.put(packet.payload)
        buf.put(packet.signature)
        return buf.array()
    }

    fun decode(bytes: ByteArray): BatoPacket {
        require(bytes.size >= MIN_PACKET_SIZE) {
            "Packet too short: ${bytes.size} < $MIN_PACKET_SIZE"
        }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val version = buf.get()
        require(version == BatoPacket.PROTOCOL_VERSION) {
            "Unsupported protocol version: $version"
        }
        val packetId = ByteArray(16).also { buf.get(it) }
        val packetType = PacketType.fromCode(buf.get())
        val channelId = ByteArray(4).also { buf.get(it) }
        val authorPubKey = ByteArray(32).also { buf.get(it) }
        val timestampUtc = buf.long
        val latE6 = buf.int
        val lonE6 = buf.int
        val altitudeM = buf.short
        val ttlHours = buf.get().toInt() and 0xFF
        val hopCount = buf.get().toInt() and 0xFF
        val maxHops = buf.get().toInt() and 0xFF
        val payloadLen = buf.short.toInt() and 0xFFFF
        require(bytes.size == HEADER_SIZE + payloadLen + SIGNATURE_SIZE) {
            "Invalid packet length: expected ${HEADER_SIZE + payloadLen + SIGNATURE_SIZE}, got ${bytes.size}"
        }
        val payload = ByteArray(payloadLen).also { buf.get(it) }
        val signature = ByteArray(SIGNATURE_SIZE).also { buf.get(it) }
        return BatoPacket(
            version = version,
            packetId = packetId,
            packetType = packetType,
            channelId = channelId,
            authorPubKey = authorPubKey,
            timestampUtc = timestampUtc,
            latE6 = latE6,
            lonE6 = lonE6,
            altitudeM = altitudeM,
            ttlHours = ttlHours,
            hopCount = hopCount,
            maxHops = maxHops,
            payload = payload,
            signature = signature
        )
    }

    /**
     * Compact 16-byte BLE Service Data beacon:
     * [0] version (0x01)
     * [1] flags (bit0 = activeSos, bit1 = highwayFastPass)
     * [2..9] 8-byte inventory hash
     * [10..11] cached packet count (uint16)
     * [12..15] 4-byte node short ID
     */
    fun buildBleBeaconData(
        inventoryHash8: ByteArray,
        cachedCount: Int,
        activeSos: Boolean,
        highwayFastPass: Boolean,
        nodeShortId4: ByteArray
    ): ByteArray {
        val out = ByteArray(16)
        out[0] = BatoPacket.PROTOCOL_VERSION
        var flags = 0
        if (activeSos) flags = flags or 0x01
        if (highwayFastPass) flags = flags or 0x02
        out[1] = flags.toByte()
        for (i in 0 until 8) {
            out[2 + i] = if (i < inventoryHash8.size) inventoryHash8[i] else 0
        }
        out[10] = ((cachedCount shr 8) and 0xFF).toByte()
        out[11] = (cachedCount and 0xFF).toByte()
        for (i in 0 until 4) {
            out[12 + i] = if (i < nodeShortId4.size) nodeShortId4[i] else 0
        }
        return out
    }

    data class BleBeaconInfo(
        val version: Byte,
        val activeSos: Boolean,
        val highwayFastPass: Boolean,
        val inventoryHashHex: String,
        val cachedCount: Int,
        val nodeShortIdHex: String
    )

    fun parseBleBeaconData(data: ByteArray): BleBeaconInfo? {
        if (data.size < 16 || data[0] != BatoPacket.PROTOCOL_VERSION) return null
        val flags = data[1].toInt() and 0xFF
        val invHex = data.copyOfRange(2, 10).joinToString("") { "%02x".format(it) }
        val count = ((data[10].toInt() and 0xFF) shl 8) or (data[11].toInt() and 0xFF)
        val nodeHex = data.copyOfRange(12, 16).joinToString("") { "%02x".format(it) }
        return BleBeaconInfo(
            version = data[0],
            activeSos = (flags and 0x01) != 0,
            highwayFastPass = (flags and 0x02) != 0,
            inventoryHashHex = invHex,
            cachedCount = count,
            nodeShortIdHex = nodeHex
        )
    }

    /**
     * Multi-chunk framing for packets exceeding single BLE write MTU:
     * Frame header: [0xBA, 0x70, seqIndex, totalChunks] + chunkData
     */
    fun chunkForBle(wireBytes: ByteArray, maxChunkData: Int = 180): List<ByteArray> {
        if (wireBytes.size <= maxChunkData) return listOf(wireBytes)
        val total = (wireBytes.size + maxChunkData - 1) / maxChunkData
        val chunks = ArrayList<ByteArray>(total)
        var offset = 0
        var idx = 0
        while (offset < wireBytes.size) {
            val end = minOf(offset + maxChunkData, wireBytes.size)
            val sliceLen = end - offset
            val frame = ByteArray(4 + sliceLen)
            frame[0] = 0xBA.toByte()
            frame[1] = 0x70.toByte()
            frame[2] = idx.toByte()
            frame[3] = total.toByte()
            System.arraycopy(wireBytes, offset, frame, 4, sliceLen)
            chunks.add(frame)
            offset = end
            idx++
        }
        return chunks
    }
}
