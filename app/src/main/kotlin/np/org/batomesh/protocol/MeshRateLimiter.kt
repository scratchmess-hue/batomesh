package np.org.batomesh.protocol

import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Lightweight anti-abuse protection:
 * 1. Per-author sliding-window rate limiter on OPEN public packets.
 * 2. Optional Hashcash Proof-of-Work leading zero-bit verification.
 */
class MeshRateLimiter(
    private val maxPacketsPerWindow: Int = 15,
    private val windowSeconds: Long = 300L
) {
    private val authorTimestamps = ConcurrentHashMap<String, MutableList<Long>>()

    @Synchronized
    fun allowPacket(packet: BatoPacket, nowEpochSec: Long = System.currentTimeMillis() / 1000L): Boolean {
        // Private convoy channels & SOS beacons bypass strict public throttling
        if (!packet.isPublicChannel || packet.packetType == PacketType.SOS_BEACON) {
            return true
        }
        val key = packet.authorKeyHex
        val list = authorTimestamps.getOrPut(key) { mutableListOf() }
        val cutoff = nowEpochSec - windowSeconds
        list.removeAll { it < cutoff }
        if (list.size >= maxPacketsPerWindow) {
            return false
        }
        list.add(nowEpochSec)
        return true
    }

    companion object {
        fun countLeadingZeroBits(hash: ByteArray): Int {
            var bits = 0
            for (b in hash) {
                val v = b.toInt() and 0xFF
                if (v == 0) {
                    bits += 8
                } else {
                    bits += Integer.numberOfLeadingZeros(v) - 24
                    break
                }
            }
            return bits
        }

        fun verifyPow(packetId: ByteArray, nonce: Long, requiredZeroBits: Int): Boolean {
            if (requiredZeroBits <= 0) return true
            val md = MessageDigest.getInstance("SHA-256")
            md.update(packetId)
            for (shift in 56 downTo 0 step 8) {
                md.update(((nonce ushr shift) and 0xFF).toByte())
            }
            return countLeadingZeroBits(md.digest()) >= requiredZeroBits
        }
    }
}
