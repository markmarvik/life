package com.life.app.watch

import com.life.app.data.AppData
import com.life.app.data.EventKind
import com.life.app.data.LifeEvent
import com.life.app.data.WantStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.ZoneOffset

class WatchAppSessionTest {
    private val zone = ZoneOffset.UTC
    private val today = LocalDate.of(2026, 10, 26)
    private val now = today.atTime(9, 0).toInstant(zone).toEpochMilli()
    private val device = "AA:BB:CC:DD:EE:01"
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun contractMatchesGadgetbridgeMarkDev() {
        assertEquals("nodomain.freeyourgadget.gadgetbridge.nightly.life", WatchProtocol.GADGETBRIDGE_PACKAGE)
        assertEquals("nodomain.freeyourgadget.gadgetbridge.action.WATCH_APP_MESSAGE", WatchProtocol.ACTION_MESSAGE)
        assertEquals(
            "nodomain.freeyourgadget.gadgetbridge.action.WATCH_APP_VOICE_RECORDING",
            WatchProtocol.ACTION_VOICE
        )
        assertEquals(
            "nodomain.freeyourgadget.gadgetbridge.action.WATCH_APP_VOICE_TEXT",
            WatchProtocol.ACTION_VOICE_TEXT
        )
        assertEquals(
            "nodomain.freeyourgadget.gadgetbridge.command.SEND_WATCH_APP_MESSAGE",
            WatchProtocol.ACTION_SEND
        )
        assertEquals("device", WatchProtocol.EXTRA_DEVICE)
        assertEquals("appId", WatchProtocol.EXTRA_APP_ID)
        assertEquals("payload", WatchProtocol.EXTRA_PAYLOAD)
        assertEquals("replyTo", WatchProtocol.EXTRA_REPLY_TO)
        assertEquals("text", WatchProtocol.EXTRA_TEXT)
        assertEquals("sampleRate", WatchProtocol.EXTRA_SAMPLE_RATE)
        assertEquals("bitDepth", WatchProtocol.EXTRA_BIT_DEPTH)
        assertEquals("channels", WatchProtocol.EXTRA_CHANNELS)
        assertEquals("codec", WatchProtocol.EXTRA_CODEC)
        assertEquals("28480", WatchProtocol.APP_ID)
        assertTrue(WatchProtocol.accepts(true, "28480"))
        assertTrue(WatchProtocol.accepts(true, "028480"))
        assertFalse(WatchProtocol.accepts(false, "28480"))
        assertFalse(WatchProtocol.accepts(true, "28481"))
        assertFalse(WatchProtocol.accepts(true, null))
        assertTrue(WatchProtocol.isDeviceAddress(device))
        assertFalse(WatchProtocol.isDeviceAddress(device.lowercase()))
    }

    @Test
    fun unpaddedBase64IsRejectedAndCanonicalRoundTrips() {
        assertNull(WatchProtocol.decodePayload("YQ"))
        val encoded = WatchProtocol.encodePayload(byteArrayOf('a'.code.toByte()))
        assertEquals("YQ==", encoded)
        assertEquals('a'.code.toByte(), WatchProtocol.decodePayload("YQ==")!!.single())
    }

    @Test
    fun pingKeepsTraceIdsAndReportsSttOff() {
        val outcome = session(sttOn = false).handle(AppData(), device, payload("ping", buildJsonObject {}), now)
        val reply = outcome.reply!!
        assertEquals(WatchProtocol.GADGETBRIDGE_PACKAGE, reply.packageName)
        assertEquals(WatchProtocol.ACTION_SEND, reply.action)
        assertEquals(device, reply.device)
        assertEquals("28480", reply.appId)
        val body = body(reply)
        assertEquals("hmrpcv1", body["jsonrpc"]!!.jsonPrimitive.content)
        assertEquals(7, body["traceId"]!!.jsonPrimitive.int)
        assertEquals(8, body["spanId"]!!.jsonPrimitive.int)
        assertEquals(9, body["seqId"]!!.jsonPrimitive.int)
        val result = body["result"]!!.jsonObject
        assertEquals(true, result["ok"]!!.jsonPrimitive.boolean)
        assertEquals("off", result["stt"]!!.jsonPrimitive.content)
        assertEquals(0, outcome.data.events.size)
    }

    @Test
    fun pingReportsSttOnWhenTranscriptionIsInstalled() {
        val body = body(session(sttOn = true).handle(AppData(), device, payload("ping", buildJsonObject {}), now).reply!!)
        assertEquals("on", body["result"]!!.jsonObject["stt"]!!.jsonPrimitive.content)
    }

