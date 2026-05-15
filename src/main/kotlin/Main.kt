package org.ranjan.remuxer

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

const val TS_PACKET_SIZE = 188
const val SYNC_BYTE = 0x47.toByte()
const val PAT_PID = 0x0000

fun main() {
    val tsFile = File("episode1.mp4")
    val outputDir = File("playable_segments").apply { mkdirs() }

    println("🔍 Parsing PAT/PMT...")
    val streamInfo = parsePatPmt(tsFile)
    println("✅ Video PID : 0x${streamInfo.videoPid.toString(16).uppercase()}")
    println("✅ Audio PID : 0x${streamInfo.audioPid.toString(16).uppercase()}")
    println("✅ PMT PID   : 0x${streamInfo.pmtPid.toString(16).uppercase()}")

    println("\n✂️  Splitting into minimum playable segments...")
    splitIntoPlayableSegments(tsFile, outputDir, streamInfo)
}

// ─── Data Structures ────────────────────────────────────────────────────────

data class StreamInfo(
    val pmtPid: Int,
    val videoPid: Int,
    val audioPid: Int,
    val patPacket: ByteArray,   // Saved to prepend to every segment
    val pmtPacket: ByteArray    // Saved to prepend to every segment
)

// ─── Step 1: Parse PAT → PMT → PIDs ─────────────────────────────────────────

fun parsePatPmt(file: File): StreamInfo {
    val buffer = ByteArray(TS_PACKET_SIZE)
    var pmtPid = -1
    var videoPid = -1
    var audioPid = -1
    var patPacket = ByteArray(0)
    var pmtPacket = ByteArray(0)

    FileInputStream(file).use { fis ->
        while (true) {
            val read = fis.read(buffer)
            if (read < TS_PACKET_SIZE) break

            val packet = buffer.copyOf()
            if (packet[0] != SYNC_BYTE) continue

            val pid = parsePid(packet)

            // ── PAT (PID 0) ──────────────────────────────────────────────────
            if (pid == PAT_PID && pmtPid == -1) {
                patPacket = packet.copyOf()
                val pointerField = packet[5].toInt() and 0xFF
                val base = 6 + pointerField          // Start of PAT table
                // Each entry: program_number(2) + PMT_PID(2)
                var i = base + 8                     // Skip table header (8 bytes)
                while (i + 3 < packet.size) {
                    val programNum = ((packet[i].toInt() and 0xFF) shl 8) or
                            (packet[i + 1].toInt() and 0xFF)
                    val pPid = ((packet[i + 2].toInt() and 0x1F) shl 8) or
                            (packet[i + 3].toInt() and 0xFF)
                    if (programNum != 0) { pmtPid = pPid; break }
                    i += 4
                }
            }

            // ── PMT ──────────────────────────────────────────────────────────
            if (pid == pmtPid && videoPid == -1) {
                pmtPacket = packet.copyOf()
                val pointerField = packet[5].toInt() and 0xFF
                val base = 6 + pointerField
                val programInfoLength = ((packet[base + 10].toInt() and 0x0F) shl 8) or
                        (packet[base + 11].toInt() and 0xFF)
                var i = base + 12 + programInfoLength   // Start of stream entries

                while (i + 4 < 188) {
                    val streamType = packet[i].toInt() and 0xFF
                    val streamPid = ((packet[i + 1].toInt() and 0x1F) shl 8) or
                            (packet[i + 2].toInt() and 0xFF)
                    val esInfoLen  = ((packet[i + 3].toInt() and 0x0F) shl 8) or
                            (packet[i + 4].toInt() and 0xFF)

                    when (streamType) {
                        0x1B, 0x24 -> videoPid = streamPid  // H.264, H.265
                        0x03, 0x04,
                        0x0F, 0x11 -> if (audioPid == -1) audioPid = streamPid // MP3/AAC/AC3
                    }
                    i += 5 + esInfoLen
                }
            }

            if (pmtPid != -1 && videoPid != -1 && audioPid != -1) break
        }
    }

    return StreamInfo(pmtPid, videoPid, audioPid, patPacket, pmtPacket)
}

