package com.clipear.plus

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

// Parámetros de interoperabilidad de Sec-MS-GEC v2 según edge-tts
// https://github.com/rany2/edge-tts/blob/master/src/edge_tts/drm.py
internal object EdgeVersion {
    private val initial = intArrayOf(1779033703, -1150833019, 1013904242, -1521486534, 1359893119, -1694144372, 528734635, 1541459225)
    private val partial = intArrayOf(-39862622, -1859896089, -1102475116, -852615670, 1811967817, 79508907, -21977116, 66059218)
    private val schedule = intArrayOf(-349913186, 358115615, -1597989150, 217723578, -1507660148, -774007663, -1059248736, -102298954, -255650445, 1884868174, 1904797190, 15051571, -765939616, 1920361828)
    private val rounds = intArrayOf(1116352408, 1899447441, -1245643825, -373957723, 961987163, 1508970993, -1841331548, -1424204075, -670586216, 310598401, 607225278, 1426881987, 1925078388, -2132889090, -1680079193, -1046744716, -459576895, -272742522, 264347078, 604807628, 770255983, 1249150122, 1555081692, 1996064986, -1740746414, -1473132947, -1341970488, -1084653625, -958395405, -710438585, 113926993, 338241895, 666307205, 773529912, 1294757372, 1396182291, 1695183700, 1986661051, -2117940946, -1838011259, -1564481375, -1474664885, -1035236496, -949202525, -778901479, -694614492, -200395387, 275423344, 430227734, 506948616, 659060556, 883997877, 958139571, 1322822218, 1537002063, 1747873779, 1955562222, 2024104815, -2067236844, -1933114872, -1866530822, -1538233109, -1090935817, -965641998)
    private val prefix = intArrayOf(-399601231, -1289289520, 1155409094, -1998588643, 1005282748, 693190712, -929277645, -1289172001, -1927364079, -737823531, 827258325, 652566332, -383479375, 1618477510, -257574443, -2102214149, 101076211, -95312934, -629540256, 545047652, -1093532320, 1010595059, -1980118536, -758035615, 905590982, -1157324095, -884350010, -983408281)
    private fun Int.r(n: Int) = Integer.rotateRight(this, n)
    private fun low(x: Int) = x.r(7) xor x.r(18) xor (x ushr 3)
    private fun high(x: Int) = x.r(17) xor x.r(19) xor (x ushr 10)

    private fun digest(input: ByteArray): ByteArray {
        require(input.size == 50)
        val bytes = ByteBuffer.allocate(128)
        bytes.position(57)
        bytes.put(input)
        bytes.put(128.toByte())
        bytes.putLong(120, 107L * 8)
        val state = initial.copyOf()
        for (block in 0..1) {
            val words = IntArray(64)
            for (i in 0..15) words[i] = bytes.getInt(block * 64 + 4 * i)
            for (i in 16..63) {
                val a = high(words[i-2])
                val b = low(words[i-15])
                words[i] = if (block == 0 && i < 30) {
                    schedule[i-16] + words[i-7] + (if (i == 16) a xor 0xB92C0 else a) +
                        (if (i == 29) b xor 0x59C0B80 else b)
                } else {
                    a + b + words[i-7] + words[i-16] +
                        (if (block == 0 && i == 30) 0xC9DC06A7.toInt() - rounds[14] else 0)
                }
            }
            val v = (if (block == 0) partial else state).copyOf()
            for (i in (if (block == 0) 14 else 0)..63) {
                val x = v[0]
                val y = v[4]
                val k = if (block == 0 && i == 14) 0xC9DC06A7.toInt() else rounds[i]
                val u = v[7] + (y.r(6) xor y.r(11) xor y.r(25)) +
                    (v[6] xor (y and (v[5] xor v[6]))) + k + words[i]
                val z = (x.r(2) xor x.r(13) xor x.r(22)) +
                    ((x and v[1]) xor ((x xor v[1]) and v[2]))
                for (j in 7 downTo 1) v[j] = v[j-1]
                v[4] += u
                v[0] = u + z
            }
            for (i in state.indices) state[i] += v[i]
        }
        return ByteBuffer.allocate(32).apply { state.forEach { putInt(it) } }.array()
    }

    fun header(data: ByteArray): String {
        val hash = digest(data)
        val keys = ByteBuffer.wrap(hash).order(ByteOrder.LITTLE_ENDIAN)
        val key = intArrayOf(keys.int or 1, keys.int or 1)
        val src = ByteBuffer.allocate(56).order(ByteOrder.LITTLE_ENDIAN)
        src.position(1)
        src.put(data)
        var chain = 0
        var sum = 0
        var last = 0
        var total = 0
        for (i in 0 until 28) {
            val odd = i % 2
            val factor = key[odd]
            val word = if (i < 14) prefix[2*i] * 0x82893933.toInt() else src.getInt(4*(i-14))
            val x = (word + if (i == 14) 0xF2F90B1A.toInt() * 0x82893933.toInt() else 0) * factor
            val bias = if (i < 14) prefix[2*i+1] else
                word.r(16) * (if (odd == 0) 0xEF0569FB.toInt() else 0xC31713DB.toInt()) +
                    (if (i == 14) 0x0B1A0000 else 0)
            val q = (x + bias).r(16) * (if (odd == 0) 0x76F50F34 else 0x1881CE3C)
            last = q + q.r(16) * (if (odd == 0) 0xC3EFEA97.toInt() else 0x35BD1EC9)
            total += last
            chain = chain * factor + x
            if (odd == 0) {
                chain = chain.r(16) * 0xCF98B111.toInt()
                chain = chain.r(16) * 0x87085B9F.toInt()
                chain = chain.r(16) * 0x12CEB96D
                chain = chain.r(16) * 0x257E1D83
            } else {
                chain = chain.r(16) * 0xA27416F5.toInt()
                chain = chain.r(16) * 0xD38396FF.toInt()
                chain = chain.r(16) * 0x7C932B89
                chain = chain.r(16) * 0xBFA49F69.toInt()
            }
            sum += chain
        }
        val first = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(last xor chain).putInt(total xor sum).array()
        fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02X".format(Locale.US, it) }
        return hex(first) + "-" + hex(hash)
    }
}
