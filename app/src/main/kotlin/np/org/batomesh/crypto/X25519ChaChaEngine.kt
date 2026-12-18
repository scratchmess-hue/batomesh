package np.org.batomesh.crypto

import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Pure-Kotlin RFC 7748 (X25519) + RFC 8439 (ChaCha20-Poly1305 AEAD).
 */
object X25519ChaChaEngine {

    private val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val A24: BigInteger = BigInteger.valueOf(121665)
    private val P_POLY: BigInteger = BigInteger.ONE.shiftLeft(130).subtract(BigInteger.valueOf(5))

    private val BASE_U: ByteArray = ByteArray(32).apply { this[0] = 9 }

    fun generatePrivateKey(random: SecureRandom = SecureRandom()): ByteArray {
        val k = ByteArray(32)
        random.nextBytes(k)
        k[0] = (k[0].toInt() and 248).toByte()
        k[31] = (k[31].toInt() and 127).toByte()
        k[31] = (k[31].toInt() or 64).toByte()
        return k
    }

    fun publicFromPrivate(privateKey: ByteArray): ByteArray = x25519(privateKey, BASE_U)

    fun sharedSecret(privateKey: ByteArray, peerPublicKey: ByteArray): ByteArray {
        val raw = x25519(privateKey, peerPublicKey)
        return MessageDigest.getInstance("SHA-256").digest(raw)
    }

    private fun decodeU(uBytes: ByteArray): BigInteger {
        val copy = uBytes.copyOf(32)
        copy[31] = (copy[31].toInt() and 127).toByte()
        val rev = ByteArray(32)
        for (i in 0 until 32) rev[31 - i] = copy[i]
        return BigInteger(1, rev)
    }

    private fun decodeScalar(kBytes: ByteArray): BigInteger {
        val copy = kBytes.copyOf(32)
        copy[0] = (copy[0].toInt() and 248).toByte()
        copy[31] = (copy[31].toInt() and 127).toByte()
        copy[31] = (copy[31].toInt() or 64).toByte()
        val rev = ByteArray(32)
        for (i in 0 until 32) rev[31 - i] = copy[i]
        return BigInteger(1, rev)
    }

    private fun encodeU(u: BigInteger): ByteArray {
        val raw = u.mod(P).toByteArray()
        val out = ByteArray(32)
        var outIdx = 0
        for (i in raw.size - 1 downTo 0) {
            if (outIdx >= 32) break
            out[outIdx++] = raw[i]
        }
        return out
    }

    fun x25519(kBytes: ByteArray, uBytes: ByteArray): ByteArray {
        require(kBytes.size == 32 && uBytes.size == 32) { "X25519 keys must be 32 bytes" }
        val k = decodeScalar(kBytes)
        val u = decodeU(uBytes)
        var x2 = BigInteger.ONE
        var z2 = BigInteger.ZERO
        var x3 = u
        var z3 = BigInteger.ONE
        var swap = 0

        for (t in 254 downTo 0) {
            val kt = if (k.testBit(t)) 1 else 0
            swap = swap xor kt
            if (swap != 0) {
                val tx = x2; x2 = x3; x3 = tx
                val tz = z2; z2 = z3; z3 = tz
            }
            swap = kt

            val a = x2.add(z2).mod(P)
            val aa = a.multiply(a).mod(P)
            val b = x2.subtract(z2).mod(P)
            val bb = b.multiply(b).mod(P)
            val e = aa.subtract(bb).mod(P)
            val c = x3.add(z3).mod(P)
            val d = x3.subtract(z3).mod(P)
            val da = d.multiply(a).mod(P)
            val cb = c.multiply(b).mod(P)
            x3 = da.add(cb).mod(P).pow(2).mod(P)
            z3 = u.multiply(da.subtract(cb).mod(P).pow(2)).mod(P)
            x2 = aa.multiply(bb).mod(P)
            z2 = e.multiply(aa.add(A24.multiply(e)).mod(P)).mod(P)
        }
        if (swap != 0) {
            val tx = x2; x2 = x3; x3 = tx
            val tz = z2; z2 = z3; z3 = tz
        }
        val res = if (z2 == BigInteger.ZERO) BigInteger.ZERO else x2.multiply(z2.modPow(P.subtract(BigInteger.TWO), P)).mod(P)
        return encodeU(res)
    }

    // --- ChaCha20-Poly1305 (RFC 8439) ---

    private fun rotl32(v: Int, c: Int): Int = (v shl c) or (v ushr (32 - c))

    private fun quarterRound(s: IntArray, a: Int, b: Int, c: Int, d: Int) {
        s[a] += s[b]; s[d] = rotl32(s[d] xor s[a], 16)
        s[c] += s[d]; s[b] = rotl32(s[b] xor s[c], 12)
        s[a] += s[b]; s[d] = rotl32(s[d] xor s[a], 8)
        s[c] += s[d]; s[b] = rotl32(s[b] xor s[c], 7)
    }

