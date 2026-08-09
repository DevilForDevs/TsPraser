package models

data class TSPacketHeader(
    val offset: Long,
    val pid: Int,
    val payloadUnitStartIndicator: Boolean,
    val adaptationFieldControl: Int,
    val continuityCounter: Int,
    val payloadOffset: Long?,
    val payloadSize: Int
)