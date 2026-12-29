package dev.alarmplus

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam
import java.util.concurrent.Executors

internal fun log(message: String) = XposedBridge.log("[AlarmPlus] $message")

internal inline fun guarded(where: String, block: () -> Unit) {
    try {
        block()
    } catch (e: Throwable) {
        log("$where unavailable: ${e.javaClass.simpleName}")
    }
}

class ClockHook : IXposedHookLoadPackage {
    private val checks = Executors.newFixedThreadPool(2)

    override fun handleLoadPackage(p: LoadPackageParam) {
        if (p.packageName != CLOCK || p.processName != CLOCK) return
        guarded("hooks") {
            val cl = p.classLoader
            val alarm = cl.loadClass("$CLOCK.Alarm")
            val helper = cl.loadClass("$CLOCK.util.AlarmHelper")
            val editor = cl.loadClass("$CLOCK.alarm.SetAlarmController")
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

            val onReceive = cl.loadClass("$CLOCK.AlarmReceiver")
                .getDeclaredMethod("onReceive", ctx, Intent::class.java)
            XposedBridge.hookMethod(onReceive, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val intent = param.args[1] as? Intent ?: return
                    if (intent.action != ClockPlan.CHECK) return
                    // Never consume a Xiaomi delivery. This is our own immutable pre-check.
                    val app = (param.args[0] as Context).applicationContext
                    val pending = (param.thisObject as BroadcastReceiver).goAsync() ?: return
                    param.result = null
                    try {
                        checks.execute {
                            try { guarded("check") { ClockPlan.check(app, intent) } }
                            finally { pending.finish() }
                        }
                    } catch (_: Throwable) { pending.finish() }
                }
            })

            after(helper, "deleteAlarmInDb", ctx, Int::class.java) {
                ClockPlan.set(it.args[0] as Context, it.args[1] as Int, null)
            }
            after(helper, "addAlarm", ctx, alarm) {
                // Reject stale rules when an ID has been reused after deletion.
                val id = XposedHelpers.getIntField(it.args[1], "id")
                ClockPlan.set(it.args[0] as Context, id, null)
            }
            after(helper, "setNextAlert", ctx) { ClockPlan.refresh(it.args[0] as Context) }
            after(editor, "saveAlarm", alarm) { ClockEditor.saved(it.thisObject) }
            after(editor, "initOtherData") { ClockEditor.attach(it.thisObject) }
            log("0.2.1 location hooks loaded")
        }
    }
}
