# Strip any logging from release builds so nothing ends up in logcat.
-assumenosideeffects class android.util.Log { *; }

# Services are referenced from the manifest.
-keep class com.sivamani.duoisland.IslandAccessibilityService
-keep class com.sivamani.duoisland.IslandNotificationListener
