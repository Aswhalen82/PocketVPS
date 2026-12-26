# Keep PocketVPS entry points and models under R8 optimization
-keepattributes *Annotation*
-keep class com.pocketvps.app.model.** { *; }
-keep class com.pocketvps.app.PocketVpsApp { *; }
-keep class com.pocketvps.app.MainActivity { *; }
-keep class com.pocketvps.app.service.VpsForegroundService { *; }
-keep class com.pocketvps.app.service.ServerTileService { *; }
-keep class com.pocketvps.app.service.BootReceiver { *; }

# Keep Shizuku Binder/AIDL/Provider classes intact under R8
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-dontwarn rikka.shizuku.**
-dontwarn moe.shizuku.**

# Keep Compose reflection / Kotlin coroutines metadata intact
-keepclassmembers class * extends java.lang.Enum {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
