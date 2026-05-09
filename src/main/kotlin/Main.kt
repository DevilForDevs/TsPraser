package org.ranjan.remuxer

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.BufferedOutputStream

private const val TS_PACKET_SIZE = 188
private const val SYNC_BYTE = 0x47

// Stream type human-readable labels
private val STREAM_TYPE_NAMES = mapOf(
    0x01 to "MPEG1-Video",
    0x02 to "MPEG2-Video",
    0x03 to "MPEG1-Audio",
    0x04 to "MPEG2-Audio",
    0x0F to "AAC-Audio",
    0x11 to "AAC-LATM",
    0x1B to "H264-Video",
    0x24 to "H265-Video",
    0x81 to "AC3-Audio",
    0x82 to "DTS-Audio",
    0x86 to "SCTE35-Data",
    0x100 to "PCR-only"
)

fun main() {
    val tsFile = File("episode1.m2ts")
    parseTs(tsFile)
}

fun parseTs(file: File) {
    // ── Pass 1: discover PAT → PMT → stream PIDs ──────────────────────────
    val streamPids = mutableMapOf<Int, Int>()   // pid → streamType
    var pmtPid = -1

    FileInputStream(file).use { fis ->
        val packet = ByteArray(TS_PACKET_SIZE)
        var pmtParsed = false

        while (!pmtParsed && fis.read(packet) == TS_PACKET_SIZE) {
            if (packet[0].toInt() and 0xFF != SYNC_BYTE) {
                println("❌ Sync byte error on pass 1"); return
            }

            val payloadStart = (packet[1].toInt() and 0x40) != 0
            val pid = ((packet[1].toInt() and 0x1F) shl 8) or
                    (packet[2].toInt() and 0xFF)

            val adaptation = (packet[3].toInt() shr 4) and 0x03
            var offset = 4
            if (adaptation == 2 || adaptation == 3) {
                val adapLen = packet[offset].toInt() and 0xFF
                offset += adapLen + 1
            }
            if (offset >= TS_PACKET_SIZE) continue

            if (pid == 0x0000 && payloadStart && pmtPid == -1) {
                pmtPid = parsePAT(packet, offset)
                println("✅ Found PMT PID from PAT: $pmtPid")
            }

            if (pid == pmtPid && payloadStart) {
                parsePMT(packet, offset, streamPids)
                pmtParsed = true
                println("✅ PMT parsed — ${streamPids.size} elementary streams")
            }
        }
    }

    if (streamPids.isEmpty()) {
        println("❌ No streams found — aborting."); return
    }

    println("\n🎯 Streams discovered:")
    streamPids.forEach { (pid, type) ->
        val name = STREAM_TYPE_NAMES[type] ?: "Unknown"
        println("  PID=0x${pid.toString(16).uppercase().padStart(4,'0')}  " +
                "Type=0x${type.toString(16).padStart(2,'0')}  ($name)")
    }

    // ── Create segments/ folder ───────────────────────────────────────────
    val segDir = File("segments").also { it.mkdirs() }

    // Open one output file per PID (+ one for PAT/PMT to keep the container valid)
    val writers = mutableMapOf<Int, BufferedOutputStream>()

    fun writerFor(pid: Int, type: Int): BufferedOutputStream {
        return writers.getOrPut(pid) {
            val typeName = (STREAM_TYPE_NAMES[type] ?: "type0x${type.toString(16)}")
                .replace("/", "-")
            val fileName = "pid_${pid.toString(16).padStart(4,'0')}_${typeName}.ts"
            println("📂 Creating segment file: segments/$fileName")
            BufferedOutputStream(FileOutputStream(File(segDir, fileName)), 256 * TS_PACKET_SIZE)
        }
    }

    // Also capture PAT (PID 0) and PMT so each segment is a self-contained TS
    val patPmtPids = setOf(0x0000, pmtPid)

    // ── Pass 2: write packets to per-stream files ─────────────────────────
    var totalPackets = 0L
    val packetCounts = mutableMapOf<Int, Long>()

    FileInputStream(file).use { fis ->
        val packet = ByteArray(TS_PACKET_SIZE)

        while (fis.read(packet) == TS_PACKET_SIZE) {
            if (packet[0].toInt() and 0xFF != SYNC_BYTE) {
                println("❌ Sync byte error on pass 2"); break
            }

            val pid = ((packet[1].toInt() and 0x1F) shl 8) or
                    (packet[2].toInt() and 0xFF)

            totalPackets++

            when {
                // PAT and PMT → copy to every stream file so each is valid
                pid in patPmtPids -> {
                    streamPids.forEach { (sPid, sType) ->
                        writerFor(sPid, sType).write(packet)
                    }
                }

                // Elementary stream packet → write only to its own file
                pid in streamPids -> {
                    val type = streamPids[pid]!!
                    writerFor(pid, type).write(packet)
                    packetCounts[pid] = (packetCounts[pid] ?: 0L) + 1
                }

                // Everything else (NIT, SDT, EIT, NULL, etc.) → skip
            }
        }
    }

    // ── Flush & close all writers ─────────────────────────────────────────
    writers.forEach { (_, bos) -> bos.flush(); bos.close() }

    // ── Summary ───────────────────────────────────────────────────────────
    println("\n✅ Extraction complete — $totalPackets total TS packets processed")
    println("📁 Output directory: ${segDir.absolutePath}")
    println("\nPer-stream packet counts:")
    packetCounts.forEach { (pid, count) ->
        val type  = streamPids[pid]!!
        val label = STREAM_TYPE_NAMES[type] ?: "Unknown"
        val size  = count * TS_PACKET_SIZE
        println("  PID=0x${pid.toString(16).padStart(4,'0')}  " +
                "[$label]  $count pkts  (~${size / 1024} KB)")
    }
}

/* ─────────────────────────── PAT ─────────────────────────── */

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
            ((packet[i].toInt() and 0xFF) shl 8) or (packet[i + 1].toInt() and 0xFF)
        val pid =
            ((packet[i + 2].toInt() and 0x1F) shl 8) or (packet[i + 3].toInt() and 0xFF)

        if (programNumber != 0) return pid
        i += 4
    }
    return -1
}

/* ─────────────────────────── PMT ─────────────────────────── */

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
            ((packet[i + 1].toInt() and 0x1F) shl 8) or (packet[i + 2].toInt() and 0xFF)
        val esInfoLen =
            ((packet[i + 3].toInt() and 0x0F) shl 8) or (packet[i + 4].toInt() and 0xFF)

        streams[pid] = streamType
        i += 5 + esInfoLen
    }
}