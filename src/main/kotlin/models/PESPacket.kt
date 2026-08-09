package models

import java.io.ByteArrayOutputStream
import java.io.RandomAccessFile

class PESPacket(
    private val reader: RandomAccessFile,
    val header: TSPacketHeader
) {

    var streamId: Int = -1
        private set

    var pesPacketLength: Int = 0
        private set

    var pts: Long? = null
        private set

    var dts: Long? = null
        private set

    var payloadOffset: Long = -1
        private set

    var payloadSize: Int = 0
        private set
    val completeSampleData = ByteArrayOutputStream()
    var isKeyFrame: Boolean = false
        private set



    fun parse() {

        /*
         * A PES header is only present when
         * payload_unit_start_indicator = 1.
         *
         * Continuation TS packets contain only
         * continuation bytes of the previous PES.
         */
        if (!header.payloadUnitStartIndicator) {
            throw IllegalArgumentException(
                "TS packet does not start a PES packet: " +
                        "PID=${header.pid}"
            )
        }

        val packetEnd =
            header.offset + 188

        /*
         * reader should currently point at the
         * beginning of the TS payload.
         */

        if (reader.filePointer >= packetEnd) {
            throw IllegalArgumentException(
                "TS packet has no payload: PID=${header.pid}"
            )
        }

        // -----------------------------------------
        // PES START CODE PREFIX
        // -----------------------------------------

        val startCode1 =
            reader.readUnsignedByte()

        val startCode2 =
            reader.readUnsignedByte()

        val startCode3 =
            reader.readUnsignedByte()

        if (
            startCode1 != 0x00 ||
            startCode2 != 0x00 ||
            startCode3 != 0x01
        ) {
            throw IllegalArgumentException(
                "Invalid PES start code at " +
                        "offset=${reader.filePointer - 3}: " +
                        "PID=${header.pid}"
            )
        }

        // -----------------------------------------
        // STREAM ID
        // -----------------------------------------

        streamId =
            reader.readUnsignedByte()

        // -----------------------------------------
        // PES PACKET LENGTH
        // -----------------------------------------

        pesPacketLength =
            reader.readUnsignedShort()

        /*
         * Some video PES packets use length = 0,
         * meaning the PES packet length is not bounded
         * by this field.
         */

        // -----------------------------------------
        // SPECIAL STREAM IDs
        // -----------------------------------------

        if (streamId in NO_OPTIONAL_HEADER_STREAM_IDS) {

            payloadOffset =
                reader.filePointer

            payloadSize =
                (packetEnd - payloadOffset).toInt()

            return
        }

        // -----------------------------------------
        // PES OPTIONAL HEADER
        // -----------------------------------------

        val flags1 =
            reader.readUnsignedByte()

        val flags2 =
            reader.readUnsignedByte()

        /*
         * bits 7-6:
         *
         * 00 = no PTS/DTS
         * 01 = forbidden
         * 10 = PTS only
         * 11 = PTS + DTS
         */

        val ptsDtsFlags =
            (flags2 shr 6) and 0x03

        val pesHeaderDataLength =
            reader.readUnsignedByte()

        val headerDataStart =
            reader.filePointer

        // -----------------------------------------
        // PTS / DTS
        // -----------------------------------------

        when (ptsDtsFlags) {

            0 -> {
                // No PTS or DTS
            }

            1 -> {
                throw IllegalArgumentException(
                    "Forbidden PTS/DTS flag 01"
                )
            }

            2 -> {
                pts =
                    readTimestamp()
            }

            3 -> {
                pts =
                    readTimestamp()

                dts =
                    readTimestamp()
            }
        }

        /*
         * There can be other optional PES fields
         * after PTS/DTS.
         *
         * Jump to the end of the declared
         * PES header data.
         */

        val consumed =
            reader.filePointer - headerDataStart

        val remaining =
            pesHeaderDataLength - consumed

        if (remaining < 0) {
            throw IllegalArgumentException(
                "PES header data length is too small: " +
                        "length=$pesHeaderDataLength " +
                        "consumed=$consumed"
            )
        }

        if (remaining > 0) {
            reader.skipBytes(
                remaining.toInt()
            )
        }

        // -----------------------------------------
        // ELEMENTARY STREAM PAYLOAD
        // -----------------------------------------

        payloadOffset =
            reader.filePointer

        if (payloadOffset > packetEnd) {
            throw IllegalArgumentException(
                "PES payload exceeds TS packet"
            )
        }

        payloadSize =
            (packetEnd - payloadOffset).toInt()
    }

    // ---------------------------------------------
    // MPEG PES TIMESTAMP
    // ---------------------------------------------

    private fun readTimestamp(): Long {

        val b0 =
            reader.readUnsignedByte()

        val b1 =
            reader.readUnsignedByte()

        val b2 =
            reader.readUnsignedByte()

        val b3 =
            reader.readUnsignedByte()

        val b4 =
            reader.readUnsignedByte()

        val bits32to30 =
            (b0 shr 1) and 0x07

        val bits29to22 =
            b1

        val bits21to15 =
            (b2 shr 1) and 0x7F

        val bits14to7 =
            b3

        val bits6to0 =
            (b4 shr 1) and 0x7F

        return (
                (bits32to30.toLong() shl 30) or
                        (bits29to22.toLong() shl 22) or
                        (bits21to15.toLong() shl 15) or
                        (bits14to7.toLong() shl 7) or
                        bits6to0.toLong()
                )
    }

    fun printDetails() {

        println(
            "PESPacket: " +
                    "PID=${header.pid} " +
                    "streamId=0x${streamId.toString(16)} " +
                    "PUSI=${header.payloadUnitStartIndicator} " +
                    "CC=${header.continuityCounter} " +
                    "PTS=${formatTimestamp(pts)} " +
                    "DTS=${formatTimestamp(dts)} " +
                    "payloadOffset=$payloadOffset " +
                    "PES Payload Size=${completeSampleData.size()}"
        )
    }

    private fun formatTimestamp(
        timestamp: Long?
    ): String {

        if (timestamp == null) {
            return "none"
        }

        val seconds =
            timestamp / 90000.0

        return "$timestamp (${"%.3f".format(seconds)}s)"
    }

    companion object {

        fun getPacket(
            reader: RandomAccessFile,
            header: TSPacketHeader
        ): PESPacket? {

            return try {

                PESPacket(
                    reader,
                    header
                ).apply {
                    parse()
                }

            } catch (e: Exception) {

                e.printStackTrace()

                null
            }
        }

        /*
         * Stream IDs that don't contain the
         * normal optional PES header.
         */
        private val NO_OPTIONAL_HEADER_STREAM_IDS =
            setOf(
                0xBC, // program_stream_map
                0xBE, // padding_stream
                0xBF, // private_stream_2
                0xF0, // ECM
                0xF1, // EMM
                0xFF, // program_stream_directory
                0xF2, // DSM-CC
                0xF8  // H.222.1 type E
            )
    }

    fun detectH264KeyFrame() {

        val data = completeSampleData.toByteArray()

        var i = 0

        while (i + 3 < data.size) {

            var startCodeLength = 0

            // 00 00 01
            if (
                (data[i].toInt() and 0xFF) == 0x00 &&
                (data[i + 1].toInt() and 0xFF) == 0x00 &&
                (data[i + 2].toInt() and 0xFF) == 0x01
            ) {
                startCodeLength = 3
            }

            // 00 00 00 01
            else if (
                i + 4 < data.size &&
                (data[i].toInt() and 0xFF) == 0x00 &&
                (data[i + 1].toInt() and 0xFF) == 0x00 &&
                (data[i + 2].toInt() and 0xFF) == 0x00 &&
                (data[i + 3].toInt() and 0xFF) == 0x01
            ) {
                startCodeLength = 4
            }

            if (startCodeLength == 0) {
                i++
                continue
            }

            val nalHeaderIndex =
                i + startCodeLength

            if (nalHeaderIndex >= data.size) {
                break
            }

            val nalType =
                data[nalHeaderIndex].toInt() and 0x1F

            if (nalType == 5) {
                isKeyFrame = true
                return
            }

            i = nalHeaderIndex + 1
        }

        isKeyFrame = false
    }
}