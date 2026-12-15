package com.life.app.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

object DayGlance {
    const val REVIEW_TAG = "review"

    const val SKIP_TAG = "skip"

    fun skippedIds(data: AppData, today: LocalDate, zone: ZoneId): Set<String> =
        data.events.filter {
            it.kind == EventKind.NOTE && SKIP_TAG in it.tags &&
                Instant.ofEpochMilli(it.createdAt).atZone(zone).toLocalDate() == today
        }.mapNotNull { it.habitId }.toSet()

    fun openLines(data: AppData, today: LocalDate, zone: ZoneId): List<String> {
        val skipped = skippedIds(data, today, zone)
        val habits = HabitStreaks.todayRow(data, today, zone)
            .filter { !it.streak.loggedToday && it.id !in skipped }
            .map { it.name }
        val wants = WantDomain.upcoming(data, today).filter { it.id !in skipped }.map { it.body }
        return habits + wants
    }

    fun isOpen(data: AppData, today: LocalDate, zone: ZoneId): Boolean =
        openLines(data, today, zone).isNotEmpty()

    fun review(data: AppData, today: LocalDate, zone: ZoneId): DayReview =
        DayReview(
            habits = HabitStreaks.todayRow(data, today, zone),
            wants = WantDomain.upcoming(data, today)
        )

    fun withReview(data: AppData, body: String, nowMs: Long, id: String): AppData {
        val text = body.trim()
        if (text.isEmpty()) return data
        return data.withTag(REVIEW_TAG).withEvent(
            LifeEvent(
                id = id,
                kind = EventKind.NOTE,
                createdAt = nowMs,
                body = text,
                tags = listOf(REVIEW_TAG)
            )
        )
    }
}

data class DayReview(
    val habits: List<TodayHabit>,
    val wants: List<LifeEvent>
)

object GlancePlan {
    const val MORNING_HOUR = 8
    const val EVENING_HOUR = 21
    const val CODE_MORNING = 81008
    const val CODE_EVENING = 21021
    const val EXTRA_KIND = "glance_kind"
    const val EXTRA_OPEN_REVIEW = "open_review"
    const val KIND_MORNING = "morning"
    const val KIND_EVENING = "evening"

    data class Spec(val code: Int, val at: Long)

    data class Edit(val code: Int, val at: Long?, val cancel: Boolean)

    fun specs(data: AppData, nowMs: Long, zone: ZoneId): List<Spec> {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val out = mutableListOf<Spec>()
        out += Spec(CODE_MORNING, nextHour(today, nowMs, MORNING_HOUR, zone))
        val evening = atHour(today, EVENING_HOUR, zone)
        if (evening > nowMs && DayGlance.isOpen(data, today, zone)) {
            out += Spec(CODE_EVENING, evening)
        }
        return out
    }

    fun edits(data: AppData, nowMs: Long, zone: ZoneId): List<Edit> {
        val planned = specs(data, nowMs, zone).associateBy { it.code }
        return listOf(CODE_MORNING, CODE_EVENING).map { code ->
            val spec = planned[code]
            if (spec == null) Edit(code, null, true) else Edit(code, spec.at, false)
        }
    }

    private fun atHour(date: LocalDate, hour: Int, zone: ZoneId): Long =
        date.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    private fun nextHour(today: LocalDate, nowMs: Long, hour: Int, zone: ZoneId): Long {
        val todayAt = atHour(today, hour, zone)
        return if (todayAt > nowMs) todayAt else atHour(today.plusDays(1), hour, zone)
    }
}
