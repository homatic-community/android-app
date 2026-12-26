# kotlinx.serialization keeps its generated serializers via the bundled rules.
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# WorkManager (pulled in by Glance) instantiates its Room database reflectively.
-keep class * extends androidx.room.RoomDatabase { <init>(); }
# QuickJS (plugin VM): JNI looks classes and methods up by name.
-keep class com.dokar.quickjs.** { *; }
# Telemetry error kinds are the app's own exception type names (iOS `Telemetry.kind`): keep them unobfuscated.
-keepnames class com.istvanmakary.homatic.** extends java.lang.Throwable
