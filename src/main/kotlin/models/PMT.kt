package models

import models.pmt.PMTStream
import parser.readTsPacketHeader
import java.io.RandomAccessFile

class PMT(
    private val reader: RandomAccessFile,
    val header: TSPacketHeader
) {

    var programNumber: Int = -1
        private set

    var versionNumber: Int = -1
        private set

    var currentNextIndicator: Boolean = false
        private set

    var sectionNumber: Int = -1
        private set

    var lastSectionNumber: Int = -1
        private set

    var pcrPid: Int = -1
        private set

    val streams = mutableListOf<PMTStream>()

    fun parse() {

        /*
         * The PMT PID comes from PAT, therefore
         * we don't require PID == 0.
         */

        if (!header.payloadUnitStartIndicator) {
            throw IllegalArgumentException(
                "PMT packet must have PUSI = 1"
            )
        }

        /*
         * reader is expected to be positioned at
         * the beginning of the TS payload.
         */

        val pointerField =
            reader.readUnsignedByte()

        val packetEnd =
            header.offset + 188

        if (reader.filePointer + pointerField > packetEnd) {
            throw IllegalArgumentException(
                "Invalid PMT pointer_field: $pointerField"
            )
        }

        reader.skipBytes(pointerField)

        // --------------------------------
        // TABLE ID
        // --------------------------------

        val tableId =
            reader.readUnsignedByte()

        if (tableId != 0x02) {
            throw IllegalArgumentException(
                "Expected PMT table_id 0x02, " +
                        "found 0x${tableId.toString(16)}"
            )
        }

        // --------------------------------
        // SECTION LENGTH
        // --------------------------------

        val sectionLengthHigh =
            reader.readUnsignedByte()

        val sectionLengthLow =
            reader.readUnsignedByte()

        val sectionLength =
            ((sectionLengthHigh and 0x0F) shl 8) or
                    sectionLengthLow

        if (sectionLength < 9) {
            throw IllegalArgumentException(
                "Invalid PMT section length: $sectionLength"
            )
        }

        // --------------------------------
        // PROGRAM NUMBER
        // --------------------------------

        programNumber =
            reader.readUnsignedShort()

        // --------------------------------
        // VERSION + CURRENT/NEXT
        // --------------------------------

        val versionByte =
            reader.readUnsignedByte()

        versionNumber =
            (versionByte shr 1) and 0x1F

        currentNextIndicator =
            (versionByte and 0x01) != 0

        // --------------------------------
        // SECTION NUMBERS
        // --------------------------------

        sectionNumber =
            reader.readUnsignedByte()

        lastSectionNumber =
            reader.readUnsignedByte()

        // --------------------------------
        // PCR PID
        // --------------------------------

        val pcrPidHigh =
            reader.readUnsignedByte()

        val pcrPidLow =
            reader.readUnsignedByte()

        pcrPid =
            ((pcrPidHigh and 0x1F) shl 8) or
                    pcrPidLow

        // --------------------------------
        // PROGRAM INFO LENGTH
        // --------------------------------

        val programInfoLengthHigh =
            reader.readUnsignedByte()

        val programInfoLengthLow =
            reader.readUnsignedByte()

        val programInfoLength =
            ((programInfoLengthHigh and 0x0F) shl 8) or
                    programInfoLengthLow

        /*
         * Skip descriptors belonging to
         * the whole program.
         */

        if (programInfoLength > 0) {
            reader.skipBytes(programInfoLength)
        }

        /*
         * section_length includes:
         *
         * program_number             2
         * version/current_next       1
         * section_number             1
         * last_section_number        1
         * PCR PID                    2
         * program_info_length         2
         *
         * plus:
         *
         * ES entries
         * CRC32                       4
         *
         * We have already consumed 9 bytes
         * after section_length.
         */

        var remaining =
            sectionLength -
                    9 -
                    programInfoLength -
                    4

        if (remaining < 0) {
            throw IllegalArgumentException(
                "Invalid PMT section: " +
                        "sectionLength=$sectionLength " +
                        "programInfoLength=$programInfoLength"
            )
        }

        // --------------------------------
        // ELEMENTARY STREAMS
        // --------------------------------

        while (remaining >= 5) {

            val streamType =
                reader.readUnsignedByte()

            val streamPidHigh =
                reader.readUnsignedByte()

            val streamPidLow =
                reader.readUnsignedByte()

            val streamPid =
                ((streamPidHigh and 0x1F) shl 8) or
                        streamPidLow

            val esInfoLengthHigh =
                reader.readUnsignedByte()

            val esInfoLengthLow =
                reader.readUnsignedByte()

            val esInfoLength =
                ((esInfoLengthHigh and 0x0F) shl 8) or
                        esInfoLengthLow

            if (remaining < 5 + esInfoLength) {
                throw IllegalArgumentException(
                    "Invalid ES info length: " +
                            "streamPid=$streamPid " +
                            "esInfoLength=$esInfoLength"
                )
            }

            /*
             * Descriptor data.
             *
             * We are not decoding it yet.
             */
            if (esInfoLength > 0) {
                reader.skipBytes(esInfoLength)
            }


            streams.add(
                PMTStream(
                    pid = streamPid,
                    streamType = streamType,
                    codec = getCodec(streamType)
                )
            )

            remaining -= 5 + esInfoLength
        }

        /*
         * 'remaining' should now be zero.
         *
         * If it isn't, the PMT structure was not
         * interpreted correctly.
         */
        if (remaining != 0) {
            throw IllegalArgumentException(
                "Invalid PMT ES loop: remaining=$remaining"
            )
        }

        // --------------------------------
        // CRC32
        // --------------------------------

        reader.readInt()
    }

    fun printDetails() {

        println(
            "PMT: " +
                    "PID=${header.pid} " +
                    "programNumber=$programNumber " +
                    "version=$versionNumber " +
                    "section=$sectionNumber/$lastSectionNumber " +
                    "PCR_PID=$pcrPid"
        )

        for (stream in streams) {

            println(
                "  Stream: " +
                        "PID=${stream.pid} " +
                        "type=${stream.streamType} " +
                        "codec=${stream.codec}"
            )
        }
    }

    companion object {

        fun getPackets(
            pmtPids: MutableList<Int>,
            reader: RandomAccessFile,
            wherePacketBegins: Long
        ): MutableList<PMT> {

            val pmts = mutableListOf<PMT>()

            for (pmtPid in pmtPids) {

                reader.seek(wherePacketBegins)

                while (reader.filePointer + 188 <= reader.length()) {

                    val packetOffset =
                        reader.filePointer

                    val header =
                        readTsPacketHeader(reader)

                    if (header == null) {
                        reader.seek(packetOffset + 188)
                        continue
                    }

                    if (header.pid == pmtPid) {

                        try {

                            val pmt =
                                PMT(reader, header)

                            pmt.parse()

                            pmts.add(pmt)

                            /*
                             * We found the PMT for this PID.
                             *
                             * Don't keep scanning the entire
                             * file for the same PMT.
                             */
                            break

                        } catch (e: Exception) {

                            println(
                                "Failed to parse PMT " +
                                        "PID=$pmtPid " +
                                        "at offset=$packetOffset"
                            )

                            e.printStackTrace()
                        }
                    }

                    reader.seek(
                        packetOffset + 188
                    )
                }
            }

            return pmts
        }

        private fun getCodec(
            streamType: Int
        ): String? {

            return when (streamType) {

                0x01 -> "MPEG-1 Video"
                0x02 -> "MPEG-2 Video"

                0x03 -> "MPEG-1 Audio"
                0x04 -> "MPEG-2 Audio"

                0x0F -> "AAC"
                0x10 -> "MPEG-4 Visual"
                0x11 -> "AAC LATM"

                0x15 -> "Metadata"

                0x1B -> "H.264"
                0x24 -> "H.265"

                0x42 -> "AVS"

                0x81 -> "AC-3"
                0x87 -> "E-AC-3"

                else -> null
            }
        }

    }
}