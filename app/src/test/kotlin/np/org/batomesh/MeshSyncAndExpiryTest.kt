package np.org.batomesh

import np.org.batomesh.crypto.BatoCrypto
import np.org.batomesh.data.BikramSambat
import np.org.batomesh.data.GeoUtils
import np.org.batomesh.protocol.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class MeshSyncAndExpiryTest {

    @Test
    fun digestDeltaSyncFiltersKnownAndExpiredAndMaxHops() {
        val id = BatoCrypto.generateIdentity("NodeA")
        val now = 1766100000L

        val p1 = BatoCrypto.createSignedPacket(
            identity = id,
            packetType = PacketType.ROAD_HAZARD,
            payloadObj = BatoPayload(HazardType.LANDSLIDE, RoadStatus.BLOCKED_ALL, "PRITHVI", "A"),
            lat = 27.8, lon = 84.7, altitudeM = 300, ttlHours = 24, timestampUtc = now - 100
        )
        val p2Sos = BatoCrypto.createSignedPacket(
            identity = id,
            packetType = PacketType.SOS_BEACON,
            payloadObj = BatoPayload(HazardType.SOS_EMERGENCY, RoadStatus.BLOCKED_ALL, "EBC", "SOS"),
            lat = 27.9, lon = 86.8, altitudeM = 4500, ttlHours = 72, timestampUtc = now - 200
        )
        val p3Expired = BatoCrypto.createSignedPacket(
            identity = id,
            packetType = PacketType.ROAD_HAZARD,
            payloadObj = BatoPayload(HazardType.TRAFFIC_BLOCK, RoadStatus.ONE_WAY, "BP", "Old"),
            lat = 27.4, lon = 85.8, altitudeM = 600, ttlHours = 6, timestampUtc = now - 7 * 3600L
        )
        val p4MaxHops = BatoCrypto.createSignedPacket(
            identity = id,
            packetType = PacketType.ROAD_HAZARD,
            payloadObj = BatoPayload(HazardType.TRAFFIC_BLOCK, RoadStatus.ONE_WAY, "BP", "MaxHops"),
            lat = 27.4, lon = 85.8, altitudeM = 600, ttlHours = 6, maxHops = 3, timestampUtc = now - 50
        ).copy(hopCount = 3)

        // Remote peer already has p1
        val remoteDigest = SyncDigest.encodeDigest(listOf(p1.packetId))
        val remoteKnown = SyncDigest.decodeDigest(remoteDigest).toSet()

        val delta = SyncDigest.computeDeltaForPeer(
            localPackets = listOf(p1, p2Sos, p3Expired, p4MaxHops),
            remotePrefixHex8 = remoteKnown,
            nowEpochSec = now
        )
        assertEquals(1, delta.size)
        assertEquals(p2Sos.packetIdHex, delta[0].packetIdHex)
    }

    @Test
    fun rateLimiterCapsPublicSpamButAllowsSos() {
        val id = BatoCrypto.generateIdentity("Spammer")
        val limiter = MeshRateLimiter(maxPacketsPerWindow = 2, windowSeconds = 300)
        val now = 1766100000L

        val p = BatoCrypto.createSignedPacket(
            identity = id,
            packetType = PacketType.ROAD_HAZARD,
            payloadObj = BatoPayload(HazardType.TRAFFIC_BLOCK, RoadStatus.ONE_WAY, "PRITHVI", "1"),
            lat = 27.8, lon = 84.7, altitudeM = 300, ttlHours = 6, timestampUtc = now
        )
        assertTrue(limiter.allowPacket(p, now))
        assertTrue(limiter.allowPacket(p, now + 1))
        assertFalse(limiter.allowPacket(p, now + 2))

        val sos = BatoCrypto.createSignedPacket(
            identity = id,
            packetType = PacketType.SOS_BEACON,
            payloadObj = BatoPayload(HazardType.SOS_EMERGENCY, RoadStatus.BLOCKED_ALL, "PRITHVI", "Help"),
            lat = 27.8, lon = 84.7, altitudeM = 300, ttlHours = 72, timestampUtc = now
        )
        assertTrue(limiter.allowPacket(sos, now + 3))
    }

    @Test
    fun bikramSambatAndGeoUtilsAreAccurate() {
        val bs = BikramSambat.adToBs(LocalDate.of(2018, 4, 14))
        assertEquals(2075, bs.year)
        assertEquals(1, bs.month)
        assertEquals(1, bs.day)

        val dist = GeoUtils.distanceKm(27.7172, 85.3240, 27.8261, 84.5133)
        assertTrue("Kathmandu to Mugling ~80 km", dist in 70.0..95.0)
    }
}
