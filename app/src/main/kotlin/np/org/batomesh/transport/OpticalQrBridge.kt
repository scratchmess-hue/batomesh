package np.org.batomesh.transport

import np.org.batomesh.protocol.BatoPacket
import np.org.batomesh.protocol.BatoWireCodec
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Layer 3 — Radio-Free Optical QR Packet Bridge.
 * Encodes/decodes BatoPacket wire bytes into compact `BATO1:<Base45(Zlib(wire))>` strings.
 */
object OpticalQrBridge {

    private const val PREFIX = "BATO1:"
    private const val BASE45_CHARSET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:"

    fun encodePacketToQrString(packet: BatoPacket): String {
        val raw = BatoWireCodec.encode(packet)
        val compressed = zlibCompress(raw)
        return PREFIX + base45Encode(compressed)
    }

    fun decodeQrStringToPacket(qrText: String): BatoPacket? {
        val trimmed = qrText.trim()
        if (!trimmed.startsWith(PREFIX)) return null
        val payload = trimmed.removePrefix(PREFIX)
        return runCatching {
            val compressed = base45Decode(payload)
            val raw = zlibDecompress(compressed)
            BatoWireCodec.decode(raw)
        }.getOrNull()
    }

    private fun zlibCompress(input: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION)
        deflater.setInput(input)
        deflater.finish()
        val out = ByteArrayOutputStream(input.size)
        val buf = ByteArray(256)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            out.write(buf, 0, n)
        }
        deflater.end()
        return out.toByteArray()
    }

    private fun zlibDecompress(input: ByteArray): ByteArray {
        val inflater = Inflater()
        inflater.setInput(input)
        val out = ByteArrayOutputStream(input.size * 2)
        val buf = ByteArray(256)
        while (!inflater.finished()) {
            val n = inflater.inflate(buf)
            if (n == 0 && inflater.needsInput()) break
            out.write(buf, 0, n)
        }
        inflater.end()
        return out.toByteArray()
    }

    fun base45Encode(data: ByteArray): String {
        val sb = StringBuilder((data.size * 3 + 1) / 2)
        var i = 0
        while (i < data.size) {
            if (i + 1 < data.size) {
                val x = ((data[i].toInt() and 0xFF) shl 8) or (data[i + 1].toInt() and 0xFF)
                val c = x % 45
                val d = (x / 45) % 45
                val e = x / (45 * 45)
                sb.append(BASE45_CHARSET[c])
                sb.append(BASE45_CHARSET[d])
                sb.append(BASE45_CHARSET[e])
                i += 2
            } else {
                val x = data[i].toInt() and 0xFF
                val c = x % 45
                val d = x / 45
                sb.append(BASE45_CHARSET[c])
                sb.append(BASE45_CHARSET[d])
                i++
            }
        }
        return sb.toString()
    }

    fun base45Decode(str: String): ByteArray {
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < str.length) {
            require(i + 1 < str.length) { "Invalid Base45 length" }
            val c = BASE45_CHARSET.indexOf(str[i])
            val d = BASE45_CHARSET.indexOf(str[i + 1])
            require(c >= 0 && d >= 0) { "Invalid Base45 char" }
            if (i + 2 < str.length) {
                val e = BASE45_CHARSET.indexOf(str[i + 2])
                require(e >= 0) { "Invalid Base45 char" }
                val x = c + d * 45 + e * 45 * 45
                require(x <= 0xFFFF) { "Base45 overflow" }
                out.write((x shr 8) and 0xFF)
                out.write(x and 0xFF)
                i += 3
            } else {
                val x = c + d * 45
                require(x <= 0xFF) { "Base45 overflow" }
                out.write(x)
                i += 2
            }
        }
        return out.toByteArray()
    }
}
