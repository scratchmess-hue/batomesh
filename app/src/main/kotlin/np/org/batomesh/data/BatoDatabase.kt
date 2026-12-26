package np.org.batomesh.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import np.org.batomesh.protocol.BatoPacket
import np.org.batomesh.protocol.BatoWireCodec

/**
 * Offline SQLite single source of truth for BatoMesh packets, identity seed, and convoy channels.
 */
class BatoDatabase(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DB_NAME,
    null,
    DB_VERSION
) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS packets (
                packet_id TEXT PRIMARY KEY,
                channel_id TEXT NOT NULL,
                packet_type INTEGER NOT NULL,
                author_pub_hex TEXT NOT NULL,
                timestamp_utc INTEGER NOT NULL,
                expires_at_utc INTEGER NOT NULL,
                hop_count INTEGER NOT NULL,
                wire_bytes BLOB NOT NULL,
                received_via TEXT NOT NULL,
                received_at_utc INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_packets_expires ON packets(expires_at_utc)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_packets_ts ON packets(timestamp_utc DESC)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS identity (
                id INTEGER PRIMARY KEY CHECK (id = 1),
                ed_seed BLOB NOT NULL,
                alias TEXT NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS convoy_channels (
                channel_id_hex TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                passphrase TEXT NOT NULL,
                created_at_utc INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS companions (
                peer_id_hex TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                channel_id_hex TEXT NOT NULL,
                passphrase TEXT NOT NULL,
                paired_at_utc INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS companions (
                    peer_id_hex TEXT PRIMARY KEY,
                    name TEXT NOT NULL,
                    channel_id_hex TEXT NOT NULL,
                    passphrase TEXT NOT NULL,
                    paired_at_utc INTEGER NOT NULL
                )
                """.trimIndent()
            )
        }
    }

    fun upsertPacket(packet: BatoPacket, receivedVia: String): Boolean {
        val db = writableDatabase
        val existingHop = getHopCount(db, packet.packetIdHex)
        val wire = BatoWireCodec.encode(packet)
        if (existingHop != null) {
            // Keep lower hop count if we already have this packet
            if (packet.hopCount < existingHop) {
                val cv = ContentValues().apply {
                    put("hop_count", packet.hopCount)
                    put("wire_bytes", wire)
                }
                db.update("packets", cv, "packet_id = ?", arrayOf(packet.packetIdHex))
            }
            return false
        }
        val expiresAt = packet.timestampUtc + packet.ttlHours.toLong() * 3600L
        val cv = ContentValues().apply {
            put("packet_id", packet.packetIdHex)
            put("channel_id", packet.channelIdHex)
            put("packet_type", packet.packetType.code.toInt() and 0xFF)
            put("author_pub_hex", packet.authorKeyHex)
            put("timestamp_utc", packet.timestampUtc)
            put("expires_at_utc", expiresAt)
            put("hop_count", packet.hopCount)
            put("wire_bytes", wire)
            put("received_via", receivedVia)
            put("received_at_utc", System.currentTimeMillis() / 1000L)
        }
        db.insertWithOnConflict("packets", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
        return true
    }

    private fun getHopCount(db: SQLiteDatabase, packetIdHex: String): Int? {
        db.rawQuery("SELECT hop_count FROM packets WHERE packet_id = ?", arrayOf(packetIdHex)).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else null
        }
    }

    fun loadAllValidPackets(nowEpochSec: Long = System.currentTimeMillis() / 1000L): List<StoredPacket> {
        val db = readableDatabase
        val list = mutableListOf<StoredPacket>()
        db.rawQuery(
            "SELECT wire_bytes, received_via FROM packets WHERE expires_at_utc >= ? ORDER BY timestamp_utc DESC",
            arrayOf(nowEpochSec.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val wire = c.getBlob(0)
                val via = c.getString(1)
                runCatching { BatoWireCodec.decode(wire) }.getOrNull()?.let { pkt ->
                    list.add(StoredPacket(pkt, via))
                }
            }
        }
        return list
    }

    fun purgeExpired(nowEpochSec: Long = System.currentTimeMillis() / 1000L): Int {
        return writableDatabase.delete("packets", "expires_at_utc < ?", arrayOf(nowEpochSec.toString()))
    }

    fun saveIdentity(seed: ByteArray, alias: String) {
        val cv = ContentValues().apply {
            put("id", 1)
            put("ed_seed", seed)
            put("alias", alias)
        }
        writableDatabase.insertWithOnConflict("identity", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun loadIdentity(): Pair<ByteArray, String>? {
        readableDatabase.rawQuery("SELECT ed_seed, alias FROM identity WHERE id = 1", null).use { c ->
            return if (c.moveToFirst()) Pair(c.getBlob(0), c.getString(1)) else null
        }
    }

    fun saveConvoyChannel(channelIdHex: String, name: String, passphrase: String) {
        val cv = ContentValues().apply {
            put("channel_id_hex", channelIdHex)
            put("name", name)
            put("passphrase", passphrase)
            put("created_at_utc", System.currentTimeMillis() / 1000L)
        }
        writableDatabase.insertWithOnConflict("convoy_channels", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun loadConvoyChannels(): List<ConvoyChannel> {
        val list = mutableListOf<ConvoyChannel>()
        readableDatabase.rawQuery(
            "SELECT channel_id_hex, name, passphrase FROM convoy_channels ORDER BY created_at_utc DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(ConvoyChannel(c.getString(0), c.getString(1), c.getString(2)))
            }
        }
        return list
    }

    fun saveCompanion(peerIdHex: String, name: String, channelIdHex: String, passphrase: String) {
        val cv = ContentValues().apply {
            put("peer_id_hex", peerIdHex)
            put("name", name)
            put("channel_id_hex", channelIdHex)
            put("passphrase", passphrase)
            put("paired_at_utc", System.currentTimeMillis() / 1000L)
        }
        writableDatabase.insertWithOnConflict("companions", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun loadCompanions(): List<PairedCompanion> {
        val list = mutableListOf<PairedCompanion>()
        readableDatabase.rawQuery(
            "SELECT peer_id_hex, name, channel_id_hex, passphrase, paired_at_utc FROM companions ORDER BY paired_at_utc DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    PairedCompanion(
                        peerIdHex = c.getString(0),
                        name = c.getString(1),
                        channelIdHex = c.getString(2),
                        passphrase = c.getString(3),
                        pairedAtUtc = c.getLong(4)
                    )
                )
            }
        }
        return list
    }

    companion object {
        private const val DB_NAME = "batomesh.db"
        private const val DB_VERSION = 2
    }
}

data class PairedCompanion(
    val peerIdHex: String,
    val name: String,
    val channelIdHex: String,
    val passphrase: String,
    val pairedAtUtc: Long
)

data class StoredPacket(
    val packet: BatoPacket,
    val receivedVia: String
)

data class ConvoyChannel(
    val channelIdHex: String,
    val name: String,
    val passphrase: String
)
