package models.pmt

import models.PESPacket
import models.SttsEntry
import models.TSPacketHeader
import parser.readTsPacketHeader
import java.io.RandomAccessFile

class PMTStream(
    val pid: Int,                   // elementary stream PID
    val streamType: Int,            // H264, AAC, HEVC...
    val codec: String? = null,
){
    private var lastRetrivedSampleOffset=0L
    private var currentPes: PESPacket? = null
    var totalSampleCount=0
    val stts = mutableListOf<SttsEntry>()
    private var previousSampleTimestamp: Long? = null
    fun getNextSample(reader: RandomAccessFile): PESPacket?{
        var requiredPes: PESPacket?=null
        reader.seek(lastRetrivedSampleOffset)

        while (reader.filePointer + 188 <= reader.length()) {

            val packetOffset = reader.filePointer

            val header = readTsPacketHeader(reader)
                ?: run {
                    reader.seek(packetOffset + 188)
                    continue
                }

            if (header.pid != pid) {
                reader.seek(packetOffset + 188)
                continue
            }

            // First PES
            if (requiredPes==null) {

                if (!header.payloadUnitStartIndicator) {
                    reader.seek(packetOffset + 188)
                    continue
                }

                val pes = PESPacket.getPacket(reader, header)
                    ?: break
                requiredPes=pes

                reader.seek(pes.payloadOffset)

                val data = ByteArray(pes.payloadSize)
                reader.readFully(data)

                requiredPes.completeSampleData.write(data)


            } else {

                // We are already collecting the first PES.
                // Therefore the next PUSI means the next PES has started.
                if (header.payloadUnitStartIndicator) {
                    break
                }

                // Continuation packet of the current PES
                val payloadOffset = header.payloadOffset
                    ?: run {
                        reader.seek(packetOffset + 188)
                        continue
                    }

                reader.seek(payloadOffset)

                val data = ByteArray(header.payloadSize)
                reader.readFully(data)

                requiredPes.completeSampleData.write(data)
            }

            reader.seek(packetOffset + 188)
            lastRetrivedSampleOffset=reader.filePointer
        }

        return requiredPes

    }

    fun processTsPacket(
        reader: RandomAccessFile,
        header: TSPacketHeader
    ) {

        // New PES
        if (header.payloadUnitStartIndicator) {

            // Previous PES is now complete
            currentPes?.let {
                collectInfo(it)
            }

            currentPes =
                PESPacket.getPacket(reader, header)

            return
        }

        // Continuation packet
        val pes = currentPes ?: return

        val payloadOffset =
            header.payloadOffset ?: return

        reader.seek(payloadOffset)

        val data = ByteArray(header.payloadSize)

        reader.readFully(data)

        pes.completeSampleData.write(data)
    }

    fun collectInfo(pesPacket: PESPacket) {

        totalSampleCount++

        val timestamp = if (isAudioStream(streamType)) {
            pesPacket.pts
        } else {
            pesPacket.dts
        } ?: return

        if (previousSampleTimestamp == null) {
            previousSampleTimestamp = timestamp
            return
        }

        val duration = timestamp - previousSampleTimestamp!!

        if (stts.isNotEmpty() &&
            stts.last().sampleDuration == duration
        ) {
            stts.last().sampleCount++
        } else {
            stts.add(
                SttsEntry(
                    sampleCount = 1,
                    sampleDuration = duration
                )
            )
        }

        previousSampleTimestamp = timestamp
    }

    private fun isAudioStream(streamType: Int): Boolean {

        return when (streamType) {

            0x03, // MPEG-1 Audio
            0x04, // MPEG-2 Audio
            0x0F, // AAC
            0x11, // AAC LATM
            0x81, // AC-3
            0x87  // E-AC-3
                -> true

            else -> false
        }
    }

    private fun isVideoStream(streamType: Int): Boolean {

        return when (streamType) {

            0x01, // MPEG-1 Video
            0x02, // MPEG-2 Video
            0x10, // MPEG-4 Visual
            0x1B, // H.264
            0x24, // H.265
            0x42  // AVS
                -> true

            else -> false
        }
    }


}