package models.pmt

import models.AdtsFrame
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

        if (header.payloadUnitStartIndicator) {

            currentPes?.let {
                collectInfo(it)
            }

            val pes =
                PESPacket.getPacket(reader, header)
                    ?: return

            // Add payload from the first TS packet
            if (pes.payloadSize > 0) {

                reader.seek(pes.payloadOffset)

                val data = ByteArray(pes.payloadSize)

                reader.readFully(data)

                pes.completeSampleData.write(data)
            }

            currentPes = pes

            return
        }

        // Continuation TS packet
        val pes = currentPes ?: return

        val payloadOffset =
            header.payloadOffset ?: return

        reader.seek(payloadOffset)

        val data = ByteArray(header.payloadSize)

        reader.readFully(data)

        pes.completeSampleData.write(data)
    }

    fun collectInfo(pesPacket: PESPacket) {
        val isAudio=isAudioStream(streamType)
        val isVideo=isVideoStream(streamType)
        if (isAudio) {
            collectAacSamples(pesPacket)
        } else if (isVideo) {
            collectVideoSample(pesPacket)
        }
    }

    private fun collectVideoSample(pesPacket: PESPacket) {

        totalSampleCount++

        val dts = pesPacket.dts ?: return

        if (previousSampleTimestamp == null) {
            previousSampleTimestamp = dts
            return
        }

        val duration = dts - previousSampleTimestamp!!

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

        previousSampleTimestamp = dts
    }

    private fun collectAacSamples(pesPacket: PESPacket) {

        val data = pesPacket.completeSampleData.toByteArray()

        var offset = 0

        while (offset < data.size) {

            val frame = readAdtsFrame(data, offset)
                ?: run {
                    offset++
                    continue
                }

            totalSampleCount++

            val duration =
                frame.samplesPerFrame * 90_000L / frame.sampleRate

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

            offset += frame.frameLength
        }
    }

    private fun readAdtsFrame(
        data: ByteArray,
        offset: Int
    ): AdtsFrame? {

        if (offset + 7 > data.size) {
            return null
        }

        val b0 = data[offset].toInt() and 0xFF
        val b1 = data[offset + 1].toInt() and 0xFF

        // 12-bit syncword = 0xFFF
        if (b0 != 0xFF || (b1 and 0xF0) != 0xF0) {
            return null
        }

        // layer must be 00
        if ((b1 and 0x06) != 0) {
            return null
        }

        val b2 = data[offset + 2].toInt() and 0xFF
        val b3 = data[offset + 3].toInt() and 0xFF
        val b4 = data[offset + 4].toInt() and 0xFF
        val b5 = data[offset + 5].toInt() and 0xFF

        val samplingFrequencyIndex =
            (b2 shr 2) and 0x0F

        val sampleRates = intArrayOf(
            96000,
            88200,
            64000,
            48000,
            44100,
            32000,
            24000,
            22050,
            16000,
            12000,
            11025,
            8000,
            7350
        )

        if (samplingFrequencyIndex >= sampleRates.size) {
            return null
        }

        val sampleRate = sampleRates[samplingFrequencyIndex]

        val frameLength =
            ((b3 and 0x03) shl 11) or
                    (b4 shl 3) or
                    ((b5 shr 5) and 0x07)

        if (frameLength < 7 || offset + frameLength > data.size) {
            return null
        }

        // protection_absent = 0 means CRC exists and header is 9 bytes.
        val protectionAbsent = (b1 and 0x01) != 0

        val headerSize = if (protectionAbsent) 7 else 9

        if (frameLength < headerSize) {
            return null
        }

        val numberOfRawDataBlocks =
            (b5 and 0x03)

        // For normal ADTS AAC, this should be 0.
        // > 0 means multiple raw_data_blocks in one ADTS frame.
        if (numberOfRawDataBlocks != 0) {
            return null
        }

        val samplesPerFrame = 1024

        return AdtsFrame(
            offset = offset,
            frameLength = frameLength,
            sampleRate = sampleRate,
            samplesPerFrame = samplesPerFrame
        )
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