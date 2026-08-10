package models

data class AdtsFrame(
    val offset: Int,
    val frameLength: Int,
    val sampleRate: Int,
    val samplesPerFrame: Int
)