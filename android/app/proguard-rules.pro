# SQLCipher is called from native code via JNI.
-keep class net.zetetic.** { *; }
-keepclassmembers class net.zetetic.** { native <methods>; }
# Health Connect records are read reflectively in places.
-keep class androidx.health.connect.client.records.** { *; }
# Keep names for readable crash logs.
-keepattributes SourceFile,LineNumberTable

# Release builds: drop debug/verbose logging (it can contain personal text, e.g. insight bodies).
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
}
