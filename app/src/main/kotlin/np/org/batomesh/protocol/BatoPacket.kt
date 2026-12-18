package np.org.batomesh.protocol

enum class PacketType(val code: Byte) {
    ROAD_HAZARD(0x01),
    CONVOY_CHAT(0x02),
    SOS_BEACON(0x03),
    WEATHER_TRAIL(0x04),
    SYNC_DIGEST(0x05),
    CORROBORATION(0x06);

    companion object {
        fun fromCode(code: Byte): PacketType =
            entries.firstOrNull { it.code == code } ?: ROAD_HAZARD
    }
}

enum class HazardType(val code: Int, val labelEn: String, val labelNe: String) {
    LANDSLIDE(1, "Landslide (Pahiro)", "पहिरो / ढिस्को"),
    TRAFFIC_BLOCK(2, "Road Block / Jam", "सडक अवरोध / जाम"),
    BRIDGE_FLOOD(3, "Bridge / Flood", "पुल क्षति / बाढी"),
    ROAD_CLEARED(4, "Road Cleared", "सडक खुल्यो"),
    FUEL_EV_OPEN(5, "Fuel / EV Open", "पेट्रोल / चार्जिङ खुला"),
    SOS_EMERGENCY(6, "SOS Emergency", "आपतकालीन SOS"),
    WEATHER_TRAIL(7, "Trail / Weather", "पदयात्रा / मौसम"),
    CHAT_NOTE(8, "Mesh Message", "मेस सन्देश");

    companion object {
        fun fromCode(code: Int): HazardType =
            entries.firstOrNull { it.code == code } ?: LANDSLIDE
    }
}

enum class RoadStatus(val code: Int, val labelEn: String, val labelNe: String) {
    UNKNOWN(0, "Unknown", "अज्ञात"),
    BLOCKED_ALL(1, "Blocked All", "पूर्ण बन्द"),
    TWO_WHEELER_OK(2, "2-Wheeler OK", "बाइक मात्र चल्ने"),
    ONE_WAY(3, "One-Way", "एकतर्फी खुला"),
    CLEARED(4, "Cleared", "पूर्ण खुला");

    companion object {
        fun fromCode(code: Int): RoadStatus =
            entries.firstOrNull { it.code == code } ?: UNKNOWN
    }
}

data class BatoPayload(
    val hazardType: HazardType = HazardType.LANDSLIDE,
    val roadStatus: RoadStatus = RoadStatus.BLOCKED_ALL,
    val corridorId: String = "PRITHVI",
    val note: String = "",
    val authorAlias: String = "",
    val refPacketIdHex: String? = null
) {
    fun toCborBytes(): ByteArray {
        val map = linkedMapOf<String, Any?>(
            "h" to hazardType.code,
            "s" to roadStatus.code,
            "c" to corridorId,
            "n" to note
        )
        if (authorAlias.isNotBlank()) map["a"] = authorAlias
        if (!refPacketIdHex.isNullOrBlank()) map["r"] = refPacketIdHex
        return CborMini.encodeMap(map)
    }

    companion object {
        fun fromCborBytes(bytes: ByteArray): BatoPayload {
            if (bytes.isEmpty()) return BatoPayload()
            return try {
                val map = CborMini.decodeMap(bytes)
                val h = (map["h"] as? Number)?.toInt() ?: 1
                val s = (map["s"] as? Number)?.toInt() ?: 0
                val c = map["c"]?.toString() ?: "PRITHVI"
                val n = map["n"]?.toString() ?: ""
                val a = map["a"]?.toString() ?: ""
                val r = map["r"]?.toString()
                BatoPayload(
                    hazardType = HazardType.fromCode(h),
                    roadStatus = RoadStatus.fromCode(s),
                    corridorId = c,
                    note = n,
                    authorAlias = a,
                    refPacketIdHex = r
                )
            } catch (_: Exception) {
                BatoPayload(
                    hazardType = HazardType.CHAT_NOTE,
                    roadStatus = RoadStatus.UNKNOWN,
                    corridorId = "OPEN",
                    note = String(bytes, Charsets.UTF_8)
                )
            }
        }
    }
}

data class BatoPacket(
    val version: Byte = PROTOCOL_VERSION,
    val packetId: ByteArray,          // 16 bytes
    val packetType: PacketType,
    val channelId: ByteArray,         // 4 bytes (0x00000000 = open public mesh)
    val authorPubKey: ByteArray,      // 32 bytes Ed25519
    val timestampUtc: Long,           // Epoch seconds
    val latE6: Int,
    val lonE6: Int,
    val altitudeM: Short,
    val ttlHours: Int,                // 1..255
    val hopCount: Int,                // 0..maxHops (mutable by relays)
    val maxHops: Int = DEFAULT_MAX_HOPS,
    val payload: ByteArray,           // CBOR or ChaCha20-Poly1305 ciphertext
    val signature: ByteArray          // 64 bytes Ed25519
) {
    val packetIdHex: String
        get() = packetId.joinToString("") { "%02x".format(it) }

    val channelIdHex: String
        get() = channelId.joinToString("") { "%02x".format(it) }

    val authorKeyHex: String
        get() = authorPubKey.joinToString("") { "%02x".format(it) }

    val isPublicChannel: Boolean
        get() = channelId.all { it == 0.toByte() }

    val latitude: Double get() = latE6 / 1_000_000.0
    val longitude: Double get() = lonE6 / 1_000_000.0

    fun isExpired(nowEpochSec: Long = System.currentTimeMillis() / 1000L): Boolean {
        val expiresAt = timestampUtc + ttlHours.toLong() * 3600L
        return nowEpochSec > expiresAt
    }

    fun canRelay(): Boolean = hopCount < maxHops

    fun withIncrementedHop(): BatoPacket = copy(hopCount = (hopCount + 1).coerceAtMost(255))

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BatoPacket) return false
        return packetId.contentEquals(other.packetId)
    }

    override fun hashCode(): Int = packetId.contentHashCode()

    companion object {
        const val PROTOCOL_VERSION: Byte = 0x01
        const val DEFAULT_MAX_HOPS: Int = 12
        const val MAX_SINGLE_BURST_BYTES: Int = 220
        val PUBLIC_CHANNEL_ID: ByteArray = byteArrayOf(0, 0, 0, 0)
    }
}
