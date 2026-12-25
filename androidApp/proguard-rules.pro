# Preserve retrace and source-context metadata. Libraries provide their own
# consumer rules; app code is referenced directly or rooted by the manifest.
-keepattributes SourceFile,LineNumberTable

# Keep real class and method names so user-submitted crash reports are readable
# without the private R8 mapping. Shrinking and optimization stay enabled.
-dontobfuscate

# Ktor's optional IntelliJ debugger detector references desktop-only JMX APIs.
-dontwarn java.lang.management.ManagementFactory
-dontwarn java.lang.management.RuntimeMXBean

# Ktor 3.6.0's unused named-module loader and receive(KClass) overload.
# Keep this list narrow so new reflection helper classes fail the release build.
-dontwarn kotlin.reflect.full.KCallables
-dontwarn kotlin.reflect.full.KClasses
-dontwarn kotlin.reflect.full.KClassifiers
-dontwarn kotlin.reflect.jvm.ReflectJvmMapping

# ScrobbleManager uses coroutine lambdas that R8 may strip as unreachable.
-keep class com.metrolist.shared.scrobble.ScrobbleManager$** { *; }

# PrivilegedInstaller reaches Shizuku's private newProcess through reflection.
-keepclassmembers class rikka.shizuku.Shizuku {
    private static rikka.shizuku.ShizukuRemoteProcess newProcess(java.lang.String[], java.lang.String[], java.lang.String);
}

# Media3 / MusicService lateinit fields and lifecycle entrypoints
-keep class com.metrolist.android.playback.MusicService { *; }
-keepclassmembers class com.metrolist.android.playback.MusicService {
    *** player;
    *** castManager;
    *** media3Player;
    *** playbackRestoreJob;
    *** automotiveLibrary;
    *** scrobbleManager;
    *** syncPlayback;
    *** listeningHistory;
    *** sleepTimerController;
    *** queueCoordinator;
    *** transitions;
    *** videoMode;
}
-keep class androidx.media3.session.** { *; }
-keep class androidx.media3.exoplayer.** { *; }

# Koin / Hilt / Dagger reflection & optional annotations
-keep class org.koin.** { *; }
-dontwarn dagger.**
-dontwarn javax.inject.**
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# Optional Nothing Phone (4a) Glyph Bar SDK (safe when glyph-matrix-sdk-2.0.aar is absent)
-dontwarn com.nothing.ketchum.**
-dontwarn com.nothing.glyph.**
-keep class com.nothing.ketchum.** { *; }
-keep class com.nothing.glyph.** { *; }
