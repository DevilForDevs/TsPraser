
import parser.TsParser
import java.io.File
import java.io.RandomAccessFile




fun main() {

    val file = File("episode1.mp4")
    val raf= RandomAccessFile(file,"r")

    val parser =
        TsParser(raf, 0L)

    parser.parse()
    parser.runSamplesScan()
    for (stream in parser.pmts[0].streams) {

        println(
            "PID=${stream.pid} " +
                    "codec=${stream.codec} " +
                    "samples=${stream.totalSampleCount} " +
                    "sttsEntries=${stream.stts.size}"
        )

    }

    /*val videoStream =
        parser.pmts
            .flatMap { it.streams }
            .find { it.codec == "H.264" }

    if (videoStream == null) {
        println("H.264 video stream not found")
        return
    }

    repeat(100) { index ->

        val samp = parser.getNextPes(videoStream.pid)
        samp?.printDetails()



    }*/
}

