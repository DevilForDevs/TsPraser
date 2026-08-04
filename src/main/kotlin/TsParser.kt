package demuxers.tsdemuxer

import java.io.RandomAccessFile



data class Info(
    val videoPid: Int,
    val audioPid: Int?,
    val codec: Int  // e.g. 0x1B = H.264, 0x24 = H.265
)

data class Sample(
    val pid: Int,
    val isKeyframe: Boolean,
    val pts: Long,
    val dts: Long,
    val data: ByteArray
)

class TsParser(private val input: RandomAccessFile) {

    private var info: Info? = null
    private var cachedSps: ByteArray? = null
    private var cachedPps: ByteArray? = null
    private val TS_PACKET_SIZE = 188
    private val SYNC_BYTE = 0x47.toByte()


    // ── PAT / PMT ─────────────────────────────────────────────────────────────

    fun parse(): Info {
        info?.let { return it }

        input.seek(0)
        val packet = ByteArray(TS_PACKET_SIZE)

        while (input.read(packet) == TS_PACKET_SIZE) {
            if (packet[0] != SYNC_BYTE) continue

            val pid = pid(packet)

            if (pid == 0x00) {                         // PAT
                val pmtPid = parsePat(packet) ?: continue
                val pmtPacket = findPid(pmtPid) ?: continue
                val result   = parsePmt(pmtPacket)   ?: continue
                info = result
                return result
            }
        }
        error("PAT not found")
    }

    private fun parsePat(packet: ByteArray): Int? {
        var offset = 4
        if ((packet[3].toInt() and 0x20) != 0)        // adaptation field present
            offset += 1 + (packet[4].toInt() and 0xFF)
        offset += (packet[offset].toInt() and 0xFF) + 1 // pointer field
        offset += 8                                    // table header

        while (offset + 4 <= TS_PACKET_SIZE) {
            val program = u16(packet, offset)
            val pmtPid  = u16(packet, offset + 2) and 0x1FFF
            if (program != 0) return pmtPid
            offset += 4
        }
        return null
    }

    private fun parsePmt(packet: ByteArray): Info? {
        var offset = 4
        if ((packet[3].toInt() and 0x20) != 0)
            offset += 1 + (packet[4].toInt() and 0xFF)
        offset += (packet[offset].toInt() and 0xFF) + 1
        val sectionLength = u16(packet, offset + 1) and 0x0FFF
        val end = offset + 3 + sectionLength - 4     // minus CRC
        offset += 8
        val programInfoLength = u16(packet, offset) and 0x0FFF
        offset += 2 + programInfoLength

        var videoPid: Int? = null
        var audioPid: Int? = null
        var codec = 0

        while (offset + 5 <= end) {
            val streamType = packet[offset].toInt() and 0xFF
            val esPid      = u16(packet, offset + 1) and 0x1FFF
            val esInfoLen  = u16(packet, offset + 3) and 0x0FFF
            offset += 5 + esInfoLen

            when (streamType) {
                0x1B, 0x24 -> if (videoPid == null) { videoPid = esPid; codec = streamType }
                0x03, 0x04, 0x0F, 0x11 -> if (audioPid == null) audioPid = esPid
            }
        }

        return videoPid?.let { Info(it, audioPid, codec) }
    }

    // ── Sample extraction ─────────────────────────────────────────────────────

