package org.fossify.clock.helpers

import org.fossify.clock.models.Alarm
import org.fossify.commons.helpers.FRIDAY_BIT
import org.fossify.commons.helpers.MONDAY_BIT
import org.fossify.commons.helpers.THURSDAY_BIT
import org.fossify.commons.helpers.TUESDAY_BIT
import org.fossify.commons.helpers.WEDNESDAY_BIT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class AlarmScheduleHelperTest {

    private fun cal(
        year: Int,
        month: Int, // 1-12
        day: Int,
        hour: Int,
        minute: Int,
        second: Int = 0,
        millis: Int = 0,
    ): Calendar {
        return Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            set(year, month - 1, day, hour, minute, second)
            set(Calendar.MILLISECOND, millis)
        }
    }

    private fun sampleAlarm(isEnabled: Boolean, days: Int = MONDAY_BIT): Alarm {
        return Alarm(
            id = 1,
            timeInMinutes = 8 * 60,
            days = days,
            isEnabled = isEnabled,
            vibrate = false,
            soundTitle = "Default",
            soundUri = "",
            label = "",
        )
    }

    // --- Bug 1: Persisted skip of upcoming alarm + single-weekday +7 days ---

    @Test
    fun skippedMultiWeekdayAlarmAdvancesToNextDayAndStaysSkippedOnReschedule() {
        // Monday 2026-12-21 at 07:50 UTC
        val mon0750 = cal(2026, 12, 21, 7, 50)
        val monEpochDay = calendarToEpochDay(mon0750)
        val weekdays = MONDAY_BIT or TUESDAY_BIT or WEDNESDAY_BIT or THURSDAY_BIT or FRIDAY_BIT

        val next = calculateNextAlarmTime(
            alarmTimeInMinutes = 8 * 60,
            days = weekdays,
            now = mon0750,
            skippedEpochDay = monEpochDay,
        )
        assertNotNull(next)
        assertEquals(2026, next!!.get(Calendar.YEAR))
        assertEquals(Calendar.DECEMBER, next.get(Calendar.MONTH))
        assertEquals(22, next.get(Calendar.DAY_OF_MONTH))
        assertEquals(8, next.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, next.get(Calendar.MINUTE))

        // App re-opens at 07:55 -> reschedule with persisted skip must still target Tuesday
        val mon0755 = cal(2026, 12, 21, 7, 55)
        val rescheduled = calculateNextAlarmTime(
            alarmTimeInMinutes = 8 * 60,
            days = weekdays,
            now = mon0755,
            skippedEpochDay = monEpochDay,
        )
        assertNotNull(rescheduled)
        assertEquals(22, rescheduled!!.get(Calendar.DAY_OF_MONTH))
    }

    @Test
    fun skippedSingleWeekdayAlarmSchedulesNextWeekPlusSevenDays() {
        // Monday 2026-12-21 at 07:50 UTC, Monday-only alarm at 08:00
        val mon0750 = cal(2026, 12, 21, 7, 50)
        val monEpochDay = calendarToEpochDay(mon0750)

        val next = calculateNextAlarmTime(
            alarmTimeInMinutes = 8 * 60,
            days = MONDAY_BIT,
            now = mon0750,
            skippedEpochDay = monEpochDay,
        )
        assertNotNull(next)
        assertEquals(2026, next!!.get(Calendar.YEAR))
        assertEquals(Calendar.DECEMBER, next.get(Calendar.MONTH))
        assertEquals(28, next.get(Calendar.DAY_OF_MONTH))
        assertEquals(8, next.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, next.get(Calendar.MINUTE))
    }

    @Test
    fun epochDayMapEncodeDecodeAndStalePruning() {
        val raw = encodeEpochDayMap(mapOf(1 to 20440L, 2 to 20442L, 3 to 20445L))
        val decoded = decodeEpochDayMap(raw)
        assertEquals(mapOf(1 to 20440L, 2 to 20442L, 3 to 20445L), decoded)

        val pruned = pruneEpochDayMapBefore(decoded, 20442L)
        assertEquals(mapOf(2 to 20442L, 3 to 20445L), pruned)

        // Malformed entries are ignored safely
        assertEquals(mapOf(7 to 20442L), decodeEpochDayMap("bad,7:20442,x:y,"))
    }

    // --- Bug 2 (#406) & Bug 3: Deleted/disabled alarm handling in AlarmService & scheduling ---

    @Test
    fun alarmServiceAllowsStoppingDeletedAlarm() {
        val decision = decideAlarmServiceAction(
            action = "STOP",
            alarmId = 42,
            alarmExists = false,
            alarmIsEnabled = false,
            startAction = "START",
            stopAction = "STOP",
        )
        assertEquals(AlarmServiceDecision.STOP_ACTIVE_ALARM, decision)
    }

    @Test
    fun alarmServiceRefusesToStartDisabledOrDeletedAlarm() {
        val disabledDecision = decideAlarmServiceAction(
            action = "START",
            alarmId = 42,
            alarmExists = true,
            alarmIsEnabled = false,
            startAction = "START",
            stopAction = "STOP",
        )
        assertEquals(AlarmServiceDecision.STOP_SELF_AFTER_FOREGROUND, disabledDecision)

        val deletedDecision = decideAlarmServiceAction(
            action = "START",
            alarmId = 42,
            alarmExists = false,
            alarmIsEnabled = false,
            startAction = "START",
            stopAction = "STOP",
        )
        assertEquals(AlarmServiceDecision.STOP_SELF_AFTER_FOREGROUND, deletedDecision)

        val enabledDecision = decideAlarmServiceAction(
            action = "START",
            alarmId = 42,
            alarmExists = true,
            alarmIsEnabled = true,
            startAction = "START",
            stopAction = "STOP",
        )
        assertEquals(AlarmServiceDecision.START_ALARM, enabledDecision)
    }

    @Test
    fun shouldScheduleAlarmRejectsNullAndDisabled() {
        assertFalse(shouldScheduleAlarm(null))
        assertFalse(shouldScheduleAlarm(sampleAlarm(isEnabled = false)))
        assertTrue(shouldScheduleAlarm(sampleAlarm(isEnabled = true)))
    }

    // --- Bug 4 (#317): Early AlarmManager delivery cannot re-arm same minute ---

    @Test
    fun earlyDeliveryOnRepeatingAlarmDoesNotRearmSameMinute() {
        // Alarm for 08:00 Mon-Fri fires 1.5 seconds early at Mon 07:59:58.500
        val earlyNow = cal(2026, 12, 21, 7, 59, 58, 500)
        val weekdays = MONDAY_BIT or TUESDAY_BIT or WEDNESDAY_BIT or THURSDAY_BIT or FRIDAY_BIT

        val next = calculateNextAlarmTime(
            alarmTimeInMinutes = 8 * 60,
            days = weekdays,
            now = earlyNow,
            minTriggerMillis = earlyNow.timeInMillis + TRIGGER_RESCHEDULE_BUFFER_MILLIS,
        )
        assertNotNull(next)
        // Must advance to Tuesday 08:00, NOT re-arm Monday 08:00
        assertEquals(22, next!!.get(Calendar.DAY_OF_MONTH))
        assertEquals(8, next.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, next.get(Calendar.MINUTE))
    }

    @Test
    fun earlyDeliveryOnSingleWeekdayAlarmAdvancesSevenDays() {
        val earlyNow = cal(2026, 12, 21, 7, 59, 55, 0)
        val next = calculateNextAlarmTime(
            alarmTimeInMinutes = 8 * 60,
            days = MONDAY_BIT,
            now = earlyNow,
            minTriggerMillis = earlyNow.timeInMillis + TRIGGER_RESCHEDULE_BUFFER_MILLIS,
        )
        assertNotNull(next)
        assertEquals(28, next!!.get(Calendar.DAY_OF_MONTH))
    }

    @Test
    fun midnightCrossingSnoozeStillSchedulesNextRegularOccurrence() {
        // Mon 23:55 alarm snoozed 10 min triggers at Tue 00:05; Tue 23:55 must still be scheduled
        val tue0005 = cal(2026, 12, 22, 0, 5)
        val next = calculateNextAlarmTime(
            alarmTimeInMinutes = 23 * 60 + 55,
            days = MONDAY_BIT or TUESDAY_BIT,
            now = tue0005,
            minTriggerMillis = tue0005.timeInMillis + TRIGGER_RESCHEDULE_BUFFER_MILLIS,
        )
        assertNotNull(next)
        assertEquals(22, next!!.get(Calendar.DAY_OF_MONTH))
        assertEquals(23, next.get(Calendar.HOUR_OF_DAY))
        assertEquals(55, next.get(Calendar.MINUTE))
    }

    // --- Bug 5 (#293): One-time "tomorrow" alarm never drifts across midnight ---

    @Test
    fun oneTimeTomorrowAlarmSurvivesMidnightReschedule() {
        // Monday 2026-12-21 at 22:00: set one-time alarm for 06:00
        val mon2200 = cal(2026, 12, 21, 22, 0)
        val targetDay = computeOneTimeAlarmTargetEpochDay(6 * 60, mon2200)
        assertEquals(calendarToEpochDay(mon2200) + 1L, targetDay)

        // Monday 22:00 label is Tomorrow
        assertEquals(
            OneTimeDayLabel.TOMORROW,
            resolveOneTimeDayLabel(true, TOMORROW_BIT, targetDay, calendarToEpochDay(mon2200))
        )

        // Tuesday 2026-12-22 at 05:00: app opens / device reboots and reschedules
        val tue0500 = cal(2026, 12, 22, 5, 0)
        val next = calculateNextAlarmTime(
            alarmTimeInMinutes = 6 * 60,
            days = TOMORROW_BIT,
            now = tue0500,
            oneTimeTargetEpochDay = targetDay,
        )
        assertNotNull(next)
        // Must still fire Tuesday 06:00, NOT drift to Wednesday 06:00!
        assertEquals(22, next!!.get(Calendar.DAY_OF_MONTH))
        assertEquals(6, next.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, next.get(Calendar.MINUTE))

        // Tuesday 05:00 label is now Today
        assertEquals(
            OneTimeDayLabel.TODAY,
            resolveOneTimeDayLabel(true, TOMORROW_BIT, targetDay, calendarToEpochDay(tue0500))
        )

        // Tuesday 07:00 (past 06:00): must NOT silently reschedule for Wednesday
        val tue0700 = cal(2026, 12, 22, 7, 0)
        val afterPassed = calculateNextAlarmTime(
            alarmTimeInMinutes = 6 * 60,
            days = TOMORROW_BIT,
            now = tue0700,
            oneTimeTargetEpochDay = targetDay,
        )
        assertNull(afterPassed)
    }

    @Test
    fun oneTimeDisabledLabelIsNotScheduled() {
        assertEquals(
            OneTimeDayLabel.NOT_SCHEDULED,
            resolveOneTimeDayLabel(false, TODAY_BIT, 20445L, 20445L)
        )
    }

    @Test
    fun skipMidnightCrossingUpcomingAlarmRecordsTomorrowsDateAndSurvivesMidnightPrune() {
        // Monday 2026-12-21 at 23:55 UTC: upcoming notification for Tuesday 00:05 alarm (Mon+Tue+Wed)
        val mon2355 = cal(2026, 12, 21, 23, 55)
        val days = MONDAY_BIT or TUESDAY_BIT or WEDNESDAY_BIT

        val currentNext = calculateNextAlarmTime(
            alarmTimeInMinutes = 5,
            days = days,
            now = mon2355,
        )
        assertNotNull(currentNext)
        assertEquals(22, currentNext!!.get(Calendar.DAY_OF_MONTH))

        val skippedEpochDay = calendarToEpochDay(currentNext)
        assertEquals(calendarToEpochDay(mon2355) + 1L, skippedEpochDay)

        // Next scheduled occurrence must skip Tuesday 00:05 and target Wednesday 00:05
        val afterSkip = calculateNextAlarmTime(
            alarmTimeInMinutes = 5,
            days = days,
            now = mon2355,
            skippedEpochDay = skippedEpochDay,
        )
        assertNotNull(afterSkip)
        assertEquals(23, afterSkip!!.get(Calendar.DAY_OF_MONTH))

        // After midnight (Tuesday 00:01): pruning before Tuesday must KEEP Tuesday's skip!
        val tue0001 = cal(2026, 12, 22, 0, 1)
        val prunedOnTue = pruneEpochDayMapBefore(mapOf(1 to skippedEpochDay), calendarToEpochDay(tue0001))
        assertEquals(skippedEpochDay, prunedOnTue[1])

        val rescheduledOnTue = calculateNextAlarmTime(
            alarmTimeInMinutes = 5,
            days = days,
            now = tue0001,
            skippedEpochDay = prunedOnTue[1],
        )
        assertNotNull(rescheduledOnTue)
        assertEquals(23, rescheduledOnTue!!.get(Calendar.DAY_OF_MONTH))
    }

    @Test
    fun editedAlarmOneMinuteFromNowFiresWithoutBufferSuppression() {
        // User edits a daily alarm at 07:00:10 to fire at 07:01:00 (minTriggerMillis == now)
        val now = cal(2026, 12, 21, 7, 0, 10)
        val next = calculateNextAlarmTime(
            alarmTimeInMinutes = 7 * 60 + 1,
            days = MONDAY_BIT or TUESDAY_BIT,
            now = now,
            minTriggerMillis = now.timeInMillis,
        )
        assertNotNull(next)
        assertEquals(21, next!!.get(Calendar.DAY_OF_MONTH))
        assertEquals(7, next.get(Calendar.HOUR_OF_DAY))
        assertEquals(1, next.get(Calendar.MINUTE))
    }

    @Test
    fun alarmServiceStopActionWithInvalidIdUsesStopSelfIfIdle() {
        val decision = decideAlarmServiceAction(
            action = "STOP",
            alarmId = -1,
            alarmExists = false,
            alarmIsEnabled = false,
            startAction = "START",
            stopAction = "STOP",
        )
        assertEquals(AlarmServiceDecision.STOP_SELF_IF_IDLE, decision)
    }

    @Test
    fun legacyOneTimeAlarmWithoutPersistedTargetFallsBackToDaysBit() {
        val mon1000 = cal(2026, 12, 21, 10, 0)
        val next = calculateNextAlarmTime(
            alarmTimeInMinutes = 11 * 60,
            days = TODAY_BIT,
            now = mon1000,
            oneTimeTargetEpochDay = null,
        )
        assertNotNull(next)
        assertEquals(21, next!!.get(Calendar.DAY_OF_MONTH))
        assertEquals(11, next.get(Calendar.HOUR_OF_DAY))
        assertEquals(
            OneTimeDayLabel.TODAY,
            resolveOneTimeDayLabel(true, TODAY_BIT, null, calendarToEpochDay(mon1000))
        )
    }
}
