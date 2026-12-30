package com.example.nodechain.overlay

import java.time.DayOfWeek
import java.time.ZonedDateTime

object MonitorSchedule {
    private val boundaries = listOf(8, 16, 20, 23)

    fun active(now: ZonedDateTime = ZonedDateTime.now()) =
        now.dayOfWeek <= DayOfWeek.FRIDAY && boundaries.count { now.hour >= it } % 2 == 1

    fun next(now: ZonedDateTime = ZonedDateTime.now()): ZonedDateTime {
        var day = now.toLocalDate()
        while (true) {
            if (day.dayOfWeek <= DayOfWeek.FRIDAY) {
                for (hour in boundaries) {
                    val time = day.atTime(hour, 0).atZone(now.zone)
                    if (time.isAfter(now)) return time
                }
            }
            day = day.plusDays(1)
        }
    }

    fun pollMs(target: Boolean, stableMs: Long, saver: Boolean): Long = when {
        target -> if (saver) 8_000L else 4_000L
        stableMs < 10_000 -> 5_000L
        stableMs < 60_000 -> 10_000L
        stableMs < 300_000 -> 15_000L
        saver -> 30_000L
        else -> 20_000L
    }
}
