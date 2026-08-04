package org.ranjan.remuxer

import java.io.File


fun splitConcatenatedTs(
    input: File,
    outDir: File,
    segmentsCont: Int = Int.MAX_VALUE
) {
    outDir.mkdirs()
    val data = input.readBytes()

    // Find TS sync alignment
    var start = -1
    for (offset in 0 until 188) {
        var hits = 0
        var i = offset
        while (i + 188 <= data.size && hits < 5) {
            if (data[i] == 0x47.toByte()) {
                hits++
                i += 188
            } else {
                break
            }
        }
        if (hits >= 5) {
            start = offset
            break
        }
    }

    require(start >= 0) { "No TS sync found" }

    var segIndex = 0
    var out = outDir.resolve("seg_$segIndex.ts").outputStream()

    var i = start
    while (i + 188 <= data.size) {
        if (data[i] != 0x47.toByte()) {
            i++
            continue
        }

        val pid = ((data[i + 1].toInt() and 0x1F) shl 8) or
                (data[i + 2].toInt() and 0xFF)

        // PID 0 = PAT → start of a new segment
        if (pid == 0 && i != start) {
            out.close()
            segIndex++

            if (segIndex >= segmentsCont) {
                return
            }

            out = outDir.resolve("seg_$segIndex.ts").outputStream()
            println("Created seg_$segIndex.ts")
        }

        out.write(data, i, 188)
        i += 188
    }

    out.close()
}


fun main() {
    splitConcatenatedTs(
        File("episode1.mp4"),
        File("segments"),
        15
    )


}
