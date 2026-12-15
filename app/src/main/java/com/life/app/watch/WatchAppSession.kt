package com.life.app.watch

import com.life.app.data.AppData
import com.life.app.data.DayGlance
import com.life.app.data.HabitCatalog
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
            "review" -> reply(data, device, request, reviewResult(data, nowMs))
            "skip" -> skip(data, device, request, nowMs)
            "done" -> done(data, device, request, nowMs)
            "submit" -> submit(data, device, request, nowMs)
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
        val skipped = skippedIds(data, today)
        return buildJsonObject {
            put("date", today.toString())
            put("habits", buildJsonArray {
                habits.forEach { habit ->
                    add(buildJsonObject {
                        put("id", habit.id)
                        put("name", habit.name)
                        put("done", habit.streak.loggedToday)
                        put("streak", habit.streak.current)
                        put("group", if (HabitCatalog.CHECK_INS.any { it.id == habit.id }) "checkin" else "habit")
                        put("skipped", habit.id in skipped)
                    })
                }
            })
            put("wants", buildJsonArray {
                wants.forEach { want ->
                    add(buildJsonObject {
                        put("id", want.id)
                        put("title", want.body)
                        put("due", want.dueDate.orEmpty())
                        put("skipped", want.id in skipped)
                    })
                }
            })
        }
    }

    private fun today(nowMs: Long) = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()

    private fun skippedIds(data: AppData, day: java.time.LocalDate): Set<String> =
        data.events.filter {
            it.kind == EventKind.NOTE && SKIP_TAG in it.tags &&
                Instant.ofEpochMilli(it.createdAt).atZone(zone).toLocalDate() == day
        }.mapNotNull { it.habitId }.toSet()

    private fun reviewed(data: AppData, day: java.time.LocalDate): Boolean =
        data.events.any {
            it.kind == EventKind.NOTE && DayGlance.REVIEW_TAG in it.tags &&
                Instant.ofEpochMilli(it.createdAt).atZone(zone).toLocalDate() == day
        }

    private fun reviewResult(data: AppData, nowMs: Long): JsonObject {
        val day = today(nowMs)
        val skipped = skippedIds(data, day)
        val review = DayGlance.review(data, day, zone)
        return buildJsonObject {
            put("date", day.toString())
            put("hour", DayHour.EVENING)
            put("reviewed", reviewed(data, day))
            put("habits", buildJsonArray {
                review.habits.forEach { habit ->
                    add(buildJsonObject {
                        put("id", habit.id)
                        put("name", habit.name)
                        put("done", habit.streak.loggedToday)
                        put("skipped", habit.id in skipped)
                        put("group", if (HabitCatalog.CHECK_INS.any { it.id == habit.id }) "checkin" else "habit")
                    })
                }
            })
            put("wants", buildJsonArray {
                review.wants.forEach { want ->
                    add(buildJsonObject {
                        put("id", want.id)
                        put("title", want.body)
                        put("due", want.dueDate.orEmpty())
                        put("skipped", want.id in skipped)
                    })
                }
            })
        }
    }

    private fun known(data: AppData, id: String, nowMs: Long): Boolean {
        val day = today(nowMs)
        return HabitStreaks.todayRow(data, day, zone).any { it.id == id } ||
            WantDomain.upcoming(data, day).any { it.id == id }
    }

    private fun isWant(data: AppData, id: String, nowMs: Long): Boolean =
        WantDomain.upcoming(data, today(nowMs)).any { it.id == id }

    private fun applySkip(data: AppData, id: String, clientId: String, nowMs: Long): Pair<AppData, ClientRecord>? {
        ids.get(clientId)?.let { existing ->
            if (existing.op == "skip") return data to existing
        }
        if (!known(data, id, nowMs)) return null
        val day = today(nowMs)
        val next = if (id in skippedIds(data, day)) data else data.withEvent(
            LifeEvent(id = newId(), kind = EventKind.NOTE, createdAt = nowMs, habitId = id, body = id, tags = listOf(SKIP_TAG))
        )
        val record = ClientRecord(op = "skip", eventId = id)
        ids.put(clientId, record)
        return next to record
    }

    private fun applyDone(data: AppData, id: String, clientId: String, nowMs: Long): Pair<AppData, ClientRecord>? {
        ids.get(clientId)?.let { existing ->
            if (existing.op == "done") return data to existing
        }
        if (!known(data, id, nowMs)) return null
        val next = if (isWant(data, id, nowMs)) {
            WantDomain.withCompletedWant(data, id, nowMs)
        } else {
            val day = today(nowMs)
            val logged = HabitStreaks.todayRow(data, day, zone).first { it.id == id }.streak.loggedToday
            if (logged) data else HabitStreaks.toggleToday(data, id, nowMs, zone)
        }
        val record = ClientRecord(op = "done", done = true, eventId = id)
        ids.put(clientId, record)
        return next to record
    }

    private fun skip(data: AppData, device: String, request: WatchRequest, nowMs: Long): WatchOutcome {
        val id = request.params.str("id")
        val clientId = request.params.str("clientId")
        if (id.isEmpty() || clientId.isEmpty()) return error(data, device, request, -32602, "id")
        val applied = applySkip(data, id, clientId, nowMs) ?: return error(data, device, request, -32602, "id")
        return reply(applied.first, device, request, buildJsonObject { put("skipped", true) })
    }

    private fun done(data: AppData, device: String, request: WatchRequest, nowMs: Long): WatchOutcome {
        val id = request.params.str("id")
        val clientId = request.params.str("clientId")
        if (id.isEmpty() || clientId.isEmpty()) return error(data, device, request, -32602, "id")
        val applied = applyDone(data, id, clientId, nowMs) ?: return error(data, device, request, -32602, "id")
        return reply(applied.first, device, request, buildJsonObject { put("done", true) })
    }

    private fun submit(data: AppData, device: String, request: WatchRequest, nowMs: Long): WatchOutcome {
        val clientId = request.params.str("clientId")
        if (clientId.isEmpty()) return error(data, device, request, -32602, "clientId")
        ids.get(clientId)?.let { existing ->
            if (existing.op == "submit") {
                return reply(data, device, request, buildJsonObject { put("reviewed", true) })
            }
        }
        val text = request.params.str("text")
        val day = today(nowMs)
        val next = when {
            text.isNotEmpty() -> DayGlance.withReview(data, text, nowMs, newId())
            reviewed(data, day) -> data
            else -> data.withEvent(
                LifeEvent(id = newId(), kind = EventKind.NOTE, createdAt = nowMs, body = "Evening review", tags = listOf(DayGlance.REVIEW_TAG))
            )
        }
        ids.put(clientId, ClientRecord(op = "submit", eventId = ""))
        return reply(next, device, request, buildJsonObject { put("reviewed", true) })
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
            "skip" -> {
                val id = item.str("id")
                if (id.isEmpty()) null else applySkip(data, id, clientId, nowMs)?.let { it.first to it.second.eventId }
            }
            "done" -> {
                val id = item.str("id")
                if (id.isEmpty()) null else applyDone(data, id, clientId, nowMs)?.let { it.first to it.second.eventId }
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

private object DayHour {
    const val EVENING = 21
}

private const val SKIP_TAG = DayGlance.SKIP_TAG
