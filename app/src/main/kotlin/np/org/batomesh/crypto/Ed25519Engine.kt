package np.org.batomesh.crypto

import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Pure-Kotlin RFC 8032 Ed25519 implementation (zero external dependencies, works on Android API 26–36).
 */
object Ed25519Engine {

    private val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val L: BigInteger = BigInteger.ONE.shiftLeft(252)
        .add(BigInteger("27742317777372353535851937790883648493"))
    private val D: BigInteger = BigInteger.valueOf(-121665)
        .multiply(BigInteger.valueOf(121666).modInverse(P))
        .mod(P)
    private val TWO_D: BigInteger = D.shiftLeft(1).mod(P)
    private val SQRT_M1: BigInteger = BigInteger.valueOf(2)
        .modPow(P.subtract(BigInteger.ONE).shiftRight(2), P)

    private val BY: BigInteger = BigInteger.valueOf(4)
        .multiply(BigInteger.valueOf(5).modInverse(P))
        .mod(P)
    private val BX: BigInteger = recoverX(BY, 0)!!

    private data class ExtPoint(
        val x: BigInteger,
        val y: BigInteger,
        val z: BigInteger,
        val t: BigInteger
    )

    private val IDENTITY = ExtPoint(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)
    private val BASE = ExtPoint(BX, BY, BigInteger.ONE, BX.multiply(BY).mod(P))

    private fun sha512(vararg parts: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-512")
        for (p in parts) md.update(p)
        return md.digest()
    }

    private fun fromLittleEndian(bytes: ByteArray): BigInteger {
        val rev = ByteArray(bytes.size)
        for (i in bytes.indices) rev[bytes.size - 1 - i] = bytes[i]
        return BigInteger(1, rev)
    }

    private fun toLittleEndian32(v: BigInteger): ByteArray {
        val raw = v.mod(BigInteger.ONE.shiftLeft(256)).toByteArray()
        val out = ByteArray(32)
        var outIdx = 0
        for (i in raw.size - 1 downTo 0) {
            if (outIdx >= 32) break
            out[outIdx++] = raw[i]
        }
        return out
    }

    private fun recoverX(y: BigInteger, xSign: Int): BigInteger? {
        if (y >= P) return null
        val y2 = y.multiply(y).mod(P)
        val u = y2.subtract(BigInteger.ONE).mod(P)
        val v = D.multiply(y2).add(BigInteger.ONE).mod(P)
        val v3 = v.pow(3).mod(P)
        val v7 = v3.multiply(v3).multiply(v).mod(P)
        val exp = P.subtract(BigInteger.valueOf(5)).shiftRight(3)
        var x = u.multiply(v3).multiply(u.multiply(v7).modPow(exp, P)).mod(P)
        val vx2 = v.multiply(x).multiply(x).mod(P)
        if (vx2 == u.mod(P)) {
            // ok
        } else if (vx2 == u.negate().mod(P)) {
            x = x.multiply(SQRT_M1).mod(P)
        } else {
            return null
        }
        if (x == BigInteger.ZERO && xSign != 0) return null
        if (x.testBit(0) != (xSign != 0)) {
            x = P.subtract(x)
        }
        return x
    }

    private fun pointAdd(p1: ExtPoint, p2: ExtPoint): ExtPoint {
        val a = p1.y.subtract(p1.x).multiply(p2.y.subtract(p2.x)).mod(P)
        val b = p1.y.add(p1.x).multiply(p2.y.add(p2.x)).mod(P)
        val c = p1.t.multiply(TWO_D).multiply(p2.t).mod(P)
        val d = p1.z.shiftLeft(1).multiply(p2.z).mod(P)
        val e = b.subtract(a).mod(P)
        val f = d.subtract(c).mod(P)
        val g = d.add(c).mod(P)
        val h = b.add(a).mod(P)
        return ExtPoint(
            x = e.multiply(f).mod(P),
            y = g.multiply(h).mod(P),
            z = f.multiply(g).mod(P),
            t = e.multiply(h).mod(P)
        )
    }

