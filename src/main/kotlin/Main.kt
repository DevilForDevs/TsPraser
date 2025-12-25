package org.ranjan.remuxer

import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer

private const val TS_PACKET_SIZE = 188
private const val SYNC_BYTE = 0x47

fun main() {
    val tsFile = File("segments/seg_1.ts")
    parseTs(tsFile)
}

fun parseTs(file: File) {
    FileInputStream(file).use { fis ->
        val packet = ByteArray(TS_PACKET_SIZE)

        var pmtPid = -1
        val streamPids = mutableMapOf<Int, Int>() // pid -> streamType

        while (fis.read(packet) == TS_PACKET_SIZE) {

            if (packet[0].toInt() and 0xFF != SYNC_BYTE) {
                println("❌ Sync byte error")
                return
            }

            val payloadStart = (packet[1].toInt() and 0x40) != 0
            val pid = ((packet[1].toInt() and 0x1F) shl 8) or
                    (packet[2].toInt() and 0xFF)

            val adaptation = (packet[3].toInt() shr 4) and 0x03
            var offset = 4

            // Skip adaptation field
            if (adaptation == 2 || adaptation == 3) {
                val adapLen = packet[offset].toInt() and 0xFF
                offset += adapLen + 1
            }

            if (offset >= TS_PACKET_SIZE) continue

            // PAT
            if (pid == 0x0000 && payloadStart) {
                pmtPid = parsePAT(packet, offset)
                println("✅ PMT PID found: $pmtPid")
            }

            // PMT
            if (pid == pmtPid && payloadStart) {
                parsePMT(packet, offset, streamPids)
            }
        }

        println("\n🎯 Streams found:")
        streamPids.forEach { (pid, type) ->
            println("PID=$pid  StreamType=0x${type.toString(16)}")
        }
    }
}

/* ---------------- PAT ---------------- */

fun parsePAT(packet: ByteArray, offset0: Int): Int {
    var offset = offset0
    val pointerField = packet[offset].toInt() and 0xFF
    offset += pointerField + 1

    val sectionLen =
        ((packet[offset + 1].toInt() and 0x0F) shl 8) or
                (packet[offset + 2].toInt() and 0xFF)

    var i = offset + 8
    val end = offset + 3 + sectionLen - 4

    while (i < end) {
        val programNumber =
            ((packet[i].toInt() and 0xFF) shl 8) or
                    (packet[i + 1].toInt() and 0xFF)

        val pid =
            ((packet[i + 2].toInt() and 0x1F) shl 8) or
                    (packet[i + 3].toInt() and 0xFF)

        if (programNumber != 0) {
            return pid
        }
        i += 4
    }
    return -1
}

/* ---------------- PMT ---------------- */

fun parsePMT(
    packet: ByteArray,
    offset0: Int,
    streams: MutableMap<Int, Int>
) {
    var offset = offset0
    val pointerField = packet[offset].toInt() and 0xFF
    offset += pointerField + 1

    val sectionLen =
        ((packet[offset + 1].toInt() and 0x0F) shl 8) or
                (packet[offset + 2].toInt() and 0xFF)

    val programInfoLen =
        ((packet[offset + 10].toInt() and 0x0F) shl 8) or
                (packet[offset + 11].toInt() and 0xFF)

    var i = offset + 12 + programInfoLen
    val end = offset + 3 + sectionLen - 4

    while (i < end) {
        val streamType = packet[i].toInt() and 0xFF
        val pid =
            ((packet[i + 1].toInt() and 0x1F) shl 8) or
                    (packet[i + 2].toInt() and 0xFF)

        val esInfoLen =
            ((packet[i + 3].toInt() and 0x0F) shl 8) or
                    (packet[i + 4].toInt() and 0xFF)

        streams[pid] = streamType
        i += 5 + esInfoLen
    }
}
