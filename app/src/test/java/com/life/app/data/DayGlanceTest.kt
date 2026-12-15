package com.life.app.data

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.ZoneOffset

class DayGlanceTest {
    private val zone = ZoneOffset.UTC
    private val today = LocalDate.of(2026, 10, 26)

    private fun at(day: LocalDate, hour: Int, minute: Int = 0): Long =
        day.atTime(hour, minute).toInstant(zone).toEpochMilli()

    private fun clearDay(): AppData {
        var data = AppData()
        for (id in listOf("cat_read", "cat_strength", "cat_no_smoking")) {
            data = HabitStreaks.toggleToday(data, id, at(today, 8), zone)
        }
        return data
    }

    @Test
    fun emptyTodayListsTheThreeCheckIns() {
        assertEquals(
            listOf("Read before bed", "Strength training", "No smoking"),
            DayGlance.openLines(AppData(), today, zone)
        )
        assertEquals(
            listOf("cat_read", "cat_strength", "cat_no_smoking"),
            HabitStreaks.todayRow(AppData(), today, zone).map { it.id }
        )
    }

    @Test
    fun openHabitSchedulesOneEveningAlarm() {
        val edits = GlancePlan.edits(AppData(), at(today, 9), zone)
        val evening = edits.filter { it.code == GlancePlan.CODE_EVENING && !it.cancel }
        assertEquals(1, evening.size)
        assertEquals(at(today, 21), evening.single().at)
    }

    @Test
    fun clearDaySchedulesNoEveningAlarm() {
        val edits = GlancePlan.edits(clearDay(), at(today, 9), zone)
        assertTrue(edits.single { it.code == GlancePlan.CODE_EVENING }.cancel)
        assertEquals(0, edits.count { it.code == GlancePlan.CODE_EVENING && !it.cancel })
        assertFalse(DayGlance.isOpen(clearDay(), today, zone))
    }

    @Test
    fun openWantSchedulesEveningAfterCheckInsAreDone() {
        val data = clearDay().withEvent(
            LifeEvent(
                id = "w1",
                kind = EventKind.NOTE,
                createdAt = at(today, 7),
                body = "Call home",
                dueDate = today.toString(),
                isWant = true,
                wantStatus = WantStatus.OPEN
            )
        )
        val evening = GlancePlan.edits(data, at(today, 9), zone)
            .single { it.code == GlancePlan.CODE_EVENING }
        assertFalse(evening.cancel)
        assertEquals(listOf("Call home"), DayGlance.openLines(data, today, zone))
    }

    @Test
    fun eveningAlarmIsNotScheduledAfterItHasPassed() {
        val edits = GlancePlan.edits(AppData(), at(today, 22), zone)
        assertTrue(edits.single { it.code == GlancePlan.CODE_EVENING }.cancel)
    }

    @Test
    fun reviewSavesOneNoteTaggedReview() {
        val saved = DayGlance.withReview(AppData(), "Kept the evening.", at(today, 21), "rev1")
        assertEquals(1, saved.events.size)
        assertEquals("Kept the evening.", saved.events.single().body)
        assertEquals(listOf("review"), saved.events.single().tags)
        val blank = DayGlance.withReview(saved, "   ", at(today, 22), "rev2")
        assertEquals(1, blank.events.size)
    }
}
