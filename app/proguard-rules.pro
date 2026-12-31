# Xposed entry point is instantiated by name from assets/xposed_init.
-keep class dev.alarmplus.ClockHook { *; }
# RuleActivity is started by name from the clock process; DecisionProvider is declared in the manifest.
-keep class dev.alarmplus.RuleActivity { *; }
-keep class dev.alarmplus.DecisionProvider { *; }

# Xposed API is provided by the host process at runtime, not bundled in the module.
-dontwarn de.robv.android.xposed.**

# Keep metadata used by platform view inflation and Xposed reflection helpers.
-keepattributes *Annotation*,InnerClasses,EnclosingMethod,Signature
