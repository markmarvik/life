package com.life.app.watch

import com.life.app.data.AppData
import com.life.app.data.EventKind
import com.life.app.data.HabitStreaks
import com.life.app.data.LifeEvent
import com.life.app.data.WantDomain
import com.life.app.data.withEvent
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneId

data class WatchOutcome(
    val data: AppData,
    val reply: WatchReply?
)

class WatchAppSession(
    private val ids: ClientIdStore,
    private val sttOn: Boolean,
    private val newId: () -> String,
    private val zone: ZoneId
) {
    fun handle(data: AppData, device: String, payloadBase64: String, nowMs: Long): WatchOutcome {
        val bytes = WatchProtocol.decodePayload(payloadBase64) ?: return WatchOutcome(data, null)
        val text = runCatching { bytes.toString(Charsets.UTF_8) }.getOrNull() ?: return WatchOutcome(data, null)
        val request = WatchProtocol.parseRequest(text) ?: return WatchOutcome(data, null)
        return when (request.method) {
            "ping" -> reply(data, device, request, pingResult())
            "today" -> reply(data, device, request, todayResult(data, nowMs))
            "toggle" -> toggle(data, device, request, nowMs)
            "memo" -> memo(data, device, request, nowMs)
            "queue" -> queue(data, device, request, nowMs)
            else -> error(data, device, request, -32601, "method")
        }
    }

    fun handleVoiceText(data: AppData, device: String, text: String, nowMs: Long): WatchOutcome {
        val body = text.trim()
        if (body.isEmpty()) return WatchOutcome(data, null)
        val next = note(data, body, nowMs)
        return WatchOutcome(next, WatchProtocol.reply(device, WatchProtocol.transcript(body)))
    }

    fun handleVoiceAudio(
        data: AppData,
        device: String,
        audio: ByteArray,
        transcript: String?,
        nowMs: Long
    ): WatchOutcome {
        if (audio.isEmpty()) return WatchOutcome(data, null)
        val body = transcript?.trim()?.takeIf { it.isNotEmpty() } ?: WatchProtocol.AUDIO_RECEIVED
        val next = note(data, body, nowMs)
        return WatchOutcome(next, WatchProtocol.reply(device, WatchProtocol.transcript(body)))
    }

    private fun pingResult(): JsonObject = buildJsonObject {
        put("ok", true)
        put("stt", if (sttOn) "on" else "off")
    }

    private fun todayResult(data: AppData, nowMs: Long): JsonObject {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val habits = HabitStreaks.todayRow(data, today, zone)
        val wants = WantDomain.upcoming(data, today)
        return buildJsonObject {
            put("date", today.toString())
            put("habits", buildJsonArray {
                habits.forEach { habit ->
                    add(buildJsonObject {
                        put("id", habit.id)
                        put("name", habit.name)
                        put("done", habit.streak.loggedToday)
                        put("streak", habit.streak.current)
                    })
                }
            })
            put("wants", buildJsonArray {
                wants.forEach { want ->
                    add(buildJsonObject {
                        put("id", want.id)
                        put("title", want.body)
                        put("due", want.dueDate.orEmpty())
                    })
                }
            })
        }
    }

    private fun toggle(data: AppData, device: String, request: WatchRequest, nowMs: Long): WatchOutcome {
        val id = request.params.str("id")
        val clientId = request.params.str("clientId")
        if (id.isEmpty() || clientId.isEmpty()) return error(data, device, request, -32602, "id")
        val (next, record) = applyToggle(data, id, clientId, nowMs)
        return reply(next, device, request, buildJsonObject {
            put("done", record.done)
            put("streak", record.streak)
        })
    }

    private fun memo(data: AppData, device: String, request: WatchRequest, nowMs: Long): WatchOutcome {
        val items = request.params["items"] as? JsonArray
        if (items != null) return finishQueue(data, device, request, items, nowMs)
        val text = request.params.str("text")
        val clientId = request.params.str("clientId")
        if (text.isEmpty() || clientId.isEmpty()) return error(data, device, request, -32602, "text")
        val (next, record) = applyMemo(data, text, clientId, nowMs)
        return reply(next, device, request, buildJsonObject { put("eventId", record.eventId) })
    }

    private fun queue(data: AppData, device: String, request: WatchRequest, nowMs: Long): WatchOutcome {
        val items = request.params["items"] as? JsonArray ?: JsonArray(emptyList())
        return finishQueue(data, device, request, items, nowMs)
    }

    private fun finishQueue(
        data: AppData,
        device: String,
        request: WatchRequest,
        items: JsonArray,
        nowMs: Long
    ): WatchOutcome {
        var current = data
        var eventId = ""
        for (el in items) {
            val obj = el as? JsonObject ?: continue
            val step = applyItem(current, obj, nowMs) ?: continue
            current = step.first
            eventId = step.second
        }
        return reply(current, device, request, buildJsonObject { put("eventId", eventId) })
    }

    private fun applyItem(data: AppData, item: JsonObject, nowMs: Long): Pair<AppData, String>? {
        val clientId = item.str("clientId")
        if (clientId.isEmpty()) return null
        val op = item.str("op").ifEmpty { if (item.str("text").isNotEmpty()) "memo" else "" }
        return when (op) {
            "toggle" -> {
                val id = item.str("id")
                if (id.isEmpty()) null else {
                    val (next, record) = applyToggle(data, id, clientId, nowMs)
                    next to record.eventId
                }
            }
            "memo" -> {
                val text = item.str("text")
                if (text.isEmpty()) null else {
                    val (next, record) = applyMemo(data, text, clientId, nowMs)
                    next to record.eventId
                }
            }
            else -> null
        }
    }

    private fun applyToggle(data: AppData, habitId: String, clientId: String, nowMs: Long): Pair<AppData, ClientRecord> {
        ids.get(clientId)?.let { existing ->
            if (existing.op == "toggle") return data to existing
        }
        val next = HabitStreaks.toggleToday(data, habitId, nowMs, zone)
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val streak = HabitStreaks.forAll(next, today, zone)[habitId]
        val record = ClientRecord(
            op = "toggle",
            done = streak?.loggedToday == true,
            streak = streak?.current ?: 0,
            eventId = newEventId(data, next)
        )
        ids.put(clientId, record)
        return next to record
    }

    private fun applyMemo(data: AppData, text: String, clientId: String, nowMs: Long): Pair<AppData, ClientRecord> {
        ids.get(clientId)?.let { existing ->
            if (existing.op == "memo") return data to existing
        }
        val id = newId()
        val next = note(data, text.trim(), nowMs, id)
        val record = ClientRecord(op = "memo", eventId = id)
        ids.put(clientId, record)
        return next to record
    }

    private fun note(data: AppData, body: String, nowMs: Long, id: String = newId()): AppData =
        data.withEvent(
            LifeEvent(
                id = id,
                kind = EventKind.NOTE,
                createdAt = nowMs,
                body = body
            )
        )

    private fun newEventId(before: AppData, after: AppData): String {
        val old = before.events.map { it.id }.toSet()
        return after.events.firstOrNull { it.id !in old }?.id.orEmpty()
    }

    private fun reply(data: AppData, device: String, request: WatchRequest, result: JsonObject): WatchOutcome =
        WatchOutcome(data, WatchProtocol.reply(device, WatchProtocol.response(request, result)))

    private fun error(data: AppData, device: String, request: WatchRequest, code: Int, message: String): WatchOutcome {
        val err = buildJsonObject {
            put("code", code)
            put("message", message)
        }
        return WatchOutcome(data, WatchProtocol.reply(device, WatchProtocol.response(request, error = err)))
    }
}
