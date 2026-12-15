package com.life.app.watch

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.util.Base64

object WatchProtocol {
    const val GADGETBRIDGE_PACKAGE = "nodomain.freeyourgadget.gadgetbridge.nightly.life"
    const val ACTION_MESSAGE = "nodomain.freeyourgadget.gadgetbridge.action.WATCH_APP_MESSAGE"
    const val ACTION_VOICE = "nodomain.freeyourgadget.gadgetbridge.action.WATCH_APP_VOICE_RECORDING"
    const val ACTION_VOICE_TEXT = "nodomain.freeyourgadget.gadgetbridge.action.WATCH_APP_VOICE_TEXT"
    const val ACTION_SEND = "nodomain.freeyourgadget.gadgetbridge.command.SEND_WATCH_APP_MESSAGE"
    const val EXTRA_DEVICE = "device"
    const val EXTRA_APP_ID = "appId"
    const val EXTRA_PAYLOAD = "payload"
    const val EXTRA_REPLY_TO = "replyTo"
    const val EXTRA_TEXT = "text"
    const val EXTRA_SAMPLE_RATE = "sampleRate"
    const val EXTRA_BIT_DEPTH = "bitDepth"
    const val EXTRA_CHANNELS = "channels"
    const val EXTRA_CODEC = "codec"
    const val APP_ID = "28480"
    const val JSONRPC = "hmrpcv1"
    const val AUDIO_RECEIVED = "audio received"
    const val MAX_BODY_LENGTH = (1024 * 1024 / 2 / 4) * 3

    private val json = Json { ignoreUnknownKeys = true }
    private val mac = Regex("^([0-9A-F]{2}:){5}[0-9A-F]{2}$")

    fun accepts(enabled: Boolean, appId: String?): Boolean =
        enabled && canonicalAppId(appId) == APP_ID

    fun canonicalAppId(raw: String?): String? {
        if (raw.isNullOrEmpty() || raw.length > 10) return null
        if (raw.any { it !in '0'..'9' }) return null
        val value = raw.toLongOrNull() ?: return null
        if (value > 0xffffffffL) return null
        return value.toString()
    }

    fun isDeviceAddress(value: String): Boolean = mac.matches(value)

    fun decodePayload(value: String): ByteArray? {
        if (!isCanonicalBase64(value)) return null
        return try {
            val body = Base64.getDecoder().decode(value)
            if (body.size > MAX_BODY_LENGTH) null else body
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun encodePayload(body: ByteArray): String? {
        if (body.size > MAX_BODY_LENGTH) return null
        return Base64.getEncoder().encodeToString(body)
    }

    fun parseRequest(text: String): WatchRequest? {
        val obj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
        if (obj.str("jsonrpc") != JSONRPC) return null
        val method = obj.str("method")
        if (method.isEmpty()) return null
        val params = obj["params"] as? JsonObject ?: JsonObject(emptyMap())
        return WatchRequest(method, params, obj["traceId"], obj["spanId"], obj["seqId"])
    }

    fun response(request: WatchRequest, result: JsonObject? = null, error: JsonObject? = null): String {
        return buildJsonObject {
            put("jsonrpc", JSONRPC)
            request.traceId?.let { put("traceId", it) }
            request.spanId?.let { put("spanId", it) }
            request.seqId?.let { put("seqId", it) }
            if (result != null) put("result", result)
            if (error != null) put("error", error)
        }.toString()
    }

    fun transcript(text: String): String =
        buildJsonObject {
            put("jsonrpc", JSONRPC)
            put("method", "transcript")
            put(
                "params",
                buildJsonObject { put("text", text) }
            )
        }.toString()

    fun reply(device: String, jsonText: String): WatchReply? {
        val payload = encodePayload(jsonText.toByteArray(Charsets.UTF_8)) ?: return null
        return WatchReply(
            packageName = GADGETBRIDGE_PACKAGE,
            action = ACTION_SEND,
            device = device,
            appId = APP_ID,
            payload = payload
        )
    }

    private fun isCanonicalBase64(value: String): Boolean {
        if ((value.length and 3) != 0) return false
        var padding = 0
        for (i in value.indices) {
            val c = value[i]
            if (c == '=') {
                padding++
                if (padding > 2) return false
            } else if (padding > 0 || !isBase64Char(c)) {
                return false
            }
        }
        return true
    }

    private fun isBase64Char(c: Char): Boolean =
        c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '+' || c == '/'
}

data class WatchRequest(
    val method: String,
    val params: JsonObject,
    val traceId: JsonElement?,
    val spanId: JsonElement?,
    val seqId: JsonElement?
)

data class WatchReply(
    val packageName: String,
    val action: String,
    val device: String,
    val appId: String,
    val payload: String
)

internal fun JsonObject.str(key: String): String {
    val el = this[key] ?: return ""
    val prim = el as? JsonPrimitive ?: return ""
    return prim.contentOrNull?.trim().orEmpty()
}
