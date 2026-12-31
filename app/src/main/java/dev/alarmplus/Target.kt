package dev.alarmplus

import android.net.Uri

/** Symbol names and constants of the host clock package, kept in one place. */
internal object Target {
    const val CLOCK = "com.android.deskclock"
    const val MODULE = "dev.alarmplus"
    const val READ = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION

    const val ALARM = "$CLOCK.Alarm"
    const val ALARM_HELPER = "$CLOCK.util.AlarmHelper"
    const val ALARM_RECEIVER = "$CLOCK.AlarmReceiver"
    const val ALARM_SERVICE = "$CLOCK.alarm.alert.AlarmService"
    const val ALARM_KLAXON = "$CLOCK.alarm.alert.AlarmKlaxon"
    const val ALARM_CLOCK_FRAGMENT = "$CLOCK.alarm.AlarmClockFragment"
    const val SET_ALARM_CONTROLLER = "$CLOCK.alarm.SetAlarmController"
    const val ACTION_ALARM_CANCEL = "action.alarm_cancel"
    const val EXTRA_ALARM = "intent.extra.alarm"

    const val MAP_PACKAGE = "com.miui.securityadd"
    const val MAP_ACTIVITY = "$MAP_PACKAGE.com.miui.auto_task.MapSelectActivity"

    const val RULE_PREFS = "dev.alarmplus.rules"
    const val CLOCK_PREFS = "AlarmClock"
    const val EDITOR_FIELD = "dev.alarmplus.editor"
    const val EDITOR_ROW_TAG = "dev.alarmplus.row"
    const val CHECK_ACTION = "dev.alarmplus.CHECK"
    const val DECISION_AUTHORITY = "dev.alarmplus.decision"
    val decisionUri: Uri = Uri.parse("content://$DECISION_AUTHORITY/check")

    object Method {
        const val GET_ALARM = "getAlarm"
        const val HAS_ALARM_BEEN_SNOOZED = "hasAlarmBeenSnoozed"
        const val CALCULATE_ALARM_TIME = "calculateAlarmTime"
        const val SET_NEXT_ALERT = "setNextAlert"
        const val SKIP_ALARM_FOR_ONCE = "skipAlarmForOnce"
        const val ENABLE_ALARM = "enableAlarm"
        const val GET_CURRENT_ALARM = "getCurrentAlarm"
        const val GET_TIMER_ALARMING = "getTimerAlarming"
        const val GET_CODED = "getCoded"
        const val DELETE_ALARM_IN_DB = "deleteAlarmInDb"
        const val ADD_ALARM = "addAlarm"
        const val SAVE_ALARM = "saveAlarm"
        const val INIT_OTHER_DATA = "initOtherData"
        const val ON_RECEIVE = "onReceive"
        const val START = "start"
        const val UPDATE_ALARM = "updateAlarm"
    }

    object Field {
        const val ID = "id"
        const val TYPE = "type"
        const val SKIP_TIME = "skipTime"
        const val TIME = "time"
        const val ENABLED = "enabled"
        const val DAYS_OF_WEEK = "daysOfWeek"
        const val ACTIVITY = "mActivity"
        const val ORIGINAL_ALARM = "mOriginalAlarm"
        const val ALARM_ID = "mId"
        const val REPEAT_PREFERENCE = "mRepeatPreferenceView"
    }

    object Prefs {
        const val RULE_PREFIX = "rule:"
        const val PLAN_PREFIX = "plan:"
        const val DONE_PREFIX = "done:"
    }

    object Extra {
        const val REPLY = "reply"
        const val RULE = "rule"
        const val LATITUDE = "latitude"
        const val LONGITUDE = "longitude"
        const val ADDRESS_NAME = "addressName"
        const val TICKET = "ticket"
        const val DUE = "due"
        const val ALARM_ID = "alarmId"
    }

    object Decision {
        const val PING = "ping"
        const val CHECK = "check"
        const val READY = "ready"
        const val DECISION = "decision"
        const val BLOCKED = "blocked"
        const val DETAIL = "detail"
        const val BLOCK_LOCATION = "location"
        const val BLOCK_BLUETOOTH = "bluetooth"
        const val LOG = "log"
        const val CLEAR_LOG = "clearLog"
    }
}
