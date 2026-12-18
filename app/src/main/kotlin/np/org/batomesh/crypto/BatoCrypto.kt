package np.org.batomesh.crypto

import np.org.batomesh.protocol.BatoPacket
import np.org.batomesh.protocol.BatoPayload
import np.org.batomesh.protocol.BatoWireCodec
import np.org.batomesh.protocol.PacketType
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom

data class NodeIdentity(
    val edSeed: ByteArray,
    val edPublicKey: ByteArray,
    val xPrivateKey: ByteArray,
    val xPublicKey: ByteArray,
    val alias: String = ""
) {
    val shortIdHex: String
        get() = edPublicKey.take(4).joinToString("") { "%02x".format(it) }

    val fullPubKeyHex: String
        get() = edPublicKey.joinToString("") { "%02x".format(it) }
}

/**
 * High-level cryptographic facade for BatoMesh:
 * - Ed25519 packet signing & strict verification
 * - Private Convoy channel key derivation & ChaCha20-Poly1305 payload AEAD
 * - X25519 pairwise ECDH key agreement
 */
object BatoCrypto {

    private val random = SecureRandom()

    fun generateIdentity(alias: String = ""): NodeIdentity {
        val seed = Ed25519Engine.generateSeed(random)
        val edPub = Ed25519Engine.publicKeyFromSeed(seed)
        val xPriv = X25519ChaChaEngine.generatePrivateKey(random)
        val xPub = X25519ChaChaEngine.publicFromPrivate(xPriv)
        return NodeIdentity(seed, edPub, xPriv, xPub, alias)
    }

    fun identityFromSeed(seed: ByteArray, alias: String = ""): NodeIdentity {
        val edPub = Ed25519Engine.publicKeyFromSeed(seed)
        val xPriv = MessageDigest.getInstance("SHA-256").digest("x25519:".toByteArray() + seed).apply {
            this[0] = (this[0].toInt() and 248).toByte()
            this[31] = (this[31].toInt() and 127).toByte()
            this[31] = (this[31].toInt() or 64).toByte()
        }
        val xPub = X25519ChaChaEngine.publicFromPrivate(xPriv)
        return NodeIdentity(seed.copyOf(), edPub, xPriv, xPub, alias)
    }

    fun deriveChannelId(passphrase: String): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update("batomesh-ch:".toByteArray(Charsets.UTF_8))
        md.update(passphrase.trim().toByteArray(Charsets.UTF_8))
        return md.digest().copyOfRange(0, 4)
    }

    fun deriveChannelKey(passphrase: String): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update("batomesh-key:".toByteArray(Charsets.UTF_8))
        md.update(passphrase.trim().toByteArray(Charsets.UTF_8))
        return md.digest()
    }

    fun buildAad(
        version: Byte,
        packetId: ByteArray,
        channelId: ByteArray,
        authorPubKey: ByteArray,
        timestampUtc: Long
    ): ByteArray {
        return ByteBuffer.allocate(1 + 16 + 4 + 32 + 8)
            .order(ByteOrder.BIG_ENDIAN)
            .put(version)
            .put(packetId)
            .put(channelId)
            .put(authorPubKey)
            .putLong(timestampUtc)
            .array()
    }

    fun createSignedPacket(
        identity: NodeIdentity,
        packetType: PacketType,
        payloadObj: BatoPayload,
        lat: Double,
        lon: Double,
        altitudeM: Int,
        ttlHours: Int,
        channelPassphrase: String? = null,
        maxHops: Int = BatoPacket.DEFAULT_MAX_HOPS,
        timestampUtc: Long = System.currentTimeMillis() / 1000L
    ): BatoPacket {
        val plainCbor = payloadObj.toCborBytes()
        val channelId = if (channelPassphrase.isNullOrBlank()) {
            BatoPacket.PUBLIC_CHANNEL_ID
        } else {
            deriveChannelId(channelPassphrase)
        }

        val packetId = BatoWireCodec.computePacketId(plainCbor, timestampUtc, identity.edPublicKey)

        val wirePayload = if (channelPassphrase.isNullOrBlank()) {
            plainCbor
        } else {
            val key = deriveChannelKey(channelPassphrase)
            val nonce = ByteArray(12).also { random.nextBytes(it) }
            val aad = buildAad(
                BatoPacket.PROTOCOL_VERSION,
                packetId,
                channelId,
                identity.edPublicKey,
                timestampUtc
            )
            val ctAndTag = X25519ChaChaEngine.encrypt(key, nonce, plainCbor, aad)
            nonce + ctAndTag
        }

        val unsigned = BatoPacket(
            version = BatoPacket.PROTOCOL_VERSION,
            packetId = packetId,
            packetType = packetType,
            channelId = channelId,
            authorPubKey = identity.edPublicKey,
            timestampUtc = timestampUtc,
            latE6 = (lat * 1_000_000.0).toInt(),
            lonE6 = (lon * 1_000_000.0).toInt(),
            altitudeM = altitudeM.coerceIn(-32768, 32767).toShort(),
            ttlHours = ttlHours.coerceIn(1, 255),
            hopCount = 0,
            maxHops = maxHops.coerceIn(1, 255),
            payload = wirePayload,
            signature = ByteArray(64)
        )
        val signedBytes = BatoWireCodec.buildSignedRegion(unsigned)
        val sig = Ed25519Engine.sign(identity.edSeed, signedBytes)
        return unsigned.copy(signature = sig)
    }

    fun verifyPacketSignature(packet: BatoPacket): Boolean {
        val signedBytes = BatoWireCodec.buildSignedRegion(packet)
        return Ed25519Engine.verify(packet.authorPubKey, signedBytes, packet.signature)
    }

    fun decryptConvoyPayload(packet: BatoPacket, passphrase: String): BatoPayload? {
        if (packet.isPublicChannel) return BatoPayload.fromCborBytes(packet.payload)
        val expectedCh = deriveChannelId(passphrase)
        if (!packet.channelId.contentEquals(expectedCh)) return null
        if (packet.payload.size < 12 + 16) return null
        val nonce = packet.payload.copyOfRange(0, 12)
        val ctAndTag = packet.payload.copyOfRange(12, packet.payload.size)
        val key = deriveChannelKey(passphrase)
        val aad = buildAad(
            packet.version,
            packet.packetId,
            packet.channelId,
            packet.authorPubKey,
            packet.timestampUtc
        )
        val plain = X25519ChaChaEngine.decrypt(key, nonce, ctAndTag, aad) ?: return null
        return BatoPayload.fromCborBytes(plain)
    }
}
