package ai.sammybuds.protocol

/**
 * realme "TL" / OPPO frame codec, as verified on a realme Buds T310 (firmware 1.1.0.45).
 *
 * frame:  AA <LEB128 len> <slice> 00 <cmd u16 LE> <seq u8> <payload len u16 LE> <payload>
 * len counts every byte after itself; for a whole message len = 7 + payload length.
 * A reply carries cmd | 0x8000 and the request's seq; payload[0] is a status byte.
 */
data class Packet(val cmd: Int, val seq: Int, val payload: ByteArray) {
    val isResponse get() = cmd and RESPONSE_BIT != 0
    val requestCmd get() = cmd and 0x7FFF
    override fun equals(other: Any?) =
        other is Packet && cmd == other.cmd && seq == other.seq && payload.contentEquals(other.payload)
    override fun hashCode() = 31 * (31 * cmd + seq) + payload.contentHashCode()
    override fun toString() = "Packet(0x%04X seq=%d %s)".format(cmd, seq, payload.toHex())

    companion object {
        const val RESPONSE_BIT = 0x8000
    }
}

object Frame {
    const val START: Int = 0xAA
    const val MAX_LEN = 4096

    fun leb128(value: Int): ByteArray {
        require(value >= 0)
        val out = ArrayList<Byte>(3)
        var n = value
        while (true) {
            val b = n and 0x7F
            n = n ushr 7
            if (n != 0) out.add((b or 0x80).toByte()) else { out.add(b.toByte()); return out.toByteArray() }
        }
    }

    fun build(cmd: Int, seq: Int, payload: ByteArray = ByteArray(0)): ByteArray {
        require(cmd in 0..0xFFFF) { "cmd out of range" }
        require(payload.size <= 0xFFFF)
        val packet = ByteArray(5 + payload.size)
        packet[0] = (cmd and 0xFF).toByte()
        packet[1] = (cmd ushr 8).toByte()
        packet[2] = (seq and 0xFF).toByte()
        packet[3] = (payload.size and 0xFF).toByte()
        packet[4] = (payload.size ushr 8).toByte()
        payload.copyInto(packet, 5)
        return byteArrayOf(START.toByte()) + leb128(packet.size + 2) + byteArrayOf(0, 0) + packet
    }
}

/**
 * Reassembles packets from an RFCOMM byte stream. Bytes before a start byte are dropped,
 * implausible lengths are treated as noise, and partial frames wait for more data.
 * Sliced (multi-frame) messages are counted and dropped: the T310 has not been seen to send them.
 */
class FrameParser {
    private var buf = ByteArray(0)
    var droppedSlices = 0
        private set
    var droppedNoiseBytes = 0
        private set

    fun push(bytes: ByteArray, count: Int = bytes.size): List<Packet> {
        buf += bytes.copyOf(count)
        val out = ArrayList<Packet>()
        while (true) {
            val start = buf.indexOfFirst { it.toInt() and 0xFF == Frame.START }
            if (start < 0) { droppedNoiseBytes += buf.size; buf = ByteArray(0); return out }
            if (start > 0) { droppedNoiseBytes += start; buf = buf.copyOfRange(start, buf.size) }
            var len = 0; var shift = 0; var i = 1; var complete = false
            while (i < buf.size && i <= 3) {           // at most 3 length bytes
                val b = buf[i].toInt() and 0xFF
                len = len or ((b and 0x7F) shl shift)
                i++
                if (b and 0x80 == 0) { complete = true; break }
                shift += 7
            }
            if (!complete) { if (i > 3) { dropStart(); continue } else return out }
            if (len < 4 || len > Frame.MAX_LEN) { dropStart(); continue }
            if (buf.size < i + len) return out
            val body = buf.copyOfRange(i, i + len)
            buf = buf.copyOfRange(i + len, buf.size)
            if (body[0].toInt() and 0x03 != 0) { droppedSlices++; continue }
            if (len < 7) continue
            val cmd = (body[2].toInt() and 0xFF) or ((body[3].toInt() and 0xFF) shl 8)
            val seq = body[4].toInt() and 0xFF
            val plen = (body[5].toInt() and 0xFF) or ((body[6].toInt() and 0xFF) shl 8)
            val end = minOf(7 + plen, body.size)
            out.add(Packet(cmd, seq, body.copyOfRange(7, end)))
        }
    }

    private fun dropStart() { droppedNoiseBytes++; buf = buf.copyOfRange(1, buf.size) }
}

fun ByteArray.toHex(): String = joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }
fun hex(s: String): ByteArray = s.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.map { it.toInt(16).toByte() }.toByteArray()
