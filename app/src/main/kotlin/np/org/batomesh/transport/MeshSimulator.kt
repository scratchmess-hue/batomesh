package np.org.batomesh.transport

import np.org.batomesh.crypto.BatoCrypto
import np.org.batomesh.data.PacketRepository
import np.org.batomesh.protocol.BatoPayload
import np.org.batomesh.protocol.BatoWireCodec
import np.org.batomesh.protocol.HazardType
import np.org.batomesh.protocol.PacketType
import np.org.batomesh.protocol.RoadStatus

/**
 * Built-in Simulator / Loopback Mode for single-device & emulator testing of:
 * - Ed25519 signature generation & verification
 * - Multi-hop DTN delta sync
 * - Nepal corridor alerts & SOS beacons
 */
object MeshSimulator {

    fun runMultiHopSimulation(repository: PacketRepository): SimulationReport {
        val busNode = BatoCrypto.generateIdentity("Ba2Kha-4812")
        val trekkerNode = BatoCrypto.generateIdentity("EverestGuide")
        val checkpostNode = BatoCrypto.generateIdentity("MuglingPolice")

        val now = System.currentTimeMillis() / 1000L

        val p1 = BatoCrypto.createSignedPacket(
            identity = busNode,
            packetType = PacketType.ROAD_HAZARD,
            payloadObj = BatoPayload(
                hazardType = HazardType.LANDSLIDE,
                roadStatus = RoadStatus.ONE_WAY,
                corridorId = "MUGLING",
                note = "Pahiro near Kalikhola, 1-way open for jeeps",
                authorAlias = busNode.alias
            ),
            lat = 27.8124,
            lon = 84.5312,
            altitudeM = 310,
            ttlHours = 24,
            timestampUtc = now - 420
        ).copy(hopCount = 2)

        val p2 = BatoCrypto.createSignedPacket(
            identity = trekkerNode,
            packetType = PacketType.WEATHER_TRAIL,
            payloadObj = BatoPayload(
                hazardType = HazardType.WEATHER_TRAIL,
                roadStatus = RoadStatus.TWO_WHEELER_OK,
                corridorId = "EBC",
                note = "Heavy snow above Dingboche, yak trail passable",
                authorAlias = trekkerNode.alias
            ),
            lat = 27.8920,
            lon = 86.8310,
            altitudeM = 4410,
            ttlHours = 24,
            timestampUtc = now - 900
        ).copy(hopCount = 4)

        val p3 = BatoCrypto.createSignedPacket(
            identity = checkpostNode,
            packetType = PacketType.ROAD_HAZARD,
            payloadObj = BatoPayload(
                hazardType = HazardType.ROAD_CLEARED,
                roadStatus = RoadStatus.CLEARED,
                corridorId = "PRITHVI",
                note = "Malekhu excavator cleared debris, traffic moving",
                authorAlias = checkpostNode.alias
            ),
            lat = 27.8055,
            lon = 84.8410,
            altitudeM = 365,
            ttlHours = 6,
            timestampUtc = now - 180
        ).copy(hopCount = 1)

        // Also simulate a tampered packet to prove strict Ed25519 rejection
        val tamperedWire = BatoWireCodec.encode(p1).also { it[it.size - 10] = (it[it.size - 10].toInt() xor 0xFF).toByte() }
        val tamperedResult = repository.ingestWireBytes(tamperedWire, "SIM_TAMPER")

        val results = listOf(p1, p2, p3).map { pkt ->
            repository.ingestPacket(pkt, "SIM_BLE_BUS", incrementHopOnRelay = true)
        }

        return SimulationReport(
            packetsInjected = results.size,
            acceptedNew = results.count { it.name == "ACCEPTED_NEW" },
            tamperedRejected = tamperedResult.name == "REJECTED_INVALID_SIGNATURE"
        )
    }

    data class SimulationReport(
        val packetsInjected: Int,
        val acceptedNew: Int,
        val tamperedRejected: Boolean
    )
}
