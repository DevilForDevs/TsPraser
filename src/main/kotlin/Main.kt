
import parser.TsParser
import java.io.File
import java.io.RandomAccessFile




fun main() {

    val file = File("episode1.mp4")

    RandomAccessFile(file, "r").use { raf ->

        val parser =
            TsParser(raf, 0L)

        parser.parse()

        val videoStream =
            parser.pmts
                .flatMap { it.streams }
                .find { it.codec == "H.264" }

        if (videoStream == null) {
            println("H.264 video stream not found")
            return
        }

        repeat(10000) { index ->

            val samp =
                parser.getNextPes(videoStream.pid)

            if (samp == null) {
                println("No more samples")
                return@repeat
            }

            if (!samp.isKeyFrame()) {
                return@repeat
            }

            // -----------------------------
            // Write RAW H.264
            // -----------------------------

            val dir= File("frames")
            dir.mkdir()
            val h264File =
                File("${dir.name}/keyframe$index.h264")

            h264File.writeBytes(
                samp.completeSampleData.toByteArray()
            )

            // -----------------------------
            // FFmpeg output PNG
            // -----------------------------

            val imageFile =
                File("${dir.name}/keyframe$index.png")

            val process =
                ProcessBuilder(
                    "ffmpeg",
                    "-y",

                    "-f", "h264",

                    "-i",
                    h264File.absolutePath,

                    "-frames:v",
                    "1",

                    imageFile.absolutePath
                )
                    .redirectErrorStream(true)
                    .start()

            val output =
                process.inputStream
                    .bufferedReader()
                    .readText()

            val exitCode =
                process.waitFor()

            if (exitCode == 0) {

                h264File.delete()
                println(
                    "Created ${imageFile.name} " +
                            "(${imageFile.length()} bytes)"
                )

            } else {

                println(
                    "FFmpeg failed for keyframe $index"
                )

                println(output)
            }
        }
    }
}

