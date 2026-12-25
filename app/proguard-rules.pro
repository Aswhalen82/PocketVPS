# Keep PocketVPS entry points and models under R8 optimization
-keepattributes *Annotation*
-keep class com.pocketvps.app.model.** { *; }
-keep class com.pocketvps.app.PocketVpsApp { *; }
-keep class com.pocketvps.app.MainActivity { *; }
-keep class com.pocketvps.app.service.VpsForegroundService { *; }
-keep class com.pocketvps.app.service.BootReceiver { *; }

# Keep Compose reflection / Kotlin coroutines metadata intact
-keepclassmembers class * extends java.lang.Enum {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
