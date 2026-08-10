package parser

import models.PAT
import models.PESPacket
import models.PMT
import java.io.RandomAccessFile

class TsParser(
    val reader: RandomAccessFile,
    val startOffset: Long
) {

    var whereTsPacketsBegins = -1L
        private set
    var pat: PAT?=null
    var pmts=mutableListOf<PMT>()


    fun parse() {

        validateFile()
        pat= PAT.getPacket(reader,whereTsPacketsBegins)
        if (pat!=null){
            pmts= PMT.getPackets(pat!!.pmtPids ,reader,whereTsPacketsBegins)
        }

    }

    fun getNextPes(requiredPid: Int): PESPacket? {
        val pmt=pmts[0].streams
        for(stream in pmt){
            if (stream.pid==requiredPid){
                return stream.getNextSample(reader)
            }
        }
        return null

    }



    fun validateFile() {

        for (offset in 0 until 188) {

            val candidateOffset =
                startOffset + offset

            var valid = true

            repeat(5) { packetIndex ->

                val packetOffset =
                    candidateOffset + packetIndex * 188L

                if (packetOffset + 188 > reader.length()) {
                    valid = false
                    return@repeat
                }

                reader.seek(packetOffset)

                val header =
                    readTsPacketHeader(reader)

                if (header == null) {
                    valid = false
                    return@repeat
                }
            }

            if (valid) {

                whereTsPacketsBegins =
                    candidateOffset

                println(
                    "TS packets begin at offset " +
                            whereTsPacketsBegins
                )

                return
            }
        }

        throw IllegalArgumentException(
            "Could not find valid MPEG-TS packet alignment"
        )
    }

    fun runSamplesScan(){
        reader.seek(whereTsPacketsBegins)
        val streamsByPid =
            pmts
                .flatMap { it.streams }
                .associateBy { it.pid }
        while (reader.filePointer + 188 <= reader.length()) {

            val packetOffset = reader.filePointer

            val header = readTsPacketHeader(reader)
                ?: run {
                    reader.seek(packetOffset + 188)
                    continue
                }

            val stream = streamsByPid[header.pid]

            stream?.processTsPacket(reader, header)
            reader.seek(packetOffset + 188)
        }
    }
}