    @Test
    fun todayListsCheckInsAndOpenWants() {
        val data = AppData(
            events = listOf(
                LifeEvent(
                    id = "w1",
                    kind = EventKind.NOTE,
                    createdAt = now,
                    body = "Call home",
                    dueDate = today.toString(),
                    isWant = true,
                    wantStatus = WantStatus.OPEN
                )
            )
        )
        val result = body(session().handle(data, device, payload("today", buildJsonObject {}), now).reply!!)["result"]!!.jsonObject
        assertEquals(today.toString(), result["date"]!!.jsonPrimitive.content)
        val habits = result["habits"]!!.jsonObjectList()
        assertEquals(listOf("cat_read", "cat_strength", "cat_no_smoking"), habits.map { it["id"]!!.jsonPrimitive.content })
        assertTrue(habits.all { !it["done"]!!.jsonPrimitive.boolean && it["streak"]!!.jsonPrimitive.int == 0 })
        val want = result["wants"]!!.jsonObjectList().single()
        assertEquals("w1", want["id"]!!.jsonPrimitive.content)
        assertEquals("Call home", want["title"]!!.jsonPrimitive.content)
        assertEquals(today.toString(), want["due"]!!.jsonPrimitive.content)
    }

    @Test
    fun twoTogglesWithOneClientIdWriteOneLog() {
        val store = MemoryClientIdStore()
        val first = session(store).handle(
            AppData(),
            device,
            payload("toggle", buildJsonObject {
                put("id", "cat_strength")
                put("clientId", "c1")
            }),
            now
        )
        val second = session(store).handle(first.data, device, payload("toggle", buildJsonObject {
            put("id", "cat_strength")
            put("clientId", "c1")
        }), now + 60_000)
        assertEquals(1, second.data.events.size)
        assertEquals("cat_strength", second.data.events.single().habitId)
        val a = body(first.reply!!)["result"]!!.jsonObject
        val b = body(second.reply!!)["result"]!!.jsonObject
        assertEquals(true, a["done"]!!.jsonPrimitive.boolean)
        assertEquals(1, a["streak"]!!.jsonPrimitive.int)
        assertEquals(a.toString(), b.toString())
        assertEquals(7, body(second.reply!!)["traceId"]!!.jsonPrimitive.int)
    }

    @Test
    fun memoClientIdIsIdempotentAndReplyCarriesEventId() {
        val store = MemoryClientIdStore()
        val message = payload("memo", buildJsonObject {
            put("items", buildJsonArray {
                add(buildJsonObject {
                    put("clientId", "m1")
                    put("op", "memo")
                    put("text", "buy milk")
                })
            })
        })
        val first = session(store, newId = listOf("note-1", "note-2").iterator()::next).handle(AppData(), device, message, now)
        val second = session(store).handle(first.data, device, message, now + 1000)
        assertEquals(1, second.data.events.size)
        assertEquals("buy milk", second.data.events.single().body)
        assertEquals(EventKind.NOTE, second.data.events.single().kind)
        assertEquals("note-1", body(first.reply!!)["result"]!!.jsonObject["eventId"]!!.jsonPrimitive.content)
        assertEquals(first.reply!!.payload, second.reply!!.payload)
    }

    @Test
    fun shortMemoFormStoresOneNote() {
        val outcome = session(newId = listOf("note-9").iterator()::next).handle(
            AppData(),
            device,
            payload("memo", buildJsonObject {
                put("clientId", "m9")
                put("text", "left the gym")
            }),
            now
        )
        assertEquals("left the gym", outcome.data.events.single().body)
        assertEquals("note-9", body(outcome.reply!!)["result"]!!.jsonObject["eventId"]!!.jsonPrimitive.content)
    }

    @Test
    fun queueReplaysWithoutASecondWrite() {
        val dir = File(createTempDir(), "ids.json")
        val message = payload("queue", buildJsonObject {
            put("items", buildJsonArray {
                add(buildJsonObject {
                    put("clientId", "c1")
                    put("op", "toggle")
                    put("id", "cat_read")
                })
                add(buildJsonObject {
                    put("clientId", "m1")
                    put("op", "memo")
                    put("text", "ten pages")
                })
            })
        })
        val first = session(FileClientIdStore(dir), newId = listOf("memo-1").iterator()::next)
            .handle(AppData(), device, message, now)
        val second = session(FileClientIdStore(dir), newId = listOf("memo-2").iterator()::next)
            .handle(first.data, device, message, now + 5000)
        assertEquals(2, second.data.events.size)
        assertEquals(1, second.data.events.count { it.kind == EventKind.HABIT })
        assertEquals(1, second.data.events.count { it.body == "ten pages" })
        assertEquals(
            "memo-1",
            body(second.reply!!)["result"]!!.jsonObject["eventId"]!!.jsonPrimitive.content
        )
    }

