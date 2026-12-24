package org.fossify.clock.helpers

import org.fossify.clock.extensions.isBitSet
import org.fossify.clock.models.Alarm
import java.time.LocalDate
import java.util.Calendar

const val TRIGGER_RESCHEDULE_BUFFER_MILLIS = 120_000L

enum class AlarmServiceDecision {
    START_ALARM,
    STOP_ACTIVE_ALARM,
    STOP_SELF_AFTER_FOREGROUND,
    STOP_SELF_IF_IDLE,
}

enum class OneTimeDayLabel {
    NOT_SCHEDULED,
    TODAY,
    TOMORROW,
}

fun calendarToEpochDay(calendar: Calendar): Long =
    LocalDate.of(
        calendar.get(Calendar.YEAR),
        calendar.get(Calendar.MONTH) + 1,
        calendar.get(Calendar.DAY_OF_MONTH)
    ).toEpochDay()

fun epochDayToCalendar(
    epochDay: Long,
    timeInMinutes: Int,
    template: Calendar = Calendar.getInstance(),
): Calendar {
    val date = LocalDate.ofEpochDay(epochDay)
    return (template.clone() as Calendar).apply {
        set(date.year, date.monthValue - 1, date.dayOfMonth)
        set(Calendar.HOUR_OF_DAY, timeInMinutes / 60)
        set(Calendar.MINUTE, timeInMinutes % 60)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
}

fun computeOneTimeAlarmTargetEpochDay(
    timeInMinutes: Int,
    now: Calendar = Calendar.getInstance(),
): Long {
    val currentMinutes = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
    val today = calendarToEpochDay(now)
    return if (timeInMinutes > currentMinutes) today else today + 1L
}

/**
 * Computes the next trigger time for an alarm, supporting:
 * - Persisted skipped upcoming occurrences ([skippedEpochDay]), including single-weekday repeating alarms (+7 days).
 * - Concrete target local dates ([oneTimeTargetEpochDay]) for non-repeating alarms so "tomorrow" never drifts across midnight.
 * - Minimum trigger threshold ([minTriggerMillis]) so slightly early AlarmManager delivery cannot re-arm the same occurrence.
 */
fun calculateNextAlarmTime(
    alarmTimeInMinutes: Int,
    days: Int,
    now: Calendar = Calendar.getInstance(),
    skippedEpochDay: Long? = null,
    oneTimeTargetEpochDay: Long? = null,
    minTriggerMillis: Long = now.timeInMillis,
): Calendar? {
    if (days <= 0) {
        val targetDay = oneTimeTargetEpochDay ?: when (days) {
            TODAY_BIT -> calendarToEpochDay(now)
            TOMORROW_BIT -> calendarToEpochDay(now) + 1L
            else -> return null
        }

        if (skippedEpochDay != null && targetDay == skippedEpochDay) {
            return null
        }

        val candidate = epochDayToCalendar(targetDay, alarmTimeInMinutes, now)
        return if (candidate.timeInMillis > minTriggerMillis) candidate else null
    }

    val candidate = (now.clone() as Calendar).apply {
        set(Calendar.HOUR_OF_DAY, alarmTimeInMinutes / 60)
        set(Calendar.MINUTE, alarmTimeInMinutes % 60)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }

    repeat(15) {
        val dayNumber = getDayNumber(candidate.get(Calendar.DAY_OF_WEEK))
        val candidateEpochDay = calendarToEpochDay(candidate)
        if (days.isBitSet(dayNumber) &&
            candidate.timeInMillis > minTriggerMillis &&
            candidateEpochDay != skippedEpochDay
        ) {
            return candidate
        }
        candidate.add(Calendar.DAY_OF_MONTH, 1)
    }
    return null
}

fun shouldScheduleAlarm(alarm: Alarm?): Boolean = alarm != null && alarm.isEnabled

fun decideAlarmServiceAction(
    action: String,
    alarmId: Int,
    alarmExists: Boolean,
    alarmIsEnabled: Boolean,
    startAction: String,
    stopAction: String,
): AlarmServiceDecision {
    return when (action) {
        stopAction -> {
            if (alarmId != -1) AlarmServiceDecision.STOP_ACTIVE_ALARM
            else AlarmServiceDecision.STOP_SELF_IF_IDLE
        }

        startAction -> {
            if (alarmId != -1 && alarmExists && alarmIsEnabled) {
                AlarmServiceDecision.START_ALARM
            } else {
                AlarmServiceDecision.STOP_SELF_AFTER_FOREGROUND
            }
        }

        else -> AlarmServiceDecision.STOP_SELF_IF_IDLE
    }
}

fun resolveOneTimeDayLabel(
    isEnabled: Boolean,
    days: Int,
    oneTimeTargetEpochDay: Long?,
    todayEpochDay: Long,
): OneTimeDayLabel {
    if (!isEnabled) return OneTimeDayLabel.NOT_SCHEDULED
    if (oneTimeTargetEpochDay != null) {
        return if (oneTimeTargetEpochDay <= todayEpochDay) {
            OneTimeDayLabel.TODAY
        } else {
            OneTimeDayLabel.TOMORROW
        }
    }
    return if (days == TODAY_BIT) OneTimeDayLabel.TODAY else OneTimeDayLabel.TOMORROW
}

fun encodeEpochDayMap(map: Map<Int, Long>): String {
    if (map.isEmpty()) return ""
    return map.entries.joinToString(",") { "${it.key}:${it.value}" }
}

fun decodeEpochDayMap(raw: String?): MutableMap<Int, Long> {
    val result = LinkedHashMap<Int, Long>()
    if (raw.isNullOrBlank()) return result
    raw.split(",").forEach { entry ->
        val parts = entry.split(":")
        if (parts.size == 2) {
            val id = parts[0].trim().toIntOrNull()
            val epochDay = parts[1].trim().toLongOrNull()
            if (id != null && epochDay != null) {
                result[id] = epochDay
            }
        }
    }
    return result
}

fun pruneEpochDayMapBefore(map: Map<Int, Long>, minEpochDayInclusive: Long): MutableMap<Int, Long> {
    val result = LinkedHashMap<Int, Long>()
    map.forEach { (id, epochDay) ->
        if (epochDay >= minEpochDayInclusive) {
            result[id] = epochDay
        }
    }
    return result
}
