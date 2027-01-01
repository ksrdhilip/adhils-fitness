package com.adhils.fitness.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString

/** SHA-256 (FIPS 180-4), kept here so Android, iOS and tests run identical code. Checked against published vectors. */
class Sha256 private constructor(private val h: IntArray, private val block: ByteArray, private var used: Int, private var total: Long) {
    constructor() : this(IV.copyOf(), ByteArray(64), 0, 0)
    private val w = IntArray(64)
    fun copy() = Sha256(h.copyOf(), block.copyOf(), used, total)
    fun update(data: ByteArray, offset: Int = 0, length: Int = data.size): Sha256 {
        var at = offset; val end = offset + length
        total += length
        while (at < end) {
            val n = minOf(64 - used, end - at)
            data.copyInto(block, used, at, at + n); used += n; at += n
            if (used == 64) { compress(); used = 0 }
        }
        return this
    }
    fun digest(): ByteArray {
        val bits = total * 8
        block[used++] = 0x80.toByte()
        if (used > 56) { block.fill(0, used, 64); compress(); used = 0 }
        block.fill(0, used, 56)
        for (i in 0..7) block[56 + i] = (bits ushr (56 - 8 * i)).toByte()
        compress()
        return ByteArray(32) { (h[it / 4] ushr (24 - 8 * (it % 4))).toByte() }
    }
    private fun compress() {
        for (i in 0..15) w[i] = ((block[4 * i].toInt() and 255) shl 24) or ((block[4 * i + 1].toInt() and 255) shl 16) or
            ((block[4 * i + 2].toInt() and 255) shl 8) or (block[4 * i + 3].toInt() and 255)
        for (i in 16..63) {
            val a = w[i - 15]; val b = w[i - 2]
            w[i] = w[i - 16] + (a.rotateRight(7) xor a.rotateRight(18) xor (a ushr 3)) + w[i - 7] +
                (b.rotateRight(17) xor b.rotateRight(19) xor (b ushr 10))
        }
        var a = h[0]; var b = h[1]; var c = h[2]; var d = h[3]; var e = h[4]; var f = h[5]; var g = h[6]; var hh = h[7]
        for (i in 0..63) {
            val t1 = hh + (e.rotateRight(6) xor e.rotateRight(11) xor e.rotateRight(25)) + ((e and f) xor (e.inv() and g)) + K[i] + w[i]
            val t2 = (a.rotateRight(2) xor a.rotateRight(13) xor a.rotateRight(22)) + ((a and b) xor (a and c) xor (b and c))
            hh = g; g = f; f = e; e = d + t1; d = c; c = b; b = a; a = t1 + t2
        }
        h[0] += a; h[1] += b; h[2] += c; h[3] += d; h[4] += e; h[5] += f; h[6] += g; h[7] += hh
    }
    companion object {
        private val IV = longArrayOf(0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19).map { it.toInt() }.toIntArray()
        private val K = longArrayOf(
            0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
            0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
            0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
            0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
            0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
            0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
            0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
            0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2).map { it.toInt() }.toIntArray()
        fun hash(data: ByteArray) = Sha256().update(data).digest()
    }
}

/** HMAC-SHA256 (RFC 2104) with the key schedule reused between calls. */
class HmacSha256(key: ByteArray) {
    private val inner: Sha256
    private val outer: Sha256
    init {
        val k = (if (key.size > 64) Sha256.hash(key) else key).copyOf(64)
        inner = Sha256().update(ByteArray(64) { (k[it].toInt() xor 0x36).toByte() })
        outer = Sha256().update(ByteArray(64) { (k[it].toInt() xor 0x5c).toByte() })
    }
    fun mac(data: ByteArray, offset: Int = 0, length: Int = data.size): ByteArray =
        outer.copy().update(inner.copy().update(data, offset, length).digest()).digest()
    fun mac(text: String) = mac(text.encodeToByteArray())
}

fun ByteArray.toHex(): String = buildString(size * 2) { for (b in this@toHex) { append(HEX[(b.toInt() ushr 4) and 15]); append(HEX[b.toInt() and 15]) } }
private const val HEX = "0123456789abcdef"
fun sameBytes(a: ByteArray, b: ByteArray): Boolean {
    if (a.size != b.size) return false
    var diff = 0
    for (i in a.indices) diff = diff or (a[i].toInt() xor b[i].toInt())
    return diff == 0
}

