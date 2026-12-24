package org.fossify.clock.helpers

import android.app.Application
import android.content.Context
import android.content.Intent
import org.fossify.clock.extensions.cancelAlarmClock
import org.fossify.clock.extensions.config
import org.fossify.clock.extensions.dbHelper
import org.fossify.clock.extensions.setupAlarmClock
import org.fossify.clock.extensions.showRemainingTimeMessage
import org.fossify.clock.extensions.updateWidgets
import org.fossify.clock.models.Alarm
import org.fossify.clock.models.AlarmEvent
import org.fossify.clock.services.AlarmService
import org.fossify.commons.extensions.showErrorToast
import org.fossify.commons.helpers.ensureBackgroundThread
import org.greenrobot.eventbus.EventBus
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap

/**
 * Centralized class for handling alarm operations including dismissal, cancellation, scheduling,
 * and state management.
 */
class AlarmController(
    private val context: Application,
    private val db: DBHelper,
    private val bus: EventBus,
) {
    private val scheduleLock = Any()
    private val recentlyTriggeredUntil = ConcurrentHashMap<Int, Long>()

    /**
     * Reschedules all enabled alarms, preserving persisted skipped occurrences and concrete
     * one-time alarm target dates.
     */
    fun rescheduleEnabledAlarms() {
        ensureBackgroundThread {
            synchronized(scheduleLock) {
                val now = Calendar.getInstance()
                val todayEpochDay = calendarToEpochDay(now)
                context.config.pruneStaleSkippedAlarms(todayEpochDay)

                db.getEnabledAlarms().forEach { alarm ->
                    val minTriggerMillis = maxOf(
                        now.timeInMillis,
                        recentlyTriggeredUntil[alarm.id] ?: 0L
                    )
                    scheduleNextAlarmLocked(
                        alarm = alarm,
                        showToast = false,
                        now = now,
                        minTriggerMillis = minTriggerMillis,
                        refreshOneTimeTarget = false,
                    )
                }
            }
            notifyObservers()
        }
    }

    /**
     * Schedules the next occurrence of the given alarm based on its properties (time, repetition).
     * Re-reads the alarm from the database under [scheduleLock] so a concurrent disable/delete
     * cannot be overwritten by a stale schedule.
     *
     * @param alarm The alarm to schedule.
     * @param showToasts If true, a remaining time toast will be shown for the alarm.
     */
    fun scheduleNextOccurrence(alarm: Alarm, showToasts: Boolean = false) {
        ensureBackgroundThread {
            synchronized(scheduleLock) {
                val freshAlarm = db.getAlarmWithId(alarm.id)
                if (!shouldScheduleAlarm(freshAlarm)) {
                    context.cancelAlarmClock(alarm)
                    context.config.clearAlarmScheduleState(alarm.id)
                    return@synchronized
                }

                // Explicit user/app scheduling clears any previously skipped occurrence,
                // clears any recent-trigger suppression (e.g. user edited time to 1 min from now),
                // and refreshes the concrete target date for non-repeating alarms.
                context.config.clearSkippedAlarmEpochDay(freshAlarm!!.id)
                recentlyTriggeredUntil.remove(freshAlarm.id)
                scheduleNextAlarmLocked(
                    alarm = freshAlarm,
                    showToast = showToasts,
                    refreshOneTimeTarget = true,
                )
            }
            notifyObservers()
        }
    }

    /**
     * Cancels a scheduled alarm and clears its persisted skip/target-date state under [scheduleLock].
     */
    fun cancelAlarm(alarm: Alarm) {
        ensureBackgroundThread {
            synchronized(scheduleLock) {
                context.cancelAlarmClock(alarm)
                context.config.clearAlarmScheduleState(alarm.id)
                recentlyTriggeredUntil.remove(alarm.id)
            }
            if (AlarmService.isActiveFor(alarm.id)) {
                sendIntentToService(AlarmService.ACTION_STOP_ALARM, alarm.id)
                bus.post(AlarmEvent.Stopped(alarm.id))
            }
            notifyObservers()
        }
    }

    /**
     * Stops any active ringing/snoozed instance of a deleted alarm and clears its state.
     */
    fun onAlarmDeleted(alarmId: Int) {
        synchronized(scheduleLock) {
            context.config.clearAlarmScheduleState(alarmId)
            recentlyTriggeredUntil.remove(alarmId)
        }
        if (AlarmService.isActiveFor(alarmId)) {
            sendIntentToService(AlarmService.ACTION_STOP_ALARM, alarmId)
        }
        bus.post(AlarmEvent.Stopped(alarmId))
    }

    /**
     * Skips (cancels) the *next scheduled occurrence* of an alarm before it rings.
     * If the alarm is repeating, it persists the skipped occurrence date so app restarts,
     * reboots, and time changes do not re-arm it, and schedules the following occurrence
     * (including +7 days for single-weekday repeating alarms).
     * If the alarm is a one-time alarm, it cancels and disables or deletes it.
     *
     * @param alarmId The ID of the upcoming alarm trigger to skip/cancel.
     */
    fun skipNextOccurrence(alarmId: Int) {
        ensureBackgroundThread {
            synchronized(scheduleLock) {
                val alarm = db.getAlarmWithId(alarmId) ?: return@synchronized
                context.cancelAlarmClock(alarm)
                recentlyTriggeredUntil.remove(alarm.id)

                if (alarm.isRecurring()) {
                    val now = Calendar.getInstance()
                    val existingSkip = context.config.getSkippedAlarmEpochDay(alarm.id)
                    val currentNext = calculateNextAlarmTime(
                        alarmTimeInMinutes = alarm.timeInMinutes,
                        days = alarm.days,
                        now = now,
                        skippedEpochDay = existingSkip,
                    )
                    if (currentNext != null) {
                        val skippedEpochDay = calendarToEpochDay(currentNext)
                        context.config.setSkippedAlarmEpochDay(alarm.id, skippedEpochDay)
                        scheduleNextAlarmLocked(
                            alarm = alarm,
                            showToast = false,
                            now = now,
                            refreshOneTimeTarget = false,
                        )
                    }
                } else {
                    context.config.clearAlarmScheduleState(alarm.id)
                    disableOrDeleteOneTimeAlarm(alarm)
                }
            }

            notifyObservers()
        }
    }

    /**
     * Handles the triggering of an alarm.
     * Verifies the alarm still exists and is enabled under [scheduleLock], reschedules the next
     * occurrence of repeating alarms with a future buffer so slightly early AlarmManager delivery
     * cannot re-arm the same minute, and starts [AlarmService].
     *
     * @param alarmId The ID of the alarm that was triggered.
     */
    fun onAlarmTriggered(alarmId: Int) {
        ensureBackgroundThread {
            val shouldStart = synchronized(scheduleLock) {
                val alarm = db.getAlarmWithId(alarmId)
                if (!shouldScheduleAlarm(alarm)) {
                    if (alarm != null) {
                        context.cancelAlarmClock(alarm)
                    }
                    return@synchronized false
                }

                val now = Calendar.getInstance()
                val minNextTriggerMillis = now.timeInMillis + TRIGGER_RESCHEDULE_BUFFER_MILLIS
                recentlyTriggeredUntil[alarmId] = minNextTriggerMillis

                if (alarm!!.isRecurring()) {
                    scheduleNextAlarmLocked(
                        alarm = alarm,
                        showToast = false,
                        now = now,
                        minTriggerMillis = minNextTriggerMillis,
                        refreshOneTimeTarget = false,
                    )
                }
                true
            }

            if (shouldStart) {
                sendIntentToService(AlarmService.ACTION_START_ALARM, alarmId)
            }
            notifyObservers()
        }
    }

    /**
     * Silences the currently ringing alarm by stopping the alarm service.
     */
    fun silenceAlarm(alarmId: Int) {
        sendIntentToService(AlarmService.ACTION_STOP_ALARM, alarmId)
    }

    /**
     * Dismisses an alarm that is currently ringing or has just finished ringing.
     *
     * - Stops the alarm sound/vibration service (even if the alarm was already deleted).
     * - If the alarm is *not* repeating, it is cancelled in the system scheduler and then
     * disabled or deleted via [disableOrDeleteOneTimeAlarm].
     *
     * @param alarmId The ID of the alarm to dismiss.
     */
    fun stopAlarm(alarmId: Int) {
        sendIntentToService(AlarmService.ACTION_STOP_ALARM, alarmId)
        bus.post(AlarmEvent.Stopped(alarmId))

        ensureBackgroundThread {
            synchronized(scheduleLock) {
                val alarm = db.getAlarmWithId(alarmId)
                if (alarm != null && !alarm.isRecurring()) {
                    context.cancelAlarmClock(alarm)
                    context.config.clearAlarmScheduleState(alarm.id)
                    disableOrDeleteOneTimeAlarm(alarm)
                }
            }

            notifyObservers()
        }
    }

    /**
     * Snoozes an alarm that is currently ringing.
     *
     * - Stops the alarm sound/vibration service.
     * - Under [scheduleLock], re-reads the alarm and only schedules the snooze if the alarm
     *   still exists and is enabled.
     *
     * @param alarmId The ID of the alarm to snooze.
     * @param snoozeMinutes The number of minutes from now until the alarm should ring again.
     */
    fun snoozeAlarm(alarmId: Int, snoozeMinutes: Int) {
        sendIntentToService(AlarmService.ACTION_STOP_ALARM, alarmId)
        bus.post(AlarmEvent.Stopped(alarmId))

        ensureBackgroundThread {
            synchronized(scheduleLock) {
                val alarm = db.getAlarmWithId(alarmId)
                if (!shouldScheduleAlarm(alarm)) {
                    if (alarm != null) {
                        context.cancelAlarmClock(alarm)
                    }
                    return@synchronized
                }

                val triggerTimeMillis = Calendar.getInstance()
                    .apply { add(Calendar.MINUTE, snoozeMinutes) }
                    .timeInMillis

                context.setupAlarmClock(alarm = alarm!!, triggerTimeMillis = triggerTimeMillis)
            }

            notifyObservers()
        }
    }

    /**
     * Handles disabling or deleting a *one-time* (non-repeating) alarm based on `oneShot` property.
     * This is typically called after a one-time alarm has rung and been dismissed or stopped,
     * or when it's explicitly skipped.
     *
     * @param alarm The one-time alarm to disable or delete. Must not be repeating.
     */
    private fun disableOrDeleteOneTimeAlarm(alarm: Alarm) {
        require(!alarm.isRecurring()) {
            "Alarm ${alarm.id} is repeating but was passed to disableOrDeleteOneTimeAlarm()"
        }

        if (alarm.oneShot) {
            alarm.isEnabled = false
            db.deleteAlarms(arrayListOf(alarm))
        } else {
            db.updateAlarmEnabledState(alarm.id, false)
        }
    }

    private fun scheduleNextAlarmLocked(
        alarm: Alarm,
        showToast: Boolean = false,
        now: Calendar = Calendar.getInstance(),
        minTriggerMillis: Long = now.timeInMillis,
        refreshOneTimeTarget: Boolean = false,
    ) {
        val config = context.config
        val skippedEpochDay = config.getSkippedAlarmEpochDay(alarm.id)
        var oneTimeTargetEpochDay: Long? = null

        if (!alarm.isRecurring()) {
            oneTimeTargetEpochDay = if (refreshOneTimeTarget) {
                computeOneTimeAlarmTargetEpochDay(alarm.timeInMinutes, now).also {
                    config.setOneTimeAlarmTargetEpochDay(alarm.id, it)
                }
            } else {
                config.getOneTimeAlarmTargetEpochDay(alarm.id)
            }
        } else {
            config.clearOneTimeAlarmTargetEpochDay(alarm.id)
        }

        val nextAlarm = calculateNextAlarmTime(
            alarmTimeInMinutes = alarm.timeInMinutes,
            days = alarm.days,
            now = now,
            skippedEpochDay = skippedEpochDay,
            oneTimeTargetEpochDay = oneTimeTargetEpochDay,
            minTriggerMillis = minTriggerMillis,
        )

        if (nextAlarm == null) {
            context.cancelAlarmClock(alarm)
            return
        }

        if (!alarm.isRecurring() && oneTimeTargetEpochDay == null) {
            // Persist resolved concrete date for legacy TODAY_BIT/TOMORROW_BIT alarms
            config.setOneTimeAlarmTargetEpochDay(alarm.id, calendarToEpochDay(nextAlarm))
        }

        val triggerTimeMillis = nextAlarm.timeInMillis
        context.setupAlarmClock(alarm = alarm, triggerTimeMillis = triggerTimeMillis)

        if (showToast) {
            val triggerInMillis = triggerTimeMillis - Calendar.getInstance().timeInMillis
            context.showRemainingTimeMessage(triggerInMillis)
        }
    }

    private fun notifyObservers() {
        context.updateWidgets()
        bus.post(AlarmEvent.Refresh)
    }

    private fun sendIntentToService(action: String, alarmId: Int) {
        if (action == AlarmService.ACTION_STOP_ALARM && !AlarmService.isActive()) {
            return
        }

        try {
            val serviceIntent = Intent(context, AlarmService::class.java).apply {
                this.action = action
                putExtra(ALARM_ID, alarmId)
            }

            when (action) {
                AlarmService.ACTION_START_ALARM -> context.startForegroundService(serviceIntent)
                AlarmService.ACTION_STOP_ALARM -> context.startService(serviceIntent)
                else -> throw IllegalArgumentException("Unknown action: $action")
            }
        } catch (e: Exception) {
            context.showErrorToast(e)
        }
    }

    companion object {
        @Volatile
        private var instance: AlarmController? = null

        fun getInstance(context: Context): AlarmController {
            val appContext = context.applicationContext as Application
            return instance ?: synchronized(this) {
                instance ?: AlarmController(
                    context = appContext,
                    db = appContext.dbHelper,
                    bus = EventBus.getDefault()
                ).also { instance = it }
            }
        }
    }
}
