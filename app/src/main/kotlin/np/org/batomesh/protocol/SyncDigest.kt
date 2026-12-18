package np.org.batomesh.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/**
 * Compact inventory digest for fast-passing vehicle delta sync.
 * Uses truncated 8-byte packet IDs (64-bit collision resistance for local mesh windows)
 * plus a 64-bit rolling inventory hash.
 */
object SyncDigest {

    fun computeInventoryHash8(packets: Collection<BatoPacket>): ByteArray {
        val sortedIds = packets
            .map { it.packetIdHex }
            .sorted()
        val md = MessageDigest.getInstance("SHA-256")
        for (id in sortedIds) {
            md.update(id.toByteArray(Charsets.US_ASCII))
        }
        return md.digest().copyOfRange(0, 8)
    }

    fun encodeDigest(packetIds: List<ByteArray>): ByteArray {
        val count = packetIds.size.coerceAtMost(255)
        val buf = ByteBuffer.allocate(2 + count * 8).order(ByteOrder.BIG_ENDIAN)
        buf.put(BatoPacket.PROTOCOL_VERSION)
        buf.put(count.toByte())
        for (i in 0 until count) {
            buf.put(packetIds[i], 0, 8)
        }
        return buf.array()
    }

    fun decodeDigest(bytes: ByteArray): List<String> {
        if (bytes.size < 2 || bytes[0] != BatoPacket.PROTOCOL_VERSION) return emptyList()
        val count = bytes[1].toInt() and 0xFF
        val result = ArrayList<String>(count)
        var offset = 2
        for (i in 0 until count) {
            if (offset + 8 > bytes.size) break
            val hex8 = bytes.copyOfRange(offset, offset + 8).joinToString("") { "%02x".format(it) }
            result.add(hex8)
            offset += 8
        }
        return result
    }

    /**
     * Given local packets and remote peer's 8-byte prefix digest, return ONLY the
     * packets missing on the remote peer, prioritized by SOS -> Landslide -> Newest.
     */
    fun computeDeltaForPeer(
        localPackets: List<BatoPacket>,
        remotePrefixHex8: Set<String>,
        nowEpochSec: Long = System.currentTimeMillis() / 1000L
    ): List<BatoPacket> {
        return localPackets
            .asSequence()
            .filter { !it.isExpired(nowEpochSec) && it.canRelay() }
            .filter { pkt ->
                val prefix8 = pkt.packetIdHex.take(16)
                prefix8 !in remotePrefixHex8
            }
            .sortedWith(
                compareBy<BatoPacket>(
                    { if (it.packetType == PacketType.SOS_BEACON) 0 else 1 },
                    { -it.timestampUtc }
                )
            )
            .toList()
    }
}
