package org.ranjan.remuxer

import java.io.File
import java.io.FileInputStream
import java.io.BufferedOutputStream
import java.io.FileOutputStream

private const val TS_PACKET_SIZE = 188
private const val SYNC_BYTE = 0x47
private const val PACKETS_PER_SEGMENT = 50_000   // ~9 MB per segment, tweak as needed

fun main() {
    val tsFile = File("episode1.m2ts")
    segment(tsFile)
}

fun segment(file: File) {
    val segDir = File("segments").also { it.mkdirs() }

    var latestPat: ByteArray? = null
    var latestPmt: ByteArray? = null
    var pmtPid = -1

    var segIndex = 1
    var packetCountInSeg = 0
    var out: BufferedOutputStream? = null

    fun openNewSegment() {
        out?.flush(); out?.close()
        val name = "segment_${segIndex.toString().padStart(4, '0')}.ts"
        println("📦 Writing: segments/$name")
        out = BufferedOutputStream(FileOutputStream(File(segDir, name)), 256 * TS_PACKET_SIZE)

        // Inject PAT + PMT at the start of every segment so it's self-contained
        latestPat?.let { out!!.write(it) }
        latestPmt?.let { out!!.write(it) }

        segIndex++
        packetCountInSeg = 0
    }

    FileInputStream(file).use { fis ->
        val packet = ByteArray(TS_PACKET_SIZE)

        while (fis.read(packet) == TS_PACKET_SIZE) {
            if (packet[0].toInt() and 0xFF != SYNC_BYTE) {
                println("❌ Sync byte mismatch — skipping packet"); continue
            }

            val pid = ((packet[1].toInt() and 0x1F) shl 8) or
                    (packet[2].toInt() and 0xFF)
            val payloadStart = (packet[1].toInt() and 0x40) != 0

            // Cache latest PAT
            if (pid == 0x0000 && payloadStart) {
                latestPat = packet.copyOf()
                if (pmtPid == -1) pmtPid = sniffPmtPid(packet)
            }

            // Cache latest PMT
            if (pid == pmtPid && payloadStart) {
                latestPmt = packet.copyOf()
            }

            // Open the first segment once we have PAT + PMT
            if (out == null && latestPat != null && latestPmt != null) {
                openNewSegment()
            }

            out?.write(packet)
            packetCountInSeg++

            // Roll over to next segment
            if (packetCountInSeg >= PACKETS_PER_SEGMENT) {
                openNewSegment()
            }
        }
    }

    out?.flush(); out?.close()
    println("\n✅ Done — ${segIndex - 1} segments written to: ${segDir.absolutePath}")
}

/** Minimal PAT parse — just enough to extract the PMT PID. */
private fun sniffPmtPid(packet: ByteArray): Int {
    val adaptation = (packet[3].toInt() shr 4) and 0x03
    var offset = 4
    if (adaptation == 2 || adaptation == 3) offset += (packet[offset].toInt() and 0xFF) + 1
    if (offset >= TS_PACKET_SIZE) return -1

    val pointer = packet[offset].toInt() and 0xFF
    offset += pointer + 1

    val sectionLen = ((packet[offset + 1].toInt() and 0x0F) shl 8) or
            (packet[offset + 2].toInt() and 0xFF)

    var i = offset + 8
    val end = offset + 3 + sectionLen - 4
    while (i < end) {
        val programNum = ((packet[i].toInt() and 0xFF) shl 8) or (packet[i + 1].toInt() and 0xFF)
        val pid = ((packet[i + 2].toInt() and 0x1F) shl 8) or (packet[i + 3].toInt() and 0xFF)
        if (programNum != 0) return pid
        i += 4
    }
    return -1
}