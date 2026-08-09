package models

import parser.readTsPacketHeader
import java.io.RandomAccessFile

class PAT(
    private val reader: RandomAccessFile,
    private val header: TSPacketHeader
) {

    val pmtPids = mutableListOf<Int>()

    fun parse() {

        if (header.pid != 0) {
            throw IllegalArgumentException(
                "PAT must have PID 0, found ${header.pid}"
            )
        }

        if (!header.payloadUnitStartIndicator) {
            throw IllegalArgumentException(
                "PAT packet must have PUSI = 1"
            )
        }

        // pointer_field
        val pointerField =
            reader.readUnsignedByte()

        if (reader.filePointer + pointerField > header.offset + 188) {
            throw IllegalArgumentException(
                "Invalid PAT pointer_field: $pointerField"
            )
        }

        reader.skipBytes(pointerField)

        // table_id
        val tableId =
            reader.readUnsignedByte()

        if (tableId != 0x00) {
            throw IllegalArgumentException(
                "Expected PAT table_id 0x00, found 0x${tableId.toString(16)}"
            )
        }

        // section_length
        val sectionLengthHigh =
            reader.readUnsignedByte()

        val sectionLengthLow =
            reader.readUnsignedByte()

        val sectionLength =
            ((sectionLengthHigh and 0x0F) shl 8) or
                    sectionLengthLow

        // transport_stream_id
        reader.readUnsignedShort()

        // version_number + current_next_indicator
        reader.readUnsignedByte()

        // section_number
        reader.readUnsignedByte()

        // last_section_number
        reader.readUnsignedByte()

        /*
         * section_length:
         *
         * program loop + CRC32
         *
         * Each program entry = 4 bytes
         * CRC = 4 bytes
         */

        val programBytes =
            sectionLength - 5 - 4

        if (programBytes < 0 || programBytes % 4 != 0) {
            throw IllegalArgumentException(
                "Invalid PAT section length: $sectionLength"
            )
        }

        val programCount =
            programBytes / 4

        repeat(programCount) {

            val programNumber =
                reader.readUnsignedShort()

            val pidHigh =
                reader.readUnsignedByte()

            val pidLow =
                reader.readUnsignedByte()

            val pid =
                ((pidHigh and 0x1F) shl 8) or pidLow

            /*
             * program_number == 0 means this is
             * a network_PID, not a PMT PID.
             */

            if (programNumber != 0) {
                pmtPids.add(pid)
            }
        }
    }

    companion object {

        fun getPacket(
           reader: RandomAccessFile,
           whereTsPacketsBegins: Long
        ): PAT? {

            reader.seek(whereTsPacketsBegins)

            while (reader.filePointer + 188 <= reader.length()) {

                val packetOffset = reader.filePointer

                val header =
                    readTsPacketHeader(reader)

                if (header == null) {
                    reader.seek(packetOffset + 188)
                    continue
                }

                if (header.pid==0){
                    try {
                        return PAT(reader,header).apply {
                            parse()
                        }
                    }catch (e: Exception){
                        println(e.printStackTrace())
                        return null
                    }

                }

                // IMPORTANT:
                // packetOffset is the beginning of the TS packet.
                reader.seek(packetOffset + 188)
            }
            return null

        }
    }
}