    fun getNextSample(pid: Int): Sample? {
        val packet  = ByteArray(TS_PACKET_SIZE)
        val payload = mutableListOf<Byte>()
        var pts = 0L; var dts = 0L
        var started = false

        while (input.read(packet) == TS_PACKET_SIZE) {
            if (packet[0] != SYNC_BYTE) continue
            if (pid(packet) != pid) continue

            val payloadStart = (packet[1].toInt() and 0x40) != 0
            val adaptCtrl    = (packet[3].toInt() shr 4) and 0x03
            var payloadOff   = 4

            if (adaptCtrl == 2 || adaptCtrl == 3)
                payloadOff += 1 + (packet[4].toInt() and 0xFF)
            if (adaptCtrl == 0 || adaptCtrl == 2) continue

            if (payloadStart) {
                if (started && payload.isNotEmpty()) {
                    input.seek(input.filePointer - TS_PACKET_SIZE) // rewind for next call
                    return buildSample(pid, payload.toByteArray(), pts, dts)
                }

                // parse PES header
                if (packet[payloadOff]     == 0x00.toByte() &&
                    packet[payloadOff + 1] == 0x00.toByte() &&
                    packet[payloadOff + 2] == 0x01.toByte()
                ) {
                    val ptsDtsFlags    = (packet[payloadOff + 7].toInt() shr 6) and 0x03
                    val pesHeaderLen   = packet[payloadOff + 8].toInt() and 0xFF
                    if (ptsDtsFlags and 0x02 != 0) pts = readTs(packet, payloadOff + 9)
                    if (ptsDtsFlags and 0x01 != 0) dts = readTs(packet, payloadOff + 14) else dts = pts
                    payloadOff += 9 + pesHeaderLen
                }
                started = true
            }

            if (started)
                for (i in payloadOff until TS_PACKET_SIZE) payload.add(packet[i])
        }

        // EOF — flush last sample
        return if (started && payload.isNotEmpty())
            buildSample(pid, payload.toByteArray(), pts, dts) else null
    }

    private fun buildSample(pid: Int, data: ByteArray, pts: Long, dts: Long): Sample {
        val nals      = extractNals(data)
        val isKeyframe = nals.any { it.first == 5 }   // NAL_IDR

        // update SPS/PPS cache
        nals.forEach { (type, bytes) ->
            when (type) { 7 -> cachedSps = bytes; 8 -> cachedPps = bytes }
        }

        // inject SPS/PPS if keyframe lacks them
        val payload = if (isKeyframe && nals.none { it.first == 7 } &&
            cachedSps != null && cachedPps != null)
            cachedSps!! + cachedPps!! + data else data

        return Sample(pid, isKeyframe, pts, dts, payload)
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private fun findPid(pid: Int): ByteArray? {
        val packet = ByteArray(TS_PACKET_SIZE)
        val saved  = input.filePointer
        input.seek(0)
        while (input.read(packet) == TS_PACKET_SIZE)
            if (packet[0] == SYNC_BYTE && pid(packet) == pid) return packet
        input.seek(saved)
        return null
    }
    fun findStartCodes(data: ByteArray): List<Int> {
        val positions = mutableListOf<Int>()
        var i = 0
        while (i < data.size - 3) {
            if (data[i] == 0x00.toByte() && data[i + 1] == 0x00.toByte()) {
                when {
                    data[i + 2] == 0x01.toByte() -> { positions.add(i); i += 3; continue }
                    data[i + 2] == 0x00.toByte() &&
                            i + 3 < data.size &&
                            data[i + 3] == 0x01.toByte() -> { positions.add(i); i += 4; continue }
                }
            }
            i++
        }
        return positions
    }
    fun extractNals(data: ByteArray): List<Pair<Int, ByteArray>> {
        val starts = findStartCodes(data)
        return starts.mapIndexed { idx, pos ->
            val end = if (idx + 1 < starts.size) starts[idx + 1] else data.size
            nalType(data, pos) to data.copyOfRange(pos, end)
        }
    }
    fun nalType(data: ByteArray, scPos: Int): Int {
        val headerByte = if (data[scPos + 2] == 0x01.toByte()) scPos + 3 else scPos + 4
        return data[headerByte].toInt() and 0x1F
    }


    private fun pid(p: ByteArray)    = ((p[1].toInt() and 0x1F) shl 8) or (p[2].toInt() and 0xFF)
    private fun u16(p: ByteArray, i: Int) = ((p[i].toInt() and 0xFF) shl 8) or (p[i+1].toInt() and 0xFF)
    private fun readTs(p: ByteArray, i: Int): Long =
        ((p[i].toLong()   and 0x0E) shl 29) or
                ((p[i+1].toLong() and 0xFF) shl 22) or
                ((p[i+2].toLong() and 0xFE) shl 14) or
                ((p[i+3].toLong() and 0xFF) shl  7) or
                ((p[i+4].toLong() and 0xFE) shr  1)
}