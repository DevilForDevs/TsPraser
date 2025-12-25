package org.ranjan.remuxer

import java.io.File





fun isConcatenatedTs(file: File): Boolean {
    val data = file.inputStream().readNBytes(1024 * 1024)

    for (offset in 0 until 188) {
        var hits = 0
        var i = offset

        while (i + 188 < data.size && hits < 8) {
            if (data[i] == 0x47.toByte()) {
                hits++
                i += 188
            } else break
        }

        if (hits >= 8) return true
    }
    return false
}

fun main() {
    val file = File("episode1.mp4")
    println(
        if (isConcatenatedTs(file))
            "✔ Concatenated MPEG-TS detected"
        else
            "✘ Not a valid TS"
    )
}
