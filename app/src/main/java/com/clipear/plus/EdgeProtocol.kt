package com.clipear.plus

import java.util.Locale
import kotlin.math.roundToInt

internal object EdgeProtocol {
    val voices = listOf("es-US-AlonsoNeural", "es-MX-JorgeNeural", "es-AR-TomasNeural")
    val labels = listOf("Alonso · Español (EE. UU.)", "Jorge · Español (México)", "Tomás · Español (Argentina)")

    fun validVoice(saved: String?) = saved?.takeIf { it in voices } ?: voices.first()

    fun name(voice: String) = labels[voices.indexOf(voice)].substringBefore(" ·")

    fun ssml(text: String, voice: String, speed: Float, pitch: Float): String {
        require(voice in voices)
        val locale = voice.take(5)
        val rate = String.format(Locale.US, "%+d%%", ((speed - 1f) * 100).roundToInt())
        val hz = String.format(Locale.US, "%+dHz", ((pitch - 1f) * 100).roundToInt())
        val safe = text.map { if (it < ' ' && it !in "\n\r\t") ' ' else it }.joinToString("")
            .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        return "<speak xmlns='http://www.w3.org/2001/10/synthesis' version='1.0' xml:lang='$locale'>" +
            "<voice name='$voice'>" +
            "<prosody rate='$rate' pitch='$hz' volume='+0%'>$safe</prosody></voice></speak>"
    }

    fun audio(packet: ByteArray): ByteArray {
        require(packet.size >= 2)
        val length = (packet[0].toInt() and 255) * 256 + (packet[1].toInt() and 255)
        require(length + 2 <= packet.size)
        val headers = String(packet, 2, length, Charsets.US_ASCII)
        require(headers.lineSequence().any { it.trim().equals("Path:audio", true) })
        return packet.copyOfRange(2 + length, packet.size)
    }

    // MPEG-2 Layer III, 24 kHz, 48 kb/s. Conserva tramas incompletas entre mensajes.
    class Frames {
        private var tail = ByteArray(0)
        fun append(data: ByteArray): List<ByteArray> {
            val bytes = tail + data
            val frames = mutableListOf<ByteArray>()
            var i = 0
            while (i + 4 <= bytes.size) {
                val flags = bytes[i + 2].toInt() and 255
                if (bytes[i].toInt() != -1 || (bytes[i+1].toInt() and 254) != 242 ||
                    (flags and 252) != 100) {
                    i++
                    continue
                }
                val end = i + 144 + ((flags shr 1) and 1)
                if (end > bytes.size) break
                frames.add(bytes.copyOfRange(i, end))
                i = end
            }
            tail = bytes.copyOfRange(i, bytes.size)
            return frames
        }
    }
}
