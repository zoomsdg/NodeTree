package com.example.nodechain.overlay

import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class MonitorScheduleTest {
    private val monday = ZonedDateTime.parse("2026-12-28T00:00:00+08:00[Asia/Singapore]")

    @Test fun checkEntireWeekAndNextTransition() {
        val transitions = (0L..4L).flatMap { day ->
            listOf(8L, 16L, 20L, 23L).map { monday.plusDays(day).plusHours(it) }
        } + monday.plusWeeks(1).plusHours(8)
        for (minute in 0L until 7 * 1440L) {
            val now = monday.plusMinutes(minute)
            val expected = minute / 1440 < 5 &&
                (now.hour in 8..15 || now.hour in 20..22)
            assertEquals(expected, MonitorSchedule.active(now))
            assertEquals(transitions.first { it > now }, MonitorSchedule.next(now))
        }
    }

    @Test fun localTimeAcrossWeekendAndDaylightSavingChange() {
        val friday = ZonedDateTime.parse("2026-03-06T23:00-05:00[America/New_York]")
        assertEquals(ZonedDateTime.parse("2026-03-09T08:00-04:00[America/New_York]"),
            MonitorSchedule.next(friday))
    }

    @Test fun pollingBacksOffAndResetsOnSwitch() {
        for (saver in listOf(false, true)) {
            assertEquals(if (saver) 8000L else 4000L, MonitorSchedule.pollMs(true, 600000, saver))
            assertEquals(if (saver) 30000L else 20000L, MonitorSchedule.pollMs(false, 300000, saver))
            assertEquals(15000L, MonitorSchedule.pollMs(false, 60000, saver))
            assertEquals(10000L, MonitorSchedule.pollMs(false, 10000, saver))
            assertEquals(5000L, MonitorSchedule.pollMs(false, 0, saver))
        }
    }
}
