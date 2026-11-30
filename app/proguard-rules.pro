# TickHub release rules.
# Shrink unused code/dex/resources to cut APK/AAB size and ART (odex/vdex)
# footprint. Obfuscation stays OFF: readable stack traces + safe reflection.
# 取舍：-dontobfuscate 牺牲了混淆带来的体积收益与逆向门槛，换取可读堆栈和
# 反射稳定性；R8 shrink 仍启用，靠下方精确 keep 规则兜住框架反射入口。
-dontobfuscate
# No global -dontwarn: targeted rules below cover the known noisy libraries.

# ---- kotlinx.serialization (generated serializers / companions) ----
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
# Generated serializers (incl. descriptor classes) and companion serializer
# factories for our own data models. No whole-package data keep: UI/domain/
# repository remain shrinkable.
-keep,includedescriptorclasses class com.lucas.tickhub.data.**$$serializer { *; }
-keepclassmembers class com.lucas.tickhub.data.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
# Enums referenced by name from serialized state.
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# ---- DataStore / coroutines: silence known warnings only ----
-dontwarn androidx.datastore.**
-dontwarn kotlinx.coroutines.**

# ---- WorkManager / Room: only framework-instantiated entry points ----
# WorkManager 2.x pulls Room in transitively and reflectively constructs
# WorkDatabase_Impl (Room-generated). WorkManagerInitializer reflectively calls
# its no-arg constructor before Application.onCreate. Keep those exact classes,
# not the whole androidx.work.impl / androidx.room packages.
-keep class androidx.work.impl.WorkDatabase_Impl { *; }
-keep class androidx.work.WorkManagerInitializer { *; }
# App Startup reflectively instantiates initializers (Class.forName via manifest).
-keep class * extends androidx.startup.Initializer { *; }
# WorkManager reflectively constructs InputMerger / ListenableWorker by no-arg ctor.
-keep class * extends androidx.work.InputMerger { public <init>(); }
-keep class * extends androidx.work.ListenableWorker { *; }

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