// ─── Step 2: Split on Keyframes ──────────────────────────────────────────────

fun splitIntoPlayableSegments(
    file: File,
    outputDir: File,
    info: StreamInfo
) {
    val buffer = ByteArray(TS_PACKET_SIZE)
    var segmentIndex = 0
    var currentSegment = mutableListOf<ByteArray>()
    var segmentCount = 0
    var packetCount = 0

    fun flushSegment() {
        if (currentSegment.isEmpty()) return
        val outFile = File(outputDir, "segment_%04d.ts".format(segmentIndex++))
        FileOutputStream(outFile).use { fos ->
            // Every segment starts with PAT + PMT → makes it independently playable
            fos.write(info.patPacket)
            fos.write(info.pmtPacket)
            currentSegment.forEach { fos.write(it) }
        }
        val totalBytes = info.patPacket.size + info.pmtPacket.size +
                (currentSegment.size * TS_PACKET_SIZE)
        println("  ✅ segment_%04d.ts → ${currentSegment.size} packets " +
                "(%.1f KB)".format(totalBytes / 1024.0))
        currentSegment = mutableListOf()
        segmentCount++
    }

    FileInputStream(file).use { fis ->
        while (true) {
            val read = fis.read(buffer)
            if (read < TS_PACKET_SIZE) break

            val packet = buffer.copyOf()
            if (packet[0] != SYNC_BYTE) continue
            packetCount++

            val pid = parsePid(packet)

            // Skip PAT/PMT from source — we prepend fresh ones per segment
            if (pid == PAT_PID || pid == info.pmtPid) continue

            // ── Check for keyframe on video PID ──────────────────────────────
            if (pid == info.videoPid && isKeyframe(packet)) {
                flushSegment()           // Save previous segment
            }

            currentSegment.add(packet)
        }
    }

    flushSegment() // Save final segment

    println("\n📊 Results:")
    println("   Total TS packets : $packetCount")
    println("   Segments created : $segmentCount")
    println("   Avg packets/seg  : ${if (segmentCount > 0) packetCount / segmentCount else 0}")
}

// ─── Helpers ─────────────────────────────────────────────────────────────────

fun parsePid(packet: ByteArray): Int =
    ((packet[1].toInt() and 0x1F) shl 8) or (packet[2].toInt() and 0xFF)

fun isKeyframe(packet: ByteArray): Boolean {
    val adaptationFieldControl = (packet[3].toInt() shr 4) and 0x03

    // ── Method 1: random_access_indicator in adaptation field ─────────────
    if (adaptationFieldControl == 0x02 || adaptationFieldControl == 0x03) {
        val adaptationFieldLength = packet[4].toInt() and 0xFF
        if (adaptationFieldLength > 0) {
            val randomAccessIndicator = (packet[5].toInt() shr 6) and 0x01
            if (randomAccessIndicator == 1) return true
        }
    }

    // ── Method 2: PES header + IDR NAL unit start code ───────────────────
    val payloadStart = (packet[1].toInt() and 0x40) != 0   // payload_unit_start_indicator
    if (!payloadStart) return false

    val payloadOffset = when (adaptationFieldControl) {
        0x03 -> 5 + (packet[4].toInt() and 0xFF)  // Adaptation + payload
        else -> 4                                   // Payload only
    }

    if (payloadOffset + 9 >= packet.size) return false

    // PES start code: 0x000001
    val isPes = packet[payloadOffset] == 0x00.toByte() &&
            packet[payloadOffset + 1] == 0x00.toByte() &&
            packet[payloadOffset + 2] == 0x01.toByte()

    if (!isPes) return false

    // Scan for H.264 IDR NAL (0x00 0x00 0x01 0x65)
    for (i in payloadOffset until packet.size - 4) {
        if (packet[i]     == 0x00.toByte() &&
            packet[i + 1] == 0x00.toByte() &&
            packet[i + 2] == 0x01.toByte() &&
            (packet[i + 3].toInt() and 0x1F) == 5) {  // NAL type 5 = IDR
            return true
        }
    }
    return false
}