    private fun chachaBlock(key: ByteArray, counter: Int, nonce: ByteArray): ByteArray {
        val state = IntArray(16)
        state[0] = 0x61707865
        state[1] = 0x3320646e
        state[2] = 0x79622d32
        state[3] = 0x6b206574
        val kb = ByteBuffer.wrap(key).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 8) state[4 + i] = kb.int
        state[12] = counter
        val nb = ByteBuffer.wrap(nonce).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 3) state[13 + i] = nb.int

        val working = state.copyOf()
        repeat(10) {
            quarterRound(working, 0, 4, 8, 12)
            quarterRound(working, 1, 5, 9, 13)
            quarterRound(working, 2, 6, 10, 14)
            quarterRound(working, 3, 7, 11, 15)
            quarterRound(working, 0, 5, 10, 15)
            quarterRound(working, 1, 6, 11, 12)
            quarterRound(working, 2, 7, 8, 13)
            quarterRound(working, 3, 4, 9, 14)
        }
        val out = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 16) out.putInt(working[i] + state[i])
        return out.array()
    }

    private fun chacha20Xor(key: ByteArray, counterStart: Int, nonce: ByteArray, input: ByteArray): ByteArray {
        val out = ByteArray(input.size)
        var offset = 0
        var counter = counterStart
        while (offset < input.size) {
            val block = chachaBlock(key, counter++, nonce)
            val len = minOf(64, input.size - offset)
            for (i in 0 until len) {
                out[offset + i] = (input[offset + i].toInt() xor block[i].toInt()).toByte()
            }
            offset += len
        }
        return out
    }

    private fun poly1305Tag(otk: ByteArray, aad: ByteArray, ciphertext: ByteArray): ByteArray {
        val rBytes = otk.copyOfRange(0, 16)
        rBytes[3] = (rBytes[3].toInt() and 15).toByte()
        rBytes[7] = (rBytes[7].toInt() and 15).toByte()
        rBytes[11] = (rBytes[11].toInt() and 15).toByte()
        rBytes[15] = (rBytes[15].toInt() and 15).toByte()
        rBytes[4] = (rBytes[4].toInt() and 252).toByte()
        rBytes[8] = (rBytes[8].toInt() and 252).toByte()
        rBytes[12] = (rBytes[12].toInt() and 252).toByte()

        val r = fromLe(rBytes)
        val s = fromLe(otk.copyOfRange(16, 32))

        val macData = ByteBuffer.allocate(
            aad.size + pad16(aad.size) +
                ciphertext.size + pad16(ciphertext.size) + 16
        ).order(ByteOrder.LITTLE_ENDIAN)
        macData.put(aad)
        repeat(pad16(aad.size)) { macData.put(0) }
        macData.put(ciphertext)
        repeat(pad16(ciphertext.size)) { macData.put(0) }
        macData.putLong(aad.size.toLong())
        macData.putLong(ciphertext.size.toLong())

        val data = macData.array()
        var acc = BigInteger.ZERO
        var offset = 0
        while (offset < data.size) {
            val len = minOf(16, data.size - offset)
            val chunk = ByteArray(len + 1)
            System.arraycopy(data, offset, chunk, 0, len)
            chunk[len] = 1
            val n = fromLe(chunk)
            acc = acc.add(n).multiply(r).mod(P_POLY)
            offset += len
        }
        acc = acc.add(s)
        val raw = toLe16(acc)
        return raw
    }

    private fun pad16(len: Int): Int = (16 - (len % 16)) % 16

    private fun fromLe(bytes: ByteArray): BigInteger {
        val rev = ByteArray(bytes.size)
        for (i in bytes.indices) rev[bytes.size - 1 - i] = bytes[i]
        return BigInteger(1, rev)
    }

    private fun toLe16(v: BigInteger): ByteArray {
        val mod = v.mod(BigInteger.ONE.shiftLeft(128))
        val raw = mod.toByteArray()
        val out = ByteArray(16)
        var idx = 0
        for (i in raw.size - 1 downTo 0) {
            if (idx >= 16) break
            out[idx++] = raw[i]
        }
        return out
    }

    fun encrypt(key32: ByteArray, nonce12: ByteArray, plaintext: ByteArray, aad: ByteArray = ByteArray(0)): ByteArray {
        require(key32.size == 32 && nonce12.size == 12)
        val otk = chachaBlock(key32, 0, nonce12).copyOfRange(0, 32)
        val ct = chacha20Xor(key32, 1, nonce12, plaintext)
        val tag = poly1305Tag(otk, aad, ct)
        return ct + tag
    }

    fun decrypt(key32: ByteArray, nonce12: ByteArray, ciphertextWithTag: ByteArray, aad: ByteArray = ByteArray(0)): ByteArray? {
        require(key32.size == 32 && nonce12.size == 12)
        if (ciphertextWithTag.size < 16) return null
        val ctLen = ciphertextWithTag.size - 16
        val ct = ciphertextWithTag.copyOfRange(0, ctLen)
        val tag = ciphertextWithTag.copyOfRange(ctLen, ciphertextWithTag.size)
        val otk = chachaBlock(key32, 0, nonce12).copyOfRange(0, 32)
        val expected = poly1305Tag(otk, aad, ct)
        if (!MessageDigest.isEqual(tag, expected)) return null
        return chacha20Xor(key32, 1, nonce12, ct)
    }
}
