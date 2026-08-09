package parser

import models.TSPacketHeader
import java.io.RandomAccessFile

private fun logInvalid(
    message: String,
    offset: Long,
    type: String = "",
    size: Long = 0
) {

    val caller = Thread.currentThread().stackTrace.firstOrNull {
        it.methodName != "readBoxHeader" &&
                it.className.contains("Parser")
    }

    val where = caller?.let {
        "${it.methodName}() [${it.fileName}:${it.lineNumber}]"
    } ?: "unknown"

    println("⚠️ $message (type=$type size=$size offset=$offset) — $where")
}


fun readTsPacketHeader(
    reader: RandomAccessFile
): TSPacketHeader? {

    val packetOffset = reader.filePointer

    if (packetOffset + 188 > reader.length()) {
        return null
    }

    val syncByte =
        reader.readUnsignedByte()

    if (syncByte != 0x47) {
        logInvalid(
            "Invalid TS sync byte",
            packetOffset
        )
        return null
    }

    val byte1 =
        reader.readUnsignedByte()

    val byte2 =
        reader.readUnsignedByte()

    val byte3 =
        reader.readUnsignedByte()

    val payloadUnitStartIndicator =
        (byte1 and 0x40) != 0

    val pid =
        ((byte1 and 0x1F) shl 8) or byte2

    val adaptationFieldControl =
        (byte3 shr 4) and 0x03

    val continuityCounter =
        byte3 and 0x0F

    if (adaptationFieldControl == 0) {
        logInvalid(
            "Invalid adaptation_field_control=0",
            packetOffset
        )
        return null
    }

    val packetEnd =
        packetOffset + 188

    val payloadOffset: Long?
    val payloadSize: Int

    when (adaptationFieldControl) {

        // -----------------------------------------
        // Payload only
        // -----------------------------------------

        1 -> {

            payloadOffset =
                reader.filePointer

            payloadSize =
                (packetEnd - payloadOffset).toInt()
        }

        // -----------------------------------------
        // Adaptation field only
        // -----------------------------------------

        2 -> {

            payloadOffset = null
            payloadSize = 0
        }

        // -----------------------------------------
        // Adaptation field + payload
        // -----------------------------------------

        3 -> {

            if (reader.filePointer >= packetEnd) {
                logInvalid(
                    "Missing adaptation field length",
                    packetOffset
                )
                return null
            }

            val adaptationFieldLength =
                reader.readUnsignedByte()

            val adaptationFieldEnd =
                reader.filePointer +
                        adaptationFieldLength

            if (adaptationFieldEnd > packetEnd) {
                logInvalid(
                    "Adaptation field exceeds TS packet",
                    packetOffset
                )
                return null
            }

            reader.skipBytes(
                adaptationFieldLength
            )

            payloadOffset =
                reader.filePointer

            payloadSize =
                (packetEnd - payloadOffset).toInt()
        }

        else -> {
            return null
        }
    }

    return TSPacketHeader(
        offset = packetOffset,
        pid = pid,
        payloadUnitStartIndicator =
            payloadUnitStartIndicator,
        adaptationFieldControl =
            adaptationFieldControl,
        continuityCounter =
            continuityCounter,
        payloadOffset =
            payloadOffset,
        payloadSize =
            payloadSize
    )
}