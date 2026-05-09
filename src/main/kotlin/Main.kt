package org.ranjan.remuxer

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.TimeUnit

private const val TS_PACKET_SIZE = 188
private const val SYNC_BYTE = 0x47









fun main() {
    val tsfile= File("episode1.mp4")
    parseTs(tsfile)


}


fun parseTs(file: File) {
    FileInputStream(file).use { fis ->
        val packet = ByteArray(TS_PACKET_SIZE)

        var pmtPid = -1
        val streamPids = mutableMapOf<Int, Int>() // pid -> streamType

        while (fis.read(packet) == TS_PACKET_SIZE) {

            if (packet[0].toInt() and 0xFF != SYNC_BYTE) {
                println("❌ Sync byte error")
                return
            }

            val payloadStart = (packet[1].toInt() and 0x40) != 0
            val pid = ((packet[1].toInt() and 0x1F) shl 8) or
                    (packet[2].toInt() and 0xFF)

            val adaptation = (packet[3].toInt() shr 4) and 0x03
            var offset = 4

            // Skip adaptation field
            if (adaptation == 2 || adaptation == 3) {
                val adapLen = packet[offset].toInt() and 0xFF
                offset += adapLen + 1
            }

            if (offset >= TS_PACKET_SIZE) continue

            // PAT
            if (pid == 0x0000 && payloadStart) {
                pmtPid = parsePAT(packet, offset)
                println("✅ PMT PID found: $pmtPid")
            }

            // PMT
            if (pid == pmtPid && payloadStart) {
                parsePMT(packet, offset, streamPids)
            }
        }

        println("\n🎯 Streams found:")
        streamPids.forEach { (pid, type) ->
            println("PID=$pid  StreamType=0x${type.toString(16)}")
        }
    }
}

/* ---------------- PAT ---------------- */

fun parsePAT(packet: ByteArray, offset0: Int): Int {
    var offset = offset0
    val pointerField = packet[offset].toInt() and 0xFF
    offset += pointerField + 1

    val sectionLen =
        ((packet[offset + 1].toInt() and 0x0F) shl 8) or
                (packet[offset + 2].toInt() and 0xFF)

    var i = offset + 8
    val end = offset + 3 + sectionLen - 4

    while (i < end) {
        val programNumber =
            ((packet[i].toInt() and 0xFF) shl 8) or
                    (packet[i + 1].toInt() and 0xFF)

        val pid =
            ((packet[i + 2].toInt() and 0x1F) shl 8) or
                    (packet[i + 3].toInt() and 0xFF)

        if (programNumber != 0) {
            return pid
        }
        i += 4
    }
    return -1
}

/* ---------------- PMT ---------------- */

fun parsePMT(
    packet: ByteArray,
    offset0: Int,
    streams: MutableMap<Int, Int>
) {
    var offset = offset0
    val pointerField = packet[offset].toInt() and 0xFF
    offset += pointerField + 1

    val sectionLen =
        ((packet[offset + 1].toInt() and 0x0F) shl 8) or
                (packet[offset + 2].toInt() and 0xFF)

    val programInfoLen =
        ((packet[offset + 10].toInt() and 0x0F) shl 8) or
                (packet[offset + 11].toInt() and 0xFF)

    var i = offset + 12 + programInfoLen
    val end = offset + 3 + sectionLen - 4

    while (i < end) {
        val streamType = packet[i].toInt() and 0xFF
        val pid =
            ((packet[i + 1].toInt() and 0x1F) shl 8) or
                    (packet[i + 2].toInt() and 0xFF)

        val esInfoLen =
            ((packet[i + 3].toInt() and 0x0F) shl 8) or
                    (packet[i + 4].toInt() and 0xFF)

        streams[pid] = streamType
        i += 5 + esInfoLen
    }
}

fun fetchBrowse(token: String, visitorId: String) {
    // Build JSON manually as string
    val payload = """
    {
        "context": {
            "client": {
                "hl": "en-GB",
                "gl": "NL",
                "clientName": "MWEB",
                "clientVersion": "2.20251222.01.00",
                "platform": "MOBILE",
                "osName": "Android",
                "osVersion": "15",
                "browserName": "Chrome Mobile Webview",
                "browserVersion": "143.0.7499.34",
                "deviceMake": "OPPO",
                "deviceModel": "CPH2665",
                "visitorData": "$visitorId",
                "userAgent": "Mozilla/5.0 (Linux; Android 15; CPH2665 Build/AP3A.240617.008; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/143.0.7499.34 Mobile Safari/537.36",
                "screenPixelDensity": 2,
                "clientFormFactor": "SMALL_FORM_FACTOR",
                "windowWidthPoints": 980,
                "timeZone": "Asia/Calcutta",
                "originalUrl": "https://m.youtube.com/"
            }
        },
        "continuation": "$token"
    }
    """.trimIndent()

    val client = OkHttpClient()
    val mediaType = "application/json; charset=utf-8".toMediaType()
    val requestBody = payload.toRequestBody(mediaType)

    val request = Request.Builder()
        .url("https://m.youtube.com/youtubei/v1/browse?prettyPrint=false")
        .post(requestBody)
        .addHeader("content-type", "application/json")
        .addHeader("origin", "https://m.youtube.com")
        .addHeader("referer", "https://m.youtube.com/")
        .addHeader("user-agent",
            "Mozilla/5.0 (Linux; Android 15; CPH2665 Build/AP3A.240617.008; wv) " +
                    "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 " +
                    "Chrome/143.0.7499.34 Mobile Safari/537.36"
        )
        .addHeader("x-youtube-client-name", "2")
        .addHeader("x-youtube-client-version", "2.20251222.01.00")
        .addHeader("x-youtube-bootstrap-logged-in", "false")
        .addHeader("x-requested-with", "com.myapp")
        .build()

    val response=client.newCall(request).execute()
    val file = File("nextBroswe.json")
    // Write the JSON response to file
    file.writeText(response.body.string())

}
