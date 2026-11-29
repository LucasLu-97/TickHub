# TickHub release rules.
# Shrink unused code/dex/resources to cut APK/AAB size and ART (odex/vdex)
# footprint. Obfuscation stays OFF: readable stack traces + safe reflection.
-dontobfuscate
# No global -dontwarn: targeted rules below cover the known noisy libraries.

# ---- kotlinx.serialization (reflection / generated serializers) ----
# SettingsState reads serialized rules/logs synchronously at construction. If R8
# strips the generated $$serializer or its descriptor classes, that read throws
# immediately and the app flash-crashes on launch. Use the official rule set.
-keepattributes *Annotation*, InnerClasses, Signature, Exceptions
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
# Keep ALL generated serializers (incl. descriptor classes) for our models.
-keep,includedescriptorclasses class com.lucas.tickhub.data.**$$serializer { *; }
-keepclassmembers class com.lucas.tickhub.data.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
# Keep our data models (serialized by kotlinx.serialization); UI/domain/repository
# are shrinkable — R8 can inline/strip dead code for a smaller dex.
-keep class com.lucas.tickhub.data.** { *; }

# Enums referenced by name from serialized state.
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# ---- DataStore / coroutines: reflectively constructed internals ----
-keep class androidx.datastore.** { *; }
-dontwarn androidx.datastore.**
-dontwarn kotlinx.coroutines.**

# ---- WorkManager / Room (framework-instantiated internals) ----
# The app has no direct Room dependency, but WorkManager 2.x pulls Room in
# transitively and reflectively constructs WorkDatabase_Impl (Room-generated).
# Keep both rule families. WorkManagerInitializer reflectively calls
# WorkDatabase_Impl's no-arg constructor before Application.onCreate.
-keep class androidx.work.impl.** { *; }
-keep class androidx.room.** { *; }
# App Startup reflectively instantiates initializers (Class.forName via manifest).
-keep class androidx.startup.** { *; }
-keep class androidx.work.WorkManagerInitializer { *; }
-keep class * extends androidx.startup.Initializer { *; }
# WorkManager reflectively constructs InputMerger via no-arg ctor.
-keep class * extends androidx.work.InputMerger { public <init>(); }
-keep class * extends androidx.work.ListenableWorker { *; }
-keepattributes InnerClasses, Signature, *Annotation*

# ---- Android components instantiated by framework by name ----
-keep class * extends android.app.BroadcastReceiver { *; }
-keep class com.lucas.tickhub.TickHubApp { *; }
-keep class com.lucas.tickhub.ui.MainActivity { *; }

# ---- Compose / networking ----
-keep class androidx.compose.ui.platform.ComposeView { *; }
-dontwarn androidx.compose.**
-dontwarn okhttp3.**
# security-crypto/Tink references compile-only errorprone annotations at runtime.
-dontwarn com.google.errorprone.**
-dontwarn com.google.crypto.tink.**
