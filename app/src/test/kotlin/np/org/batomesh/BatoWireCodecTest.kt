package np.org.batomesh

import np.org.batomesh.crypto.BatoCrypto
import np.org.batomesh.protocol.*
import np.org.batomesh.transport.OpticalQrBridge
import org.junit.Assert.*
import org.junit.Test

class BatoWireCodecTest {

    @Test
    fun packetBinaryRoundTripPreservesAllFields() {
        val id = BatoCrypto.generateIdentity("PrithviBus")
        val payload = BatoPayload(
            hazardType = HazardType.LANDSLIDE,
            roadStatus = RoadStatus.ONE_WAY,
            corridorId = "MUGLING",
            note = "Pahiro near Kalikhola",
            authorAlias = "PrithviBus"
        )
        val pkt = BatoCrypto.createSignedPacket(
            identity = id,
            packetType = PacketType.ROAD_HAZARD,
            payloadObj = payload,
            lat = 27.8124,
            lon = 84.5312,
            altitudeM = 310,
            ttlHours = 24,
            timestampUtc = 1766100000L
        )
        val wire = BatoWireCodec.encode(pkt)
        assertTrue("Single burst BLE size should be compact", wire.size <= 250)

        val decoded = BatoWireCodec.decode(wire)
        assertArrayEquals(pkt.packetId, decoded.packetId)
        assertEquals(pkt.packetType, decoded.packetType)
        assertArrayEquals(pkt.authorPubKey, decoded.authorPubKey)
        assertEquals(pkt.timestampUtc, decoded.timestampUtc)
        assertEquals(pkt.latE6, decoded.latE6)
        assertEquals(pkt.lonE6, decoded.lonE6)
        assertEquals(pkt.altitudeM, decoded.altitudeM)
        assertEquals(pkt.ttlHours, decoded.ttlHours)
        assertEquals(pkt.hopCount, decoded.hopCount)
        assertEquals(pkt.maxHops, decoded.maxHops)
        assertArrayEquals(pkt.signature, decoded.signature)

        val decodedPayload = BatoPayload.fromCborBytes(decoded.payload)
        assertEquals(HazardType.LANDSLIDE, decodedPayload.hazardType)
        assertEquals(RoadStatus.ONE_WAY, decodedPayload.roadStatus)
        assertEquals("MUGLING", decodedPayload.corridorId)
        assertEquals("Pahiro near Kalikhola", decodedPayload.note)
    }

    @Test
    fun bleBeaconAndQrRoundTripWork() {
        val id = BatoCrypto.generateIdentity("EBCGuide")
        val pkt = BatoCrypto.createSignedPacket(
            identity = id,
            packetType = PacketType.SOS_BEACON,
            payloadObj = BatoPayload(HazardType.SOS_EMERGENCY, RoadStatus.BLOCKED_ALL, "EBC", "Need heli"),
            lat = 27.9881,
            lon = 86.9250,
            altitudeM = 5364,
            ttlHours = 72
        )

        val beacon = BatoWireCodec.buildBleBeaconData(
            inventoryHash8 = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8),
            cachedCount = 14,
            activeSos = true,
            highwayFastPass = true,
            nodeShortId4 = id.edPublicKey.copyOfRange(0, 4)
        )
        val parsed = BatoWireCodec.parseBleBeaconData(beacon)
        assertNotNull(parsed)
        assertTrue(parsed!!.activeSos)
        assertTrue(parsed.highwayFastPass)
        assertEquals(14, parsed.cachedCount)

        val qr = OpticalQrBridge.encodePacketToQrString(pkt)
        assertTrue(qr.startsWith("BATO1:"))
        val fromQr = OpticalQrBridge.decodeQrStringToPacket(qr)
        assertNotNull(fromQr)
        assertEquals(pkt.packetIdHex, fromQr!!.packetIdHex)
        assertTrue(BatoCrypto.verifyPacketSignature(fromQr))
    }
}
