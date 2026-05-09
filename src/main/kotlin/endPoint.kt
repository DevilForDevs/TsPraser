package org.ranjan.remuxer

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class endPoint {
    private val CLIENT_VERSION = "2.20251222.01.00"
    private val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 15; CPH2665 Build/AP3A.240617.008; wv) " +
                "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 " +
                "Chrome/143.0.7499.34 Mobile Safari/537.36"

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    fun baseContext(visitorData: String, originalUrl: String): MutableMap<String, Any> =
        mutableMapOf(
            "context" to mapOf(
                "client" to mapOf(
                    "hl" to "en-GB",
                    "gl" to "NL",
                    "clientName" to "MWEB",
                    "clientVersion" to CLIENT_VERSION,
                    "platform" to "MOBILE",
                    "osName" to "Android",
                    "osVersion" to "15",
                    "browserName" to "Chrome Mobile Webview",
                    "browserVersion" to "143.0.7499.34",
                    "deviceMake" to "OPPO",
                    "deviceModel" to "CPH2665",
                    "visitorData" to visitorData,
                    "userAgent" to USER_AGENT,
                    "clientFormFactor" to "SMALL_FORM_FACTOR",
                    "timeZone" to "Asia/Calcutta",
                    "originalUrl" to originalUrl
                )
            )
        )

    fun postYoutubei(
        endpoint: String,
        body: Map<String, Any>,
        referer: String,
        visitorData: String
    ): String {

        val json = JSONObject(body).toString()
        val requestBody = json.toRequestBody("application/json; charset=utf-8".toMediaType())

        val request = Request.Builder()
            .url("https://m.youtube.com/youtubei/v1/$endpoint?prettyPrint=false")
            .post(requestBody)
            .addHeader("content-type", "application/json")
            .addHeader("origin", "https://m.youtube.com")
            .addHeader("referer", referer)
            .addHeader("user-agent", USER_AGENT)
            .addHeader("x-youtube-client-name", "2")
            .addHeader("x-youtube-client-version", CLIENT_VERSION)
            .addHeader("x-youtube-bootstrap-logged-in", "false")
            .addHeader("x-goog-visitor-id", visitorData)
            .build()

        httpClient.newCall(request).execute().use {
            return it.body.string()
        }
    }
    fun fetchNext(
        videoId: String?,
        continuation: String?,
        visitorData: String
    ): JSONObject {

        require(videoId != null || continuation != null)

        val body = baseContext(
            visitorData,
            "https://m.youtube.com/watch?v=${videoId ?: ""}"
        ).toMutableMap()

        when {
            continuation != null -> body["continuation"] = continuation
            videoId != null -> body["videoId"] = videoId
        }

        body["racyCheckOk"] = false
        body["contentCheckOk"] = false

        val resp = postYoutubei(
            endpoint = "next",
            body = body,
            referer = "https://m.youtube.com/watch?v=$videoId",
            visitorData = visitorData
        )

        return JSONObject(resp)
    }
    fun fetchBrowse(
        continuation: String,
        visitorData: String
    ): JSONObject {

        val body = baseContext(
            visitorData,
            "https://m.youtube.com/"
        ).toMutableMap()

        body["continuation"] = continuation

        val resp = postYoutubei(
            endpoint = "browse",
            body = body,
            referer = "https://m.youtube.com/",
            visitorData = visitorData
        )

        return JSONObject(resp)
    }




}