package org.ranjan.remuxer

import java.io.File

const val TS_PACKET_SIZE = 188
const val SYNC_BYTE = 0x47.toByte()

const val NAL_SPS = 7
const val NAL_PPS = 8
const val NAL_IDR = 5  // keyframe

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

fun nalType(data: ByteArray, scPos: Int): Int {
    val headerByte = if (data[scPos + 2] == 0x01.toByte()) scPos + 3 else scPos + 4
    return data[headerByte].toInt() and 0x1F
}

fun extractNals(data: ByteArray): List<Pair<Int, ByteArray>> {
    val starts = findStartCodes(data)
    return starts.mapIndexed { idx, pos ->
        val end = if (idx + 1 < starts.size) starts[idx + 1] else data.size
        nalType(data, pos) to data.copyOfRange(pos, end)
    }
}

fun main() {
    val tsFile = File("episode1.mp4")
    val bytes  = tsFile.readBytes()

    val videoPid   = 256
    val samplesDir = File("samples").also { it.mkdirs() }

    var offset        = 0
    var currentSample = mutableListOf<Byte>()
    var sampleIndex   = 0
    var started       = false

    var cachedSps: ByteArray? = null
    var cachedPps: ByteArray? = null

    while (offset + TS_PACKET_SIZE <= bytes.size && sampleIndex < 20) {

        if (bytes[offset] != SYNC_BYTE) {
            println("Invalid sync at $offset"); return
        }

        val pid =
            ((bytes[offset + 1].toInt() and 0x1F) shl 8) or
                    (bytes[offset + 2].toInt() and 0xFF)

        if (pid != videoPid) { offset += TS_PACKET_SIZE; continue }

        val payloadUnitStart  = (bytes[offset + 1].toInt() and 0x40) != 0
        val adaptationControl = (bytes[offset + 3].toInt() shr 4) and 0x03

        var payloadOffset = offset + 4

        if (adaptationControl == 2 || adaptationControl == 3) {
            val adaptLen = bytes[payloadOffset].toInt() and 0xFF
            payloadOffset += 1 + adaptLen
        }

        if (adaptationControl == 0 || adaptationControl == 2) {
            offset += TS_PACKET_SIZE; continue
        }

        if (payloadUnitStart) {

            if (started && currentSample.isNotEmpty()) {
                val sampleBytes = currentSample.toByteArray()
                val nals = extractNals(sampleBytes)

                // Always update parameter set cache regardless of frame type
                for ((type, nalBytes) in nals) {
                    when (type) {
                        NAL_SPS -> cachedSps = nalBytes
                        NAL_PPS -> cachedPps = nalBytes
                    }
                }

                // Only process IDR (keyframe) samples
                if (nals.any { it.first == NAL_IDR }) {

                    val hasSps = nals.any { it.first == NAL_SPS }
                    val hasPps = nals.any { it.first == NAL_PPS }

                    val payload = when {
                        (!hasSps || !hasPps) && cachedSps != null && cachedPps != null ->
                            cachedSps!! + cachedPps!! + sampleBytes
                        else -> sampleBytes
                    }

                    val sampleFile = File(samplesDir, "sample_$sampleIndex.h264")
                    val frameFile  = File(samplesDir, "frame_$sampleIndex.png")

                    sampleFile.writeBytes(payload)
                    println("Saved keyframe sample_$sampleIndex (${payload.size} bytes)")

                    ProcessBuilder(
                        "ffmpeg", "-y",
                        "-probesize", "10M",
                        "-analyzeduration", "10M",
                        "-i", sampleFile.absolutePath,
                        "-frames:v", "1",
                        frameFile.absolutePath
                    )
                        .inheritIO()
                        .start()
                        .waitFor()

                    sampleIndex++
                    if (sampleIndex >= 20) break

                } else {
                    println("  Skipped non-IDR sample (${sampleBytes.size} bytes)")
                }

                currentSample = mutableListOf()
            }

            started = true

            if (
                bytes[payloadOffset]     == 0x00.toByte() &&
                bytes[payloadOffset + 1] == 0x00.toByte() &&
                bytes[payloadOffset + 2] == 0x01.toByte()
            ) {
                val pesHeaderLength = bytes[payloadOffset + 8].toInt() and 0xFF
                payloadOffset += 9 + pesHeaderLength
            }
        }

        if (started) {
            for (i in payloadOffset until offset + TS_PACKET_SIZE) {
                currentSample.add(bytes[i])
            }
        }

        offset += TS_PACKET_SIZE
    }

    println("Done — extracted $sampleIndex keyframes")
}