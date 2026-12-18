package np.org.batomesh.protocol

import java.io.ByteArrayOutputStream

/**
 * Minimal deterministic RFC 8949 CBOR encoder/decoder for BatoMesh payloads.
 * Supports unsigned/negative ints, UTF-8 text strings, byte strings, booleans, and string-keyed maps.
 */
object CborMini {

    fun encodeMap(map: Map<String, Any?>): ByteArray {
        val out = ByteArrayOutputStream()
        val entries = map.entries.filter { it.value != null }.sortedBy { it.key }
        writeTypeAndLen(out, 5, entries.size.toLong())
        for ((k, v) in entries) {
            writeText(out, k)
            writeValue(out, v!!)
        }
        return out.toByteArray()
    }

    private fun writeValue(out: ByteArrayOutputStream, value: Any) {
        when (value) {
            is Int -> writeInt(out, value.toLong())
            is Long -> writeInt(out, value)
            is String -> writeText(out, value)
            is ByteArray -> {
                writeTypeAndLen(out, 2, value.size.toLong())
                out.write(value)
            }
            is Boolean -> out.write(if (value) 0xF5 else 0xF4)
            else -> writeText(out, value.toString())
        }
    }

    private fun writeInt(out: ByteArrayOutputStream, v: Long) {
        if (v >= 0) {
            writeTypeAndLen(out, 0, v)
        } else {
            writeTypeAndLen(out, 1, -1L - v)
        }
    }

    private fun writeText(out: ByteArrayOutputStream, s: String) {
        val bytes = s.toByteArray(Charsets.UTF_8)
        writeTypeAndLen(out, 3, bytes.size.toLong())
        out.write(bytes)
    }

    private fun writeTypeAndLen(out: ByteArrayOutputStream, major: Int, value: Long) {
        val m = major shl 5
        when {
            value < 24 -> out.write(m or value.toInt())
            value <= 0xFF -> {
                out.write(m or 24)
                out.write(value.toInt())
            }
            value <= 0xFFFF -> {
                out.write(m or 25)
                out.write((value shr 8).toInt() and 0xFF)
                out.write(value.toInt() and 0xFF)
            }
            value <= 0xFFFFFFFFL -> {
                out.write(m or 26)
                out.write((value shr 24).toInt() and 0xFF)
                out.write((value shr 16).toInt() and 0xFF)
                out.write((value shr 8).toInt() and 0xFF)
                out.write(value.toInt() and 0xFF)
            }
            else -> {
                out.write(m or 27)
                for (shift in 56 downTo 0 step 8) {
                    out.write((value shr shift).toInt() and 0xFF)
                }
            }
        }
    }

    fun decodeMap(data: ByteArray): Map<String, Any> {
        val cursor = intArrayOf(0)
        val decoded = readValue(data, cursor)
        @Suppress("UNCHECKED_CAST")
        return (decoded as? Map<String, Any>) ?: emptyMap()
    }

    private fun readValue(data: ByteArray, cursor: IntArray): Any {
        if (cursor[0] >= data.size) throw IllegalArgumentException("Unexpected end of CBOR")
        val initial = data[cursor[0]++].toInt() and 0xFF
        val major = initial ushr 5
        val info = initial and 0x1F
        val len = readLen(data, cursor, info)
        return when (major) {
            0 -> len
            1 -> -1L - len
            2 -> {
                val n = len.toInt()
                require(cursor[0] + n <= data.size) { "CBOR bytes overflow" }
                val slice = data.copyOfRange(cursor[0], cursor[0] + n)
                cursor[0] += n
                slice
            }
            3 -> {
                val n = len.toInt()
                require(cursor[0] + n <= data.size) { "CBOR text overflow" }
                val str = String(data, cursor[0], n, Charsets.UTF_8)
                cursor[0] += n
                str
            }
            5 -> {
                val count = len.toInt()
                val map = LinkedHashMap<String, Any>(count)
                repeat(count) {
                    val key = readValue(data, cursor).toString()
                    val valObj = readValue(data, cursor)
                    map[key] = valObj
                }
                map
            }
            7 -> when (info) {
                20 -> false
                21 -> true
                else -> Unit
            }
            else -> throw IllegalArgumentException("Unsupported CBOR major type: $major")
        }
    }

    private fun readLen(data: ByteArray, cursor: IntArray, info: Int): Long {
        return when {
            info < 24 -> info.toLong()
            info == 24 -> (data[cursor[0]++].toInt() and 0xFF).toLong()
            info == 25 -> {
                val b0 = (data[cursor[0]++].toInt() and 0xFF).toLong()
                val b1 = (data[cursor[0]++].toInt() and 0xFF).toLong()
                (b0 shl 8) or b1
            }
            info == 26 -> {
                var v = 0L
                repeat(4) { v = (v shl 8) or (data[cursor[0]++].toInt() and 0xFF).toLong() }
                v
            }
            info == 27 -> {
                var v = 0L
                repeat(8) { v = (v shl 8) or (data[cursor[0]++].toInt() and 0xFF).toLong() }
                v
            }
            else -> throw IllegalArgumentException("Unsupported CBOR additional info: $info")
        }
    }
}
