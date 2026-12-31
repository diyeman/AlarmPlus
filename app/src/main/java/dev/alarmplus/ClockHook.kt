package dev.alarmplus

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Parcelable
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam
import java.util.concurrent.Executor
import java.util.concurrent.Executors

internal fun log(message: String) = XposedBridge.log("[AlarmPlus] $message")

internal inline fun guarded(where: String, block: () -> Unit) {
    try {
        block()
    } catch (e: Throwable) {
        log("$where unavailable: ${e.javaClass.simpleName}")
    }
}

class ClockHook internal constructor(
    private val plan: ClockPlan,
    private val checks: Executor,
) : IXposedHookLoadPackage {
    constructor() : this(ClockPlan(), Executors.newFixedThreadPool(2))

    private val editor = ClockEditor(plan)

    @Suppress("DEPRECATION")
    private fun alarmExtra(intent: Intent): Any? =
        runCatching { intent.getParcelableExtra<Parcelable>(Target.EXTRA_ALARM) }.getOrNull()

    override fun handleLoadPackage(p: LoadPackageParam) {
        if (p.packageName != Target.CLOCK || p.processName != Target.CLOCK) return
        guarded("hooks") {
            val cl = p.classLoader
            val alarm = cl.loadClass(Target.ALARM)
            val helper = cl.loadClass(Target.ALARM_HELPER)
            val editorController = cl.loadClass(Target.SET_ALARM_CONTROLLER)
            val ctx = Context::class.java

            fun after(owner: Class<*>, name: String, vararg args: Class<*>,
                      callback: (XC_MethodHook.MethodHookParam) -> Unit) {
                val method = owner.getDeclaredMethod(name, *args)
                XposedBridge.hookMethod(method, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (!param.hasThrowable()) guarded(name) { callback(param) }
                    }
                })
            }

            val onReceive = cl.loadClass(Target.ALARM_RECEIVER)
                .getDeclaredMethod(Target.Method.ON_RECEIVE, ctx, Intent::class.java)
            XposedBridge.hookMethod(onReceive, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    guarded("onReceive") {
                        val intent = param.args[1] as? Intent ?: return@guarded
                        val app = (param.args[0] as Context).applicationContext
                        if (intent.action == Target.ACTION_ALARM_CANCEL) {
                            // Cancelling the arriving notification suppresses this occurrence.
                            val alarm = alarmExtra(intent) ?: return@guarded
                            if (XposedHelpers.getIntField(alarm, Target.Field.TYPE) != 0) return@guarded
                            plan.manualSkip(app, XposedHelpers.getIntField(alarm, Target.Field.ID))
                            return@guarded
                        }
                        if (intent.action != Target.CHECK_ACTION) return@guarded
                        // Never consume a Xiaomi delivery. This is our own immutable pre-check.
                        val pending = (param.thisObject as BroadcastReceiver).goAsync() ?: return@guarded
                        param.result = null
                        try {
                            checks.execute {
                                try { guarded("check") { plan.check(app, intent) } }
                                finally { pending.finish() }
                            }
                        } catch (_: Throwable) { pending.finish() }
                    }
                }
            })

            // Each optional hook is isolated so a missing symbol on another clock version
            // only disables that record and never the core condition hooks below.
            guarded("skip hook") {
                val skipForOnce = helper.getDeclaredMethod(Target.Method.SKIP_ALARM_FOR_ONCE,
                    ctx, Int::class.java)
                XposedBridge.hookMethod(skipForOnce, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        guarded("skip log") {
                            val app = (param.args[0] as Context).applicationContext
                            plan.manualSkip(app, param.args[1] as Int)
                        }
                    }
                })
            }

            // Turning the alarm switch off (permanently) also suppresses the next occurrence.
            guarded("toggle hook") {
                val fragment = cl.loadClass(Target.ALARM_CLOCK_FRAGMENT)
                val updateAlarm = fragment.getDeclaredMethod(Target.Method.UPDATE_ALARM,
                    Boolean::class.javaPrimitiveType, alarm)
                XposedBridge.hookMethod(updateAlarm, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        guarded("toggle log") {
                            if (param.args[0] as Boolean) return@guarded
                            val alarmObj = param.args[1] ?: return@guarded
                            val id = XposedHelpers.getIntField(alarmObj, Target.Field.ID)
                            if (id <= 0) return@guarded
                            if (XposedHelpers.getIntField(alarmObj, Target.Field.TYPE) != 0) return@guarded
                            val context = XposedHelpers.callMethod(param.thisObject, "getActivity") as? Context
                                ?: return@guarded
                            plan.manualSkip(context.applicationContext, id)
                        }
                    }
                })
            }

            guarded("ring hook") {
                val klaxon = cl.loadClass(Target.ALARM_KLAXON)
                val klaxonStart = klaxon.getDeclaredMethod(Target.Method.START, ctx, alarm)
                XposedBridge.hookMethod(klaxonStart, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (param.hasThrowable()) return
                        guarded("ring log") {
                            val alarmObj = param.args[1] ?: return@guarded
                            val id = XposedHelpers.getIntField(alarmObj, Target.Field.ID)
                            if (id <= 0 || XposedHelpers.getIntField(alarmObj, Target.Field.TYPE) != 0) {
                                return@guarded
                            }
                            val due = XposedHelpers.getLongField(alarmObj, Target.Field.TIME)
                            val app = (param.args[0] as Context).applicationContext
                            plan.recordRing(app, id, due)
                        }
                    }
                })
            }

            after(helper, Target.Method.DELETE_ALARM_IN_DB, ctx, Int::class.java) {
                plan.set(it.args[0] as Context, it.args[1] as Int, null)
                plan.clearLog(it.args[0] as Context, it.args[1] as Int)
            }
            after(helper, Target.Method.ADD_ALARM, ctx, alarm) {
                // Reject stale rules when an ID has been reused after deletion.
                val id = XposedHelpers.getIntField(it.args[1], Target.Field.ID)
                plan.set(it.args[0] as Context, id, null)
                plan.clearLog(it.args[0] as Context, id)
            }
            after(helper, Target.Method.SET_NEXT_ALERT, ctx) { plan.refresh(it.args[0] as Context) }
            after(editorController, Target.Method.SAVE_ALARM, alarm) { editor.saved(it.thisObject) }
            after(editorController, Target.Method.INIT_OTHER_DATA) { editor.attach(it.thisObject) }
            log("0.3.0 condition hooks loaded")
        }
    }
}
