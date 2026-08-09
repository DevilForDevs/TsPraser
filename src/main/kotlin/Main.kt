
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

        repeat(10) { index ->

            println()
            println("========== PES ${index + 1} ==========")

            val samp =
                parser.getNextPes(videoStream.pid)

            if (samp == null) {
                println("No PES found")
                return@repeat
            }

            samp.printDetails()

            // -----------------------------------------
            // Write this PES's H.264 payload
            // -----------------------------------------

            val h264File =
                File("video$index.h264")

            h264File.outputStream().use { output ->

                samp.completeSampleData.writeTo(output)
            }

            println(
                "H.264 file: ${h264File.absolutePath}"
            )

            println(
                "H.264 size: ${h264File.length()} bytes"
            )

            // -----------------------------------------
            // Extract image using FFmpeg
            // -----------------------------------------

            val imageFile =
                File("frame$index.png")

            val process =
                ProcessBuilder(
                    "ffmpeg",
                    "-y",
                    "-f", "h264",
                    "-i", h264File.absolutePath,
                    "-frames:v", "1",
                    imageFile.absolutePath
                )
                    .redirectErrorStream(true)
                    .start()

            val ffmpegOutput =
                process.inputStream
                    .bufferedReader()
                    .readText()

            val exitCode =
                process.waitFor()

            if (exitCode == 0) {

                println(
                    "Frame extracted: ${imageFile.absolutePath}"
                )

            } else {

                println(
                    "FFmpeg failed for PES ${index + 1}"
                )
                h264File.delete()

                println(ffmpegOutput)
            }
        }
    }
}