    @Test
    fun malformedPayloadDoesNotReply() {
        val outcome = session().handle(AppData(), device, "YQ", now)
        assertNull(outcome.reply)
        assertTrue(outcome.data.events.isEmpty())
    }

    @Test
    fun voiceTextStoresOneMemoAndRepliesWithThatText() {
        val outcome = session().handleVoiceText(AppData(), device, "gym later", now)
        assertEquals("gym later", outcome.data.events.single().body)
        val body = body(outcome.reply!!)
        assertEquals("transcript", body["method"]!!.jsonPrimitive.content)
        assertEquals("gym later", body["params"]!!.jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals(WatchProtocol.ACTION_SEND, outcome.reply!!.action)
    }

    @Test
    fun voiceAudioWithoutTranscriptLogsAudioReceived() {
        val outcome = session().handleVoiceAudio(AppData(), device, byteArrayOf(1, 2, 3), null, now)
        assertEquals("audio received", outcome.data.events.single().body)
        assertTrue(body(outcome.reply!!).toString().contains("audio received"))
    }

    @Test
    fun voiceAudioUsesTranscriptWhenPresent() {
        val outcome = session().handleVoiceAudio(AppData(), device, byteArrayOf(1, 2), "read ten pages", now)
        assertEquals("read ten pages", outcome.data.events.single().body)
        assertEquals(1, outcome.data.events.size)
    }

    @Test
    fun emptyAudioDoesNotLog() {
        val outcome = session().handleVoiceAudio(AppData(), device, byteArrayOf(), "hello", now)
        assertTrue(outcome.data.events.isEmpty())
        assertNull(outcome.reply)
    }

    @Test
    fun voicePayloadIsStoredBesideTheMemo() {
        val dir = createTempDir()
        val audio = byteArrayOf(9, 8, 7)
        val file = VoicePayloadStore.write(dir, now, audio, 16000, 16, 1, 0)
        assertEquals(audio.toList(), file.readBytes().toList())
        val side = File(dir, "$now.json").readText()
        assertTrue(side.contains("\"sampleRate\":16000"))
        assertTrue(side.contains("\"codec\":0"))
        assertFalse(side.contains("secret"))
    }


    @Test
    fun todayMarksCheckInGroupAndSkippedFlag() {
        val result = body(session().handle(AppData(), device, payload("today", buildJsonObject {}), now).reply!!)["result"]!!.jsonObject
        val habits = result["habits"]!!.jsonObjectList()
        assertEquals(listOf("checkin", "checkin", "checkin"), habits.map { it["group"]!!.jsonPrimitive.content })
        assertTrue(habits.all { !it["skipped"]!!.jsonPrimitive.boolean })
    }

    @Test
    fun reviewListsHabitsAndWantsWithEveningHour() {
        val result = body(session().handle(AppData(), device, payload("review", buildJsonObject {}), now).reply!!)["result"]!!.jsonObject
        assertEquals(21, result["hour"]!!.jsonPrimitive.int)
        assertFalse(result["reviewed"]!!.jsonPrimitive.boolean)
        assertEquals(3, result["habits"]!!.jsonObjectList().size)
    }

    @Test
    fun skipIsIdempotentAndShowsInTodayAndReview() {
        val ids = MemoryClientIdStore()
        val s = session(ids)
        val params = buildJsonObject {
            put("id", "cat_read")
            put("clientId", "skip-1")
        }
        val first = s.handle(AppData(), device, payload("skip", params), now)
        assertTrue(first.reply != null)
        val again = s.handle(first.data, device, payload("skip", params), now)
        assertEquals(first.data.events.size, again.data.events.size)
        val todayResult = body(s.handle(again.data, device, payload("today", buildJsonObject {}), now).reply!!)["result"]!!.jsonObject
        val read = todayResult["habits"]!!.jsonObjectList().first { it["id"]!!.jsonPrimitive.content == "cat_read" }
        assertTrue(read["skipped"]!!.jsonPrimitive.boolean)
        val review = body(s.handle(again.data, device, payload("review", buildJsonObject {}), now).reply!!)["result"]!!.jsonObject
        assertTrue(review["habits"]!!.jsonObjectList().first { it["id"]!!.jsonPrimitive.content == "cat_read" }["skipped"]!!.jsonPrimitive.boolean)
        assertEquals(listOf("Strength training", "No smoking"), com.life.app.data.DayGlance.openLines(again.data, today, zone))
    }

    @Test
    fun doneMarksHabitWithoutTogglingItOff() {
        val s = session()
        val params = buildJsonObject {
            put("id", "cat_strength")
            put("clientId", "done-1")
        }
        val first = s.handle(AppData(), device, payload("done", params), now)
        val second = s.handle(first.data, device, payload("done", buildJsonObject {
            put("id", "cat_strength")
            put("clientId", "done-2")
        }), now)
        val habits = body(s.handle(second.data, device, payload("today", buildJsonObject {}), now).reply!!)["result"]!!.jsonObject["habits"]!!.jsonObjectList()
        assertTrue(habits.first { it["id"]!!.jsonPrimitive.content == "cat_strength" }["done"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun doneCompletesAnOpenWant() {
        val data = AppData(
            events = listOf(
                LifeEvent(
                    id = "w1",
                    kind = EventKind.NOTE,
                    createdAt = now,
                    body = "Call home",
                    dueDate = today.toString(),
                    isWant = true,
                    wantStatus = WantStatus.OPEN
                )
            )
        )
        val outcome = session().handle(data, device, payload("done", buildJsonObject {
            put("id", "w1")
            put("clientId", "done-w")
        }), now)
        assertEquals(WantStatus.DONE, outcome.data.events.first { it.id == "w1" }.wantStatus)
    }

    @Test
    fun submitWithoutTextMarksReviewedOnce() {
        val s = session()
        val params = buildJsonObject { put("clientId", "review-1") }
        val first = s.handle(AppData(), device, payload("submit", params), now)
        assertTrue(body(first.reply!!)["result"]!!.jsonObject["reviewed"]!!.jsonPrimitive.boolean)
        val second = s.handle(first.data, device, payload("submit", params), now)
        assertEquals(first.data.events.size, second.data.events.size)
        val review = body(s.handle(second.data, device, payload("review", buildJsonObject {}), now).reply!!)["result"]!!.jsonObject
        assertTrue(review["reviewed"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun queueAppliesSkipAndDone() {
        val items = buildJsonArray {
            add(buildJsonObject {
                put("clientId", "q-skip")
                put("op", "skip")
                put("id", "cat_no_smoking")
            })
            add(buildJsonObject {
                put("clientId", "q-done")
                put("op", "done")
                put("id", "cat_read")
            })
        }
        val outcome = session().handle(AppData(), device, payload("queue", buildJsonObject { put("items", items) }), now)
        val habits = body(session().handle(outcome.data, device, payload("today", buildJsonObject {}), now).reply!!)["result"]!!.jsonObject["habits"]!!.jsonObjectList()
        assertTrue(habits.first { it["id"]!!.jsonPrimitive.content == "cat_no_smoking" }["skipped"]!!.jsonPrimitive.boolean)
        assertTrue(habits.first { it["id"]!!.jsonPrimitive.content == "cat_read" }["done"]!!.jsonPrimitive.boolean)
    }

    private fun session(
        ids: ClientIdStore = MemoryClientIdStore(),
        sttOn: Boolean = false,
        newId: () -> String = listOf("e1", "e2", "e3").iterator()::next
    ): WatchAppSession = WatchAppSession(ids, sttOn, newId, zone)

    private fun payload(method: String, params: kotlinx.serialization.json.JsonObject): String {
        val text = buildJsonObject {
            put("jsonrpc", "hmrpcv1")
            put("method", method)
            put("params", params)
            put("traceId", 7)
            put("spanId", 8)
            put("seqId", 9)
        }.toString()
        return WatchProtocol.encodePayload(text.toByteArray(StandardCharsets.UTF_8))!!
    }

    private fun body(reply: WatchReply) =
        json.parseToJsonElement(
            WatchProtocol.decodePayload(reply.payload)!!.toString(StandardCharsets.UTF_8)
        ).jsonObject

    private fun kotlinx.serialization.json.JsonElement.jsonObjectList() =
        jsonArray.map { it.jsonObject }

    private val kotlinx.serialization.json.JsonElement.jsonArray
        get() = this as kotlinx.serialization.json.JsonArray

    private fun createTempDir(): File =
        File(System.getProperty("java.io.tmpdir"), "life-watch-${System.nanoTime()}").apply { mkdirs() }
}