    private fun scalarMul(point: ExtPoint, scalar: BigInteger): ExtPoint {
        var res = IDENTITY
        var temp = point
        var k = scalar
        while (k > BigInteger.ZERO) {
            if (k.testBit(0)) res = pointAdd(res, temp)
            temp = pointAdd(temp, temp)
            k = k.shiftRight(1)
        }
        return res
    }

    private fun encodePoint(pt: ExtPoint): ByteArray {
        val zInv = pt.z.modInverse(P)
        val x = pt.x.multiply(zInv).mod(P)
        val y = pt.y.multiply(zInv).mod(P)
        val out = toLittleEndian32(y)
        if (x.testBit(0)) {
            out[31] = (out[31].toInt() or 0x80).toByte()
        }
        return out
    }

    private fun decodePoint(enc: ByteArray): ExtPoint? {
        if (enc.size != 32) return null
        val copy = enc.copyOf()
        val xSign = (copy[31].toInt() ushr 7) and 1
        copy[31] = (copy[31].toInt() and 0x7F).toByte()
        val y = fromLittleEndian(copy)
        val x = recoverX(y, xSign) ?: return null
        return ExtPoint(x, y, BigInteger.ONE, x.multiply(y).mod(P))
    }

    private fun clampScalar(seedHashFirst32: ByteArray): BigInteger {
        val a = seedHashFirst32.copyOf()
        a[0] = (a[0].toInt() and 248).toByte()
        a[31] = (a[31].toInt() and 127).toByte()
        a[31] = (a[31].toInt() or 64).toByte()
        return fromLittleEndian(a)
    }

    fun generateSeed(random: SecureRandom = SecureRandom()): ByteArray {
        val seed = ByteArray(32)
        random.nextBytes(seed)
        return seed
    }

    fun publicKeyFromSeed(seed: ByteArray): ByteArray {
        require(seed.size == 32) { "Ed25519 seed must be 32 bytes" }
        val h = sha512(seed)
        val a = clampScalar(h.copyOfRange(0, 32))
        return encodePoint(scalarMul(BASE, a))
    }

    fun sign(seed: ByteArray, message: ByteArray): ByteArray {
        require(seed.size == 32) { "Ed25519 seed must be 32 bytes" }
        val h = sha512(seed)
        val a = clampScalar(h.copyOfRange(0, 32))
        val prefix = h.copyOfRange(32, 64)
        val pubKey = encodePoint(scalarMul(BASE, a))

        val r = fromLittleEndian(sha512(prefix, message)).mod(L)
        val rEnc = encodePoint(scalarMul(BASE, r))
        val k = fromLittleEndian(sha512(rEnc, pubKey, message)).mod(L)
        val s = r.add(k.multiply(a)).mod(L)

        val sig = ByteArray(64)
        System.arraycopy(rEnc, 0, sig, 0, 32)
        System.arraycopy(toLittleEndian32(s), 0, sig, 32, 32)
        return sig
    }

    fun verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
        if (publicKey.size != 32 || signature.size != 64) return false
        val aPt = decodePoint(publicKey) ?: return false
        val rEnc = signature.copyOfRange(0, 32)
        val rPt = decodePoint(rEnc) ?: return false
        val s = fromLittleEndian(signature.copyOfRange(32, 64))
        if (s >= L) return false

        val k = fromLittleEndian(sha512(rEnc, publicKey, message)).mod(L)
        val lhs = scalarMul(BASE, s)
        val rhs = pointAdd(rPt, scalarMul(aPt, k))

        val xEqual = lhs.x.multiply(rhs.z).mod(P) == rhs.x.multiply(lhs.z).mod(P)
        val yEqual = lhs.y.multiply(rhs.z).mod(P) == rhs.y.multiply(lhs.z).mod(P)
        return xEqual && yEqual
    }
}