@Serializable data class SecureHello(val v: Int, val session: String, val server_nonce: String, val server_id: String, val proof: String)
@Serializable data class SecureRequestHead(val method: String, val path: String, val content_type: String)
@Serializable data class SecureResponseHead(val status: Int, val content_type: String = "")

/**
 * Pre-shared-key channel between the app and the user's own backend.
 *
 * The backend key is never sent. The backend first proves it holds the same key by answering a random
 * challenge, and only then does the app send anything private, encrypted and authenticated with keys that
 * are used for one request and one response. A device that merely answers at the saved address learns nothing.
 *
 * Construction: HMAC-SHA256 for proof and key derivation, HMAC-SHA256 in counter mode as the keystream, and
 * HMAC-SHA256 over the ciphertext (encrypt-then-MAC). It protects local HTTP; use HTTPS beyond a home network.
 * There is no forward secrecy: someone who records traffic and later learns the key can read it.
 */
class SecureChannel(secret: String, clientNonce: String, hello: SecureHello) {
    private val sendKey: HmacSha256
    private val sendMac: HmacSha256
    private val receiveKey: HmacSha256
    private val receiveMac: HmacSha256
    val serverId = hello.server_id
    init {
        val root = HmacSha256(secret.encodeToByteArray())
        val transcript = "$clientNonce|${hello.server_nonce}|${hello.session}|${hello.server_id}"
        val valid = hello.v == 1 && hello.server_nonce.length == 64 && hello.server_id.isNotBlank() &&
            sameBytes(root.mac("adhils-secure-v1|server-proof|$transcript").toHex().encodeToByteArray(), hello.proof.encodeToByteArray())
        if (!valid) throw UnverifiedServerException()
        val master = HmacSha256(root.mac("adhils-secure-v1|master|$transcript"))
        sendKey = HmacSha256(master.mac("c2s-enc")); sendMac = HmacSha256(master.mac("c2s-mac"))
        receiveKey = HmacSha256(master.mac("s2c-enc")); receiveMac = HmacSha256(master.mac("s2c-mac"))
    }
    fun seal(head: SecureRequestHead, body: ByteArray): ByteArray {
        val h = AppJson.encodeToString(head).encodeToByteArray()
        val plain = ByteArray(4 + h.size + body.size)
        for (i in 0..3) plain[i] = (h.size ushr (24 - 8 * i)).toByte()
        h.copyInto(plain, 4); body.copyInto(plain, 4 + h.size)
        xorKeystream(sendKey, plain)
        return plain + sendMac.mac(plain)
    }
    fun open(sealed: ByteArray): Pair<SecureResponseHead, ByteArray> {
        if (sealed.size < 36) throw UnverifiedServerException()
        val size = sealed.size - 32
        if (!sameBytes(receiveMac.mac(sealed, 0, size), sealed.copyOfRange(size, sealed.size))) throw UnverifiedServerException()
        val plain = sealed.copyOf(size)
        xorKeystream(receiveKey, plain)
        var headSize = 0
        for (i in 0..3) headSize = (headSize shl 8) or (plain[i].toInt() and 255)
        require(headSize in 2..(size - 4)) { "Malformed backend response" }
        return AppJson.decodeFromString<SecureResponseHead>(plain.decodeToString(4, 4 + headSize)) to plain.copyOfRange(4 + headSize, size)
    }
    private fun xorKeystream(key: HmacSha256, data: ByteArray) {
        val counter = ByteArray(8)
        var at = 0; var index = 0L
        while (at < data.size) {
            for (i in 0..7) counter[i] = (index ushr (56 - 8 * i)).toByte()
            val stream = key.mac(counter)
            val n = minOf(32, data.size - at)
            for (i in 0 until n) data[at + i] = (data[at + i].toInt() xor stream[i].toInt()).toByte()
            at += n; index++
        }
    }
}
class UnverifiedServerException : Exception("The device at this address did not prove it is your backend, so nothing was sent.")
