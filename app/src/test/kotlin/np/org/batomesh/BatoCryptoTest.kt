package np.org.batomesh

import np.org.batomesh.crypto.BatoCrypto
import np.org.batomesh.crypto.Ed25519Engine
import np.org.batomesh.crypto.X25519ChaChaEngine
import np.org.batomesh.protocol.*
import org.junit.Assert.*
import org.junit.Test

class BatoCryptoTest {

    @Test
    fun ed25519SignsVerifiesAndRejectsTampering() {
        val id = BatoCrypto.generateIdentity("Tester")
        val pkt = BatoCrypto.createSignedPacket(
            identity = id,
            packetType = PacketType.ROAD_HAZARD,
            payloadObj = BatoPayload(HazardType.BRIDGE_FLOOD, RoadStatus.BLOCKED_ALL, "BP", "Bridge washed out"),
            lat = 27.3860,
            lon = 85.8180,
            altitudeM = 620,
            ttlHours = 24
        )
        assertTrue(BatoCrypto.verifyPacketSignature(pkt))

        // Relaying increments hopCount without breaking Ed25519 signature
        val relayed = pkt.withIncrementedHop().withIncrementedHop()
        assertEquals(2, relayed.hopCount)
        assertTrue(BatoCrypto.verifyPacketSignature(relayed))

        // Tampering with payload must fail verification
        val tamperedPayload = pkt.payload.copyOf().also { it[0] = (it[0].toInt() xor 0x01).toByte() }
        val tampered = pkt.copy(payload = tamperedPayload)
        assertFalse(BatoCrypto.verifyPacketSignature(tampered))
    }

    @Test
    fun x25519AndChaCha20Poly1305ConvoyEncryptionWorks() {
        val alicePriv = X25519ChaChaEngine.generatePrivateKey()
        val alicePub = X25519ChaChaEngine.publicFromPrivate(alicePriv)
        val bobPriv = X25519ChaChaEngine.generatePrivateKey()
        val bobPub = X25519ChaChaEngine.publicFromPrivate(bobPriv)

        val sharedA = X25519ChaChaEngine.sharedSecret(alicePriv, bobPub)
        val sharedB = X25519ChaChaEngine.sharedSecret(bobPriv, alicePub)
        assertArrayEquals(sharedA, sharedB)

        val id = BatoCrypto.generateIdentity("MustangLead")
        val passphrase = "mustang-convoy-2083"
        val encryptedPkt = BatoCrypto.createSignedPacket(
            identity = id,
            packetType = PacketType.CONVOY_CHAT,
            payloadObj = BatoPayload(HazardType.CHAT_NOTE, RoadStatus.UNKNOWN, "MUSTANG", "Meet at Kagbeni tea house"),
            lat = 28.8365,
            lon = 83.7834,
            altitudeM = 2810,
            ttlHours = 24,
            channelPassphrase = passphrase
        )

        assertFalse(encryptedPkt.isPublicChannel)
        assertTrue(BatoCrypto.verifyPacketSignature(encryptedPkt))

        // Wrong passphrase cannot decrypt
        assertNull(BatoCrypto.decryptConvoyPayload(encryptedPkt, "wrong-passphrase"))

        // Correct passphrase decrypts cleanly
        val decrypted = BatoCrypto.decryptConvoyPayload(encryptedPkt, passphrase)
        assertNotNull(decrypted)
        assertEquals("Meet at Kagbeni tea house", decrypted!!.note)
        assertEquals("MUSTANG", decrypted.corridorId)
    }

    @Test
    fun ed25519RawEngineSignAndVerify() {
        val seed = Ed25519Engine.generateSeed()
        val pub = Ed25519Engine.publicKeyFromSeed(seed)
        val msg = "BatoMesh Nepal".toByteArray()
        val sig = Ed25519Engine.sign(seed, msg)
        assertTrue(Ed25519Engine.verify(pub, msg, sig))
        assertFalse(Ed25519Engine.verify(pub, "Tampered".toByteArray(), sig))
    }
}
