package org.ranjan.remuxer

import java.io.File
import java.io.RandomAccessFile




fun main() {
    val file = File("episode1.mp4")
    val raf = RandomAccessFile(file, "r")

    var start = -1L

    for (offset in 0 until 188) {
        raf.seek(offset.toLong())

        var ok = true
        repeat(5) {
            if (raf.readUnsignedByte() != 0x47) {
                ok = false
                return@repeat
            }
            raf.seek(raf.filePointer + 187)
        }

        if (ok) {
            start = offset.toLong()
            break
        }
    }

    require(start >= 0) { "Not a TS file" }

    println("TS starts at $start")


}

/* git update-ref refs/heads/master 0a4fb39b2b0068dfbe77514d0947f3a9cccdd494